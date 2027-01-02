package eu.kanade.tachiyomi.data.ocr

import android.graphics.Bitmap
import chimahon.ocr.Charspot
import chimahon.ocr.EngineLine
import chimahon.ocr.OcrLanguage
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private const val REVISION = "978dc91bde3bcb36eed3cf2de679d607d1d0f30b"
private const val URL = "https://huggingface.co/muscgab/manga-ocr-charspot-nano/resolve/$REVISION/"

internal class CharspotModels(root: File) {
    private val dir = File(root, "charspot-$REVISION")
    private val hashes = mapOf(
        "model.onnx" to "f4fc3f4d59f982f050dd4f57bde0e8d7335041a224c3813a5dfbc20c34b0e28c",
        "vocab.json" to "9f1059427b54216c869dbf1244157f86bef74b1a0061c46a6001402c6f0c1dbf",
    )
    private var engine: Charspot? = null
    val installed: Boolean get() = hashes.keys.all { File(dir, it).isFile }

    suspend fun install(client: OkHttpClient) {
        if (installed) return
        val staging = File(dir.parentFile, "${dir.name}.part")
        staging.deleteRecursively()
        check(staging.mkdirs())
        try {
            for ((file, hash) in hashes) {
                val digest = MessageDigest.getInstance("SHA-256")
                val request = Request.Builder().url(URL + file).build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "CharSpot download failed (HTTP ${response.code})" }
                    val input = checkNotNull(response.body).byteStream()
                    File(staging, file).outputStream().use { stream ->
                        val buffer = ByteArray(32768)
                        var size = 0
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            size += n
                            check(size <= 8_000_000) { "Unexpected CharSpot download size" }
                            digest.update(buffer, 0, n)
                            stream.write(buffer, 0, n)
                        }
                    }
                }
                check(digest.digest().joinToString("") { "%02x".format(it) } == hash) {
                    "CharSpot checksum mismatch for $file"
                }
            }
            if (dir.exists()) dir.deleteRecursively()
            check(staging.renameTo(dir))
        } finally {
            staging.deleteRecursively()
        }
    }

    suspend fun recognize(bitmap: Bitmap, lines: List<EngineLine>, language: OcrLanguage) =
        withContext(Dispatchers.Default) {
            synchronized(this@CharspotModels) {
                val model = engine ?: (Class.forName("chimahon.local.ocr.CharspotNano")
                    .getConstructor(File::class.java).newInstance(dir) as Charspot).also { engine = it }
                model.read(bitmap, lines, language)
            }
        }

    @Synchronized
    fun delete() {
        engine?.close()
        engine = null
        dir.deleteRecursively()
    }
}
