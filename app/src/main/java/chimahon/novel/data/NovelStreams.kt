package chimahon.novel.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

private inline fun InputStream.forEachChunk(checkActive: () -> Unit, consume: (ByteArray, Int) -> Unit) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        checkActive()
        val count = read(buffer)
        if (count < 0) return
        consume(buffer, count)
    }
}

internal suspend fun InputStream.readLimited(limit: Int, overflowMessage: String): ByteArray {
    val output = ByteArrayOutputStream()
    val job = currentCoroutineContext()
    forEachChunk({ job.ensureActive() }) { buffer, count ->
        require(count <= limit - output.size()) { overflowMessage }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

/** Hash the exact bytes staged for publication. Recovery checks the same digest before deletion. */
internal fun InputStream.audioDigest(
    output: OutputStream? = null,
    limit: Long = Long.MAX_VALUE,
    checkActive: () -> Unit = {},
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
    forEachChunk(checkActive) { buffer, count ->
        size += count
        require(size <= limit) { "Subtitle file exceeds 4 MiB" }
        digest.update(buffer, 0, count)
        output?.write(buffer, 0, count)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Compares across provider-specific read sizes without loading a whole recording into memory. */
internal fun sameContent(first: InputStream, second: InputStream, checkActive: () -> Unit = {}): Boolean {
    val other = DataInputStream(second)
    val left = ByteArray(64 * 1024)
    val right = ByteArray(left.size)
    while (true) {
        checkActive()
        val count = first.read(left)
        if (count < 0) return other.read() == -1
        try {
            other.readFully(right, 0, count)
        } catch (_: EOFException) {
            return false
        }
        for (i in 0 until count) if (left[i] != right[i]) return false
    }
}
