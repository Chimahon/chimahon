package desktop.updater

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.system.exitProcess

@Serializable
data class DesktopUpdateManifest(
    val version: String,
    val tag: String = "",
    val modules: Map<String, DesktopUpdateModule> = emptyMap(),
)

@Serializable
data class DesktopUpdateModule(
    val hash: String,
    val size: Long = 0L,
    val url: String,
    val kind: String = "zip", // "jar" (single app.jar) or "zip" (extracted directory)
)

@Serializable
data class InstalledModulesState(
    val version: String = "",
    val hashes: Map<String, String> = emptyMap(),
    val dirs: Map<String, String> = emptyMap(),
)

/**
 * Modular hot-update state manager.
 *
 * Layout under `<installDir>/updates/`:
 * - `installed.json`  : active module hashes & relative paths
 * - `current.env`     : active `APP_DIR` / `LIB_DIR` / `NATIVE_DIR` read by `chimahon.bat` / `chimahon.sh`
 * - `pending.env`     : staged update atomically swapped to `current.env` by the bootstrapper on restart
 * - `previous.env`    : backup of last known good `current.env` (removed once the new build boots cleanly)
 * - `modules/<k>-<h>/`: immutable side-by-side module slots (never overwrites locked running jars/dlls)
 */
object DesktopHotUpdater {
    const val CHANNEL_TAG = "desktop-channel"
    const val MANIFEST_NAME = "desktop-manifest.json"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun installDir(): File? {
        val prop = System.getProperty("chimahon.installDir")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val dir = File(prop)
        return dir.takeIf { it.isDirectory }
    }

    fun platformKey(module: String): String {
        val os = System.getProperty("os.name", "").lowercase()
        val arch = System.getProperty("os.arch", "").lowercase()
        val osToken = when {
            os.contains("win") -> "windows"
            os.contains("mac") -> "macos"
            else -> "linux"
        }
        val archToken = when {
            arch.contains("aarch64") || arch.contains("arm64") -> "arm64"
            else -> "x64"
        }
        return "$module-$osToken-$archToken"
    }

    fun readInstalledState(installDir: File): InstalledModulesState {
        val file = File(installDir, "updates/installed.json")
        if (!file.isFile) return InstalledModulesState()
        return runCatching { json.decodeFromString<InstalledModulesState>(file.readText()) }
            .getOrDefault(InstalledModulesState())
    }

    fun writeInstalledState(installDir: File, state: InstalledModulesState) {
        val updatesDir = File(installDir, "updates").apply { mkdirs() }
        val tmp = File(updatesDir, "installed.json.tmp")
        val target = File(updatesDir, "installed.json")
        tmp.writeText(json.encodeToString(state))
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun writePendingEnv(
        installDir: File,
        appRelDir: String?,
        libRelDir: String?,
        nativeRelDir: String?,
        resRelDir: String? = null,
    ) {
        val updatesDir = File(installDir, "updates").apply { mkdirs() }
        val lines = buildList {
            if (!appRelDir.isNullOrBlank()) add("APP_DIR=$appRelDir")
            if (!libRelDir.isNullOrBlank()) add("LIB_DIR=$libRelDir")
            if (!nativeRelDir.isNullOrBlank()) add("NATIVE_DIR=$nativeRelDir")
            if (!resRelDir.isNullOrBlank()) add("RES_DIR=$resRelDir")
        }
        val tmp = File(updatesDir, "pending.env.tmp")
        val target = File(updatesDir, "pending.env")
        tmp.writeText(lines.joinToString("\n") + "\n")
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        FileInputStream(file).use { fis ->
            var n: Int
            while (fis.read(buf).also { n = it } > 0) {
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun unzipTo(zipFile: File, destDir: File) {
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath
        ZipInputStream(FileInputStream(zipFile).buffered()).use { zis ->
            val buf = ByteArray(65536)
            var entry = zis.nextEntry
            while (entry != null) {
                val out = File(destDir, entry.name)
                if (!out.canonicalPath.startsWith(canonicalDest)) {
                    throw SecurityException("Zip slip detected: ${entry.name}")
                }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().buffered().use { os ->
                        var n: Int
                        while (zis.read(buf).also { n = it } > 0) {
                            os.write(buf, 0, n)
                        }
                    }
                    if (!System.getProperty("os.name", "").lowercase().contains("win") &&
                        out.name in setOf("ffmpeg", "ffprobe")
                    ) {
                        out.setExecutable(true, false)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    /**
     * Called once the desktop app boots cleanly: removes rollback marker and prunes
     * obsolete side-by-side module folders not referenced by `current.env` or `pending.env`.
     */
    fun markCurrentHealthy() {
        val dir = installDir() ?: return
        val updatesDir = File(dir, "updates")
        if (!updatesDir.isDirectory) return
        runCatching { File(updatesDir, "previous.env").delete() }

        val activePaths = mutableSetOf<String>()
        for (envName in listOf("current.env", "pending.env")) {
            val envFile = File(updatesDir, envName)
            if (!envFile.isFile) continue
            runCatching {
                envFile.readLines().forEach { line ->
                    val v = line.substringAfter('=', "").trim().replace('\\', '/')
                    if (v.isNotEmpty()) activePaths.add(v)
                }
            }
        }

        val modulesDir = File(updatesDir, "modules")
        if (modulesDir.isDirectory) {
            modulesDir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    val rel = "updates/modules/${child.name}"
                    if (rel !in activePaths) {
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }
    }

    fun relaunch(installDir: File) {
        val isWin = System.getProperty("os.name", "").lowercase().contains("win")
        val cmd = if (isWin) {
            val exe = File(installDir, "Chimahon.exe")
            val bat = File(installDir, "chimahon.bat")
            when {
                exe.isFile -> listOf(exe.absolutePath)
                bat.isFile -> listOf("cmd", "/c", bat.absolutePath)
                else -> return
            }
        } else {
            val bin = File(installDir, "Chimahon")
            val sh = File(installDir, "chimahon.sh")
            when {
                bin.isFile -> listOf(bin.absolutePath)
                sh.isFile -> listOf("/bin/sh", sh.absolutePath)
                else -> return
            }
        }
        runCatching {
            ProcessBuilder(cmd)
                .directory(installDir)
                .start()
            exitProcess(0)
        }
    }
}
