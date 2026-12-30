package eu.kanade.tachiyomi.extension.util

import android.content.Context
import desktop.extension.ApkConverter
import eu.kanade.tachiyomi.extension.model.Extension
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
import logcat.LogPriority
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Desktop replacement for the Android APK ExtensionInstaller.
 *
 * Downloads the extension JAR (derived from the repo's apkUrl) into
 * `filesDir/exts/<pkg>/` as `source.jar` for direct in-process JVM loading
 * (see ExtensionLoader), extracts its resources, and writes bundle metadata. The
 * existing ExtensionManager then picks the bundle up through the same
 * install broadcast contract Android uses (delivered in-process here).
 */
internal class ExtensionInstaller(
    private val context: Context,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeSteps = ConcurrentHashMap<Long, MutableStateFlow<InstallStep>>()
    private val httpClient: okhttp3.OkHttpClient = Injekt.get<NetworkHelper>().client

    fun downloadAndInstall(url: String, extension: Extension): Flow<InstallStep> {
        val basePkgName = stripSourceIdSuffix(extension.pkgName, extension)
        val downloadId = (basePkgName + "_" + extension.signatureHash).toDownloadId()
        cancelInstall(basePkgName)

        val step = MutableStateFlow(InstallStep.Pending)
        activeSteps[downloadId] = step

        val job = scope.launch {
            val bundleDir = ExtensionLoader.getBundleDir(context, basePkgName)
            try {
                step.value = InstallStep.Downloading
                val downloadDir = File(context.cacheDir, "ext-downloads").apply { mkdirs() }
                // JVM jar if the repo publishes one; otherwise download the APK
                // and convert classes.dex in-process (ApkConverter).
                val jarFile = ApkConverter.obtainJar(httpClient, url, downloadDir, basePkgName)
                    ?: throw IllegalStateException("Failed to download extension (no JVM jar published and APK conversion unavailable): $url")

                step.value = InstallStep.Installing
                bundleDir.mkdirs()
                ExtensionLoader.unload(basePkgName)
                jarFile.copyTo(File(bundleDir, "source.jar"), overwrite = true)
                File(bundleDir, "classes.js").delete()
                extractResources(jarFile, File(bundleDir, "resources"))
                val iconUrl = when (extension) {
                    is Extension.Available -> extension.iconUrl
                    is Extension.Installed -> extension.iconUrl
                    is Extension.Untrusted -> null
                }
                cacheBundleIcon(bundleDir, iconUrl)
                val existed = File(bundleDir, "meta.json").exists()
                ExtensionLoader.writeMeta(
                    bundleDir,
                    ExtensionLoader.ExtMeta(
                        pkgName = basePkgName,
                        name = extension.name,
                        versionName = extension.versionName,
                        versionCode = extension.versionCode,
                        libVersion = extension.libVersion,
                        lang = extension.lang,
                        isNsfw = extension.isNsfw,
                        signatureHash = extension.signatureHash,
                        storeName = extension.storeName,
                        iconUrl = iconUrl,
                        trusted = true,
                    ),
                    sources = when (extension) {
                        is Extension.Available -> extension.sources.map { it.toStubSource() }
                        is Extension.Installed -> extension.sources
                        is Extension.Untrusted -> emptyList()
                    },
                )
                if (existed) {
                    ExtensionInstallReceiver.notifyReplaced(context, basePkgName)
                } else {
                    ExtensionInstallReceiver.notifyAdded(context, basePkgName)
                }
                step.value = InstallStep.Installed
            } catch (e: Exception) {
                if (e is InterruptedException) {
                    // canceled
                } else {
                    logcat(LogPriority.ERROR, e) { "Failed to install extension $basePkgName" }
                    step.value = InstallStep.Error
                }
            }
        }

        activeJobs[basePkgName] = job

        return step.asStateFlow()
            .onCompletion {
                activeJobs.remove(basePkgName)
                activeSteps.remove(downloadId)
                job.cancel()
            }
    }

    fun cancelInstall(pkgName: String) {
        val withoutSig = pkgName.substringBefore("_")
        val basePkg = stripSourceIdSuffix(withoutSig)
        activeJobs.remove(basePkg)?.cancel()
        activeJobs.remove(withoutSig)?.cancel()
        activeJobs.remove(pkgName)?.cancel()
    }

    fun uninstallApk(pkgName: String) {
        ExtensionLoader.uninstallPrivateExtension(context, pkgName)
        ExtensionInstallReceiver.notifyRemoved(context, pkgName)
    }

    fun updateInstallStep(downloadId: Long, step: InstallStep) {
        activeSteps[downloadId]?.let { it.value = step }
    }

    private fun cacheBundleIcon(bundleDir: File, iconUrl: String?) {
        val iconFile = File(bundleDir, "icon.png")
        if (!iconUrl.isNullOrBlank()) {
            val downloaded = runCatching {
                httpClient.newCall(Request.Builder().url(iconUrl).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use false
                    iconFile.outputStream().use { out -> resp.body.byteStream().use { it.copyTo(out) } }
                    iconFile.length() > 0L
                }
            }.getOrDefault(false)
            if (downloaded) return
        }
        val embedded = ExtensionLoader.resolveBundleIconFile(bundleDir)
        if (embedded != null && embedded != iconFile) {
            runCatching { embedded.copyTo(iconFile, overwrite = true) }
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

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        const val EXTRA_DOWNLOAD_ID = "ExtensionInstaller.extra.DOWNLOAD_ID"
        private val SOURCE_ID_SUFFIX = Regex("-\\d+$")

        /**
         * Strips the synthetic `-<sourceId>` suffix appended by `GetExtensionsByType`
         * so installed bundle directories and `meta.json` match the repo's base `pkgName`.
         */
        internal fun stripSourceIdSuffix(pkgName: String, extension: Extension? = null): String {
            if (extension is Extension.Available && extension.sources.size == 1) {
                val suffix = "-${extension.sources.single().id}"
                if (pkgName.endsWith(suffix)) {
                    return pkgName.removeSuffix(suffix)
                }
            }
            return pkgName.replace(SOURCE_ID_SUFFIX, "")
        }

        private fun String.toDownloadId(): Long = hashCode().toLong() and 0xFFFFFFFFL
    }
}
