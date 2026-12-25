package desktop.player

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight loopback HTTP relay backed by the app's [OkHttpClient].
 *
 * On Windows, the current `mpv.dll` build uses ffmpeg+mbedtls which fails
 * TLS handshakes (`tls: Internal error encountered.`). Routing `https://`
 * video/subtitle/audio streams through this proxy lets `mpv` fetch via the
 * JVM's TLS stack while forwarding custom extension headers, cookies, HTTP
 * Range requests, and rewriting HLS `.m3u8` segment/key/map URIs.
 */
class MpvStreamProxy(
    appClient: OkHttpClient,
) : Closeable {

    // Like mpv on Android, reaches servers of the local network, which DNS over HTTPS doesn't know.
    private val client = appClient.newBuilder()
        .dns { host ->
            try {
                appClient.dns.lookup(host)
            } catch (_: UnknownHostException) {
                Dns.SYSTEM.lookup(host)
            }
        }
        .build()

    private val running = AtomicBoolean(true)
    private val server = ServerSocket(0, 64, InetAddress.getLoopbackAddress())
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "mpv-stream-proxy").apply { isDaemon = true }
    }
    private data class ProxyEntry(
        val targetUrl: String,
        val headers: List<Pair<String, String>>,
    )

    private val entriesById = ConcurrentHashMap<String, ProxyEntry>()

    val port: Int get() = server.localPort

    init {
        executor.execute { acceptLoop() }
    }

    /** Registers a stream URL + headers and returns a loopback HTTP URL for `mpv`. */
    fun wrap(url: String, headers: List<Pair<String, String>> = emptyList()): String {
        if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
            return url
        }
        return buildProxyUrl(url, headers, hlsSegment = false)
    }

    fun clearSession() {
        entriesById.clear()
    }

    private fun buildProxyUrl(targetUrl: String, headers: List<Pair<String, String>>, hlsSegment: Boolean): String {
        val cleanPath = targetUrl.substringBefore('?').substringBefore('#')
        val rawExt = cleanPath.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        val ext = when {
            rawExt in setOf("m3u8", "mp4", "mkv", "webm", "mov", "ts", "m4s", "aac", "mp3", "vtt", "ass", "ssa", "srt") -> ".$rawExt"
            hlsSegment -> ".ts"
            else -> ""
        }
        val id = java.util.UUID.randomUUID().toString()
        entriesById[id] = ProxyEntry(targetUrl, headers)
        return "http://127.0.0.1:$port/$id$ext"
    }

    private fun acceptLoop() {
        while (running.get()) {
            val socket = try {
                server.accept()
            } catch (_: Throwable) {
                break
            }
            executor.execute {
                socket.use { handleClient(it) }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val requestLine = readAsciiLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0]
        val rawPath = parts[1]

        var rangeHeader: String? = null
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).equals("Range", ignoreCase = true)) {
                rangeHeader = line.substring(idx + 1).trim()
            }
        }

        val idPath = rawPath.substringBefore('?').removePrefix("/")
        val id = idPath.substringBefore('.')
        val entry = entriesById[id]
        if (entry == null) {
            writeError(output, 404, "Not Found")
            return
        }
        val targetUrl = entry.targetUrl

        val reqBuilder = Request.Builder().url(targetUrl)
        val savedHeaders = entry.headers
        var hasUserAgent = false
        for ((k, v) in savedHeaders) {
            if (k.equals("Host", ignoreCase = true) || k.equals("Accept-Encoding", ignoreCase = true)) continue
            if (k.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            reqBuilder.header(k, v)
        }
        if (!hasUserAgent) {
            reqBuilder.header("User-Agent", "Mozilla/5.0")
        }
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        if (method.equals("HEAD", ignoreCase = true)) {
            reqBuilder.head()
        }

        val response = try {
            client.newCall(reqBuilder.build()).execute()
        } catch (t: Throwable) {
            System.err.println("[mpv-proxy] upstream failed for $targetUrl: $t")
            writeError(output, 502, "Bad Gateway")
            return
        }

        response.use { resp ->
            val contentType = resp.header("Content-Type") ?: ""
            val isPlaylist = targetUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
                contentType.contains("mpegurl", ignoreCase = true)

            if (isPlaylist && resp.isSuccessful && !method.equals("HEAD", ignoreCase = true)) {
                val bodyText = resp.body.string()
                val rewritten = rewriteM3u8(bodyText, targetUrl, savedHeaders).toByteArray(StandardCharsets.UTF_8)
                val header = buildString {
                    append("HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n")
                    append("Content-Type: application/vnd.apple.mpegurl\r\n")
                    append("Content-Length: ${rewritten.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }
                try {
                    output.write(header.toByteArray(StandardCharsets.US_ASCII))
                    output.write(rewritten)
                    output.flush()
                } catch (_: java.io.IOException) {
                    // Client closed early.
                }
                return
            }

            val stream = resp.body.byteStream()
            val buf = ByteArray(32 * 1024)
            val firstRead = if (!method.equals("HEAD", ignoreCase = true)) stream.read(buf) else -1
            val isMpegTs = firstRead > 0 && buf[0] == 0x47.toByte() &&
                (contentType.startsWith("image/", ignoreCase = true) || contentType.isBlank() ||
                    contentType.contains("octet-stream", ignoreCase = true))
            val effectiveContentType = if (isMpegTs) "video/mp2t" else contentType

            val statusLine = "HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n"
            val headersOut = buildString {
                append(statusLine)
                if (effectiveContentType.isNotBlank()) append("Content-Type: $effectiveContentType\r\n")
                resp.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
                resp.header("Accept-Ranges")?.let { append("Accept-Ranges: $it\r\n") }
                val len = resp.body.contentLength()
                if (len >= 0L) append("Content-Length: $len\r\n")
                append("Connection: close\r\n\r\n")
            }
            try {
                output.write(headersOut.toByteArray(StandardCharsets.US_ASCII))
                if (!method.equals("HEAD", ignoreCase = true) && firstRead > 0) {
                    output.write(buf, 0, firstRead)
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                }
                output.flush()
            } catch (_: java.io.IOException) {
                // Client (mpv) closed probe/seek connection early.
            }
        }
    }

    private fun rewriteM3u8(body: String, baseUrl: String, headers: List<Pair<String, String>>): String {
        val baseUri = runCatching { URI(baseUrl) }.getOrNull() ?: return body
        val uriAttrRegex = Regex("""URI="([^"]+)"""")
        return body.lines().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> {
                    uriAttrRegex.replace(line) { m ->
                        val resolved = resolveUrl(baseUri, m.groupValues[1])
                        """URI="${buildProxyUrl(resolved, headers, hlsSegment = false)}""""
                    }
                }
                else -> {
                    val resolved = resolveUrl(baseUri, trimmed)
                    buildProxyUrl(resolved, headers, hlsSegment = true)
                }
            }
        }
    }

    private fun resolveUrl(base: URI, raw: String): String =
        runCatching { base.resolve(raw).toString() }.getOrDefault(raw)

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun writeError(output: BufferedOutputStream, code: Int, reason: String) {
        val body = "$code $reason".toByteArray(StandardCharsets.US_ASCII)
        val header = "HTTP/1.1 $code $reason\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    override fun close() {
        if (running.compareAndSet(true, false)) {
            runCatching { server.close() }
            executor.shutdownNow()
            entriesById.clear()
        }
    }
}
