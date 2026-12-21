package desktop.extension

import io.github.kksimp.dex2jvm.Main
import logcat.LogPriority
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Obtains a JVM `source.jar` for an extension install, with APK fallback.
 *
 * Some extension repos publish JVM jars next to their APKs (Keiyoushi manga
 * flow used since §44: try the `.jar` URL first). APK-only repos (e.g.
 * Yuzono anime, 720 APKs / 0 JARs) are converted in-process:
 * `classes*.dex` -> JVM bytecode via dex2jvm (built from the pinned
 * `:dex2jvm` source subproject, Apache-2.0; built to pass HotSpot's strict
 * verifier incl. R8-minified code — dex2jar's output frequently fails it,
 * see docs/test-results.md §§52-55), the APK's binary manifest is
 * parsed ([BinaryManifestParser]) and re-emitted as text XML (what the
 * loaders regex-parse), and `res/`/`assets/` resources are carried over.
 * Conversion happens at install time only; nothing is spawned.
 */
object ApkConverter {

    /**
     * Downloads the extension for [url] into `downloadDir/<basePkgName>.jar`,
     * trying the `.jar` sibling first for `.apk` URLs and converting the APK
     * when no jar is published. Returns the jar file, or null on failure
     * (callers surface this as InstallStep.Error).
     */
    fun obtainJar(client: OkHttpClient, url: String, downloadDir: File, basePkgName: String): File? {
        val jarFile = File(downloadDir, "$basePkgName.jar")
        if (!url.endsWith(".apk")) {
            return if (downloadTo(client, url, jarFile)) jarFile else null
        }
        val jarUrl = url.dropLast(4) + ".jar"
        if (downloadTo(client, jarUrl, jarFile)) return jarFile
        val apkFile = File(downloadDir, "$basePkgName.apk")
        if (!downloadTo(client, url, apkFile)) return null
        logcat(LogPriority.INFO) { "No JVM jar at $jarUrl; converting APK ${apkFile.name} via dex2jvm" }
        return if (convertApkToJar(apkFile, jarFile)) jarFile else null
    }

    private fun downloadTo(client: OkHttpClient, url: String, dest: File): Boolean {
        dest.delete()
        val ok = try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) {
                    false
                } else {
                    dest.outputStream().use { output ->
                        response.body.byteStream().use { input -> input.copyTo(output) }
                    }
                    dest.length() > 0L
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Download failed: $url" }
            false
        }
        if (!ok) dest.delete()
        return ok && dest.isFile
    }

    fun convertApkToJar(apkFile: File, outJar: File): Boolean {
        return try {
            val dexBytesList = mutableListOf<ByteArray>()
            var manifestBytes: ByteArray? = null
            val resourceEntries = mutableListOf<Pair<String, ByteArray>>()
            ZipFile(apkFile).use { zip ->
                zip.entries().asSequence().forEach { entry ->
                    val name = entry.name
                    when {
                        name == "AndroidManifest.xml" ->
                            manifestBytes = zip.getInputStream(entry).readBytes()
                        name.matches(Regex("classes\\d*\\.dex")) ->
                            dexBytesList += zip.getInputStream(entry).readBytes()
                        name.startsWith("res/") || name.startsWith("assets/") || name == "resources.arsc" ->
                            resourceEntries += name to zip.getInputStream(entry).readBytes()
                    }
                }
            }
            if (dexBytesList.isEmpty()) {
                logcat(LogPriority.WARN) { "APK has no classes*.dex: ${apkFile.name}" }
                return false
            }
            val parsedManifest = manifestBytes?.let { BinaryManifestParser.parse(it) }
            // Convert all dex files in one dex2jvm run (multi-dex aware). Its
            // output passes HotSpot's strict verifier (correct stack-map
            // frames with precise register typing), unlike dex2jar output on
            // R8-minified code — no post-hoc frame repair needed (§55).
            // Returns the number of classes written (0 = nothing usable).
            val tmpJar = Files.createTempFile("dex2jvm-", ".jar").toFile()
            val convertedCount = try {
                Main.run(dexBytesList, tmpJar.toPath())
            } finally {
                // tmpJar deleted after merge below via use-block cleanup
            }
            outJar.parentFile?.mkdirs()
            var classCount = 0
            try {
                ZipOutputStream(outJar.outputStream()).use { out ->
                    val written = HashSet<String>()
                    fun writeEntry(name: String, bytes: ByteArray) {
                        if (!written.add(name)) return
                        out.putNextEntry(ZipEntry(name))
                        out.write(bytes)
                        out.closeEntry()
                    }
                    if (tmpJar.isFile) {
                        ZipFile(tmpJar).use { zip ->
                            zip.entries().asSequence().forEach { entry ->
                                if (entry.name.startsWith("META-INF/") || entry.name.endsWith("/")) return@forEach
                                val bytes = zip.getInputStream(entry).readBytes()
                                writeEntry(entry.name, bytes)
                                if (entry.name.endsWith(".class")) classCount++
                            }
                        }
                    }
                    for ((name, bytes) in resourceEntries) writeEntry(name, bytes)
                    writeEntry("AndroidManifest.xml", buildTextManifest(parsedManifest).toByteArray(Charsets.UTF_8))
                }
            } finally {
                tmpJar.delete()
            }
            if (convertedCount <= 0) classCount = 0
            if (classCount == 0) {
                logcat(LogPriority.WARN) { "APK conversion produced no classes: ${apkFile.name}" }
                outJar.delete()
                false
            } else {
                true
            }
        } catch (t: Throwable) {
            logcat(LogPriority.ERROR, t) { "APK conversion failed for ${apkFile.name}" }
            outJar.delete()
            false
        }
    }

    private fun buildTextManifest(parsed: BinaryManifestParser.Parsed?): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"")
            .append(escapeXml(parsed?.pkg.orEmpty()))
            .append("\">\n")
        sb.append("    <application>\n")
        parsed?.metaData?.forEach { (key, value) ->
            sb.append("        <meta-data android:name=\"")
                .append(escapeXml(key))
                .append("\" android:value=\"")
                .append(escapeXml(value))
                .append("\" />\n")
        }
        sb.append("    </application>\n</manifest>\n")
        return sb.toString()
    }

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
