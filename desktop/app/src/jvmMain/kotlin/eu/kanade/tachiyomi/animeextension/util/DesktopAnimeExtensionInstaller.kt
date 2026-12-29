package eu.kanade.tachiyomi.animeextension.util

import android.content.Context
import desktop.extension.ApkConverter
import eu.kanade.tachiyomi.animeextension.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import logcat.LogPriority
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Desktop replacement for the Android APK-based AnimeExtensionInstaller.
 * Downloads the extension JAR (converting the APK in-process when the repo
 * publishes no jar, via [ApkConverter]) and stores it as a JVM bundle under
 * `filesDir/exts-anime/<pkg>/` (source.jar + resources + meta.json), mirroring
 * the manga [eu.kanade.tachiyomi.extension.util.ExtensionInstaller] leaf.
 * Bundles are instantiated by AnimeExtensionLoader (DesktopAnimeExtensionLoader).
 */
internal class AnimeExtensionInstaller(
    private val context: Context,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeSteps = ConcurrentHashMap<Long, MutableStateFlow<InstallStep>>()
    private val activeFlows = ConcurrentHashMap<String, MutableStateFlow<InstallStep>>()
    private val httpClient: okhttp3.OkHttpClient = Injekt.get<NetworkHelper>().client

    fun downloadAndInstall(url: String, extension: AnimeExtension): Flow<InstallStep> {
        val basePkgName = stripSourceIdSuffix(extension.pkgName, extension)
        val jobKey = "$basePkgName:${extension.signatureHash}"
        val downloadId = (basePkgName + "_" + extension.signatureHash).toDownloadId()
        // A second click / duplicate request for an install already in flight
        // joins that job: cancelling the coroutine would not stop the blocking
        // HTTP download + dex2jvm conversion, so two runs would race on the
        // same bundle directory (and convert the APK twice).
        val inFlight = activeFlows[jobKey]
        if (inFlight != null && activeJobs[jobKey]?.isActive == true) {
            return inFlight.asStateFlow()
        }
        cancelInstall(jobKey)

        val step = MutableStateFlow(InstallStep.Pending)
        activeSteps[downloadId] = step
        activeFlows[jobKey] = step

        val job = scope.launch {
            val bundleDir = File(File(context.filesDir, "exts-anime"), basePkgName)
            try {
                val existed = File(bundleDir, "meta.json").isFile
                step.value = InstallStep.Downloading
                val downloadDir = File(context.cacheDir, "ext-downloads").apply { mkdirs() }
                // JVM jar if the repo publishes one; otherwise download the APK
                // and convert classes.dex in-process (ApkConverter). Yuzono
                // (the maintained anime repo) is APK-only.
                val jarFile = ApkConverter.obtainJar(httpClient, url, downloadDir, basePkgName)
                    ?: throw IllegalStateException("Failed to download anime extension (no JVM jar published and APK conversion unavailable): $url")

                step.value = InstallStep.Installing
                bundleDir.mkdirs()
                AnimeExtensionLoader.unload(basePkgName)
                jarFile.copyTo(File(bundleDir, "source.jar"), overwrite = true)
                extractResources(jarFile, File(bundleDir, "resources"))
                val iconUrl = when (extension) {
                    is AnimeExtension.Available -> extension.iconUrl
                    else -> null
                }
                cacheBundleIcon(bundleDir, iconUrl)
                writeMeta(bundleDir, extension)
                // Same notification contract as the manga leaf: upstream
                // AnimeExtensionManager updates its installed map (and the
                // anime SourceManager refreshes Browse sources) only from
                // AnimeExtensionInstallReceiver broadcasts.
                if (existed) {
                    AnimeExtensionInstallReceiver.notifyReplaced(context, basePkgName)
                } else {
                    AnimeExtensionInstallReceiver.notifyAdded(context, basePkgName)
                }
                step.value = InstallStep.Installed
            } catch (e: Exception) {
                if (e is InterruptedException) {
                    // canceled
                } else {
                    logcat(LogPriority.ERROR, e) { "Failed to install anime extension $basePkgName" }
                    step.value = InstallStep.Error
                }
            }
        }

        activeJobs[jobKey] = job
        activeJobs[basePkgName] = job

        return step.asStateFlow()
            .onCompletion {
                activeJobs.remove(jobKey)
                activeJobs.remove(basePkgName)
                activeSteps.remove(downloadId)
                activeFlows.remove(jobKey)
                job.cancel()
            }
    }

    fun cancelInstall(pkgName: String) {
        activeJobs.remove(pkgName)?.cancel()
    }

    fun uninstallApk(pkgName: String) {
        val basePkgName = stripSourceIdSuffix(pkgName)
        AnimeExtensionLoader.uninstallPrivateExtension(context, basePkgName)
        activeJobs.remove(pkgName)?.cancel()
        AnimeExtensionInstallReceiver.notifyRemoved(context, basePkgName)
    }

    fun updateInstallStep(downloadId: Long, step: InstallStep) {
        activeSteps[downloadId]?.let { it.value = step }
    }

    private fun cacheBundleIcon(bundleDir: File, iconUrl: String?) {
        if (iconUrl.isNullOrBlank()) return
        val iconFile = File(bundleDir, "icon.png")
        runCatching {
            httpClient.newCall(Request.Builder().url(iconUrl).build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    iconFile.outputStream().use { out -> resp.body.byteStream().use { it.copyTo(out) } }
                }
            }
        }
    }

    private fun extractResources(jarFile: File, resourcesDir: File) {
        resourcesDir.mkdirs()
        ZipFile(jarFile).use { zip ->
            zip.entries().asSequence().forEach { entry ->
                if (entry.name.endsWith("/") || entry.name.endsWith(".class")) return@forEach
                val target = File(resourcesDir, entry.name)
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    private fun writeMeta(bundleDir: File, extension: AnimeExtension) {
        val obj = buildJsonObject {
            put("pkgName", stripSourceIdSuffix(extension.pkgName, extension))
            put("name", extension.name)
            put("versionName", extension.versionName)
            put("versionCode", extension.versionCode)
            put("libVersion", extension.libVersion)
            extension.lang?.let { put("lang", it) }
            put("isNsfw", extension.isNsfw)
            put("isTorrent", extension.isTorrent)
            put("signatureHash", extension.signatureHash)
            extension.repoName?.let { put("repoName", it) }
            put("sources", buildJsonArray {
                val sources: List<Triple<Long, String, String>> = when (extension) {
                    is AnimeExtension.Available -> extension.sources.map { Triple(it.id, it.name, it.lang) }
                    is AnimeExtension.Installed -> extension.sources.map { Triple(it.id, it.name, it.lang) }
                    is AnimeExtension.Untrusted -> emptyList()
                }
                sources.forEach { (id, name, lang) ->
                    add(buildJsonObject {
                        put("id", id)
                        put("name", name)
                        put("lang", lang)
                    })
                }
            })
        }
        File(bundleDir, "meta.json").writeText(obj.toString())
    }

    private fun String.toDownloadId(): Long = hashCode().toLong() and 0xFFFFFFFFL

    companion object {
        private val SOURCE_ID_SUFFIX = Regex("-\\d+$")

        internal fun stripSourceIdSuffix(pkgName: String, extension: AnimeExtension? = null): String {
            if (extension is AnimeExtension.Available && extension.sources.size == 1) {
                val suffix = "-${extension.sources.single().id}"
                if (pkgName.endsWith(suffix)) {
                    return pkgName.removeSuffix(suffix)
                }
            }
            return pkgName.replace(SOURCE_ID_SUFFIX, "")
        }
    }
}
