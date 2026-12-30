package eu.kanade.tachiyomi.data.updater

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import desktop.updater.DesktopHotUpdater
import desktop.updater.DesktopUpdateManifest
import desktop.updater.InstalledModulesState
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.awt.Desktop
import java.io.File
import java.lang.ref.WeakReference
import java.net.URI

/**
 * Desktop leaf replacing Android's APK [AppUpdateDownloadJob].
 *
 * Implements modular background hot updates:
 * 1. Fetches `desktop-manifest.json` from the rolling `desktop-channel` release.
 * 2. Diffs `app`, `deps-<os>-<arch>` and `native-<os>-<arch>` hashes against `updates/installed.json`.
 * 3. Downloads only changed modules into side-by-side `updates/modules/<name>-<hash>/` folders
 *    while the running app stays responsive (zero locked-file overwrites on Windows).
 * 4. Verifies SHA-256, writes `updates/pending.env`, and relaunches via the bootstrapper.
 */
class AppUpdateDownloadJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val notifier = AppUpdateNotifier(context)
    private val network: NetworkHelper by injectLazy()
    private val json: Json by lazy { Injekt.get() }

    @Volatile
    private var activeCall: okhttp3.Call? = null

    @Volatile
    private var cancelledByUser: Boolean = false

    override suspend fun doWork(): Result {
        val url = inputData.getString(EXTRA_DOWNLOAD_URL) ?: return Result.failure()
        val title = inputData.getString(EXTRA_DOWNLOAD_TITLE) ?: "Chimahon"
        instance = WeakReference(this)

        val installDir = DesktopHotUpdater.installDir()
        if (installDir == null || !url.endsWith(DesktopHotUpdater.MANIFEST_NAME)) {
            // Dev checkout or non-manifest link: open GitHub release page cleanly.
            val targetUrl = AppUpdateNotifier.releasePageUrl ?: url
            withUIContext {
                context.toast("Opening release page for $title...")
                runCatching {
                    if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(targetUrl))
                }
            }
            return Result.success()
        }

        return withIOContext {
            try {
                notifier.onDownloadStarted(title)
                val manifestCall = network.client.newCall(GET(url))
                activeCall = manifestCall
                val manifestBody = manifestCall.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Manifest HTTP ${resp.code} ($url)")
                    }
                    resp.body.string()
                }
                val manifest = json.decodeFromString<DesktopUpdateManifest>(manifestBody)
                val installed = DesktopHotUpdater.readInstalledState(installDir)

                val depsKey = DesktopHotUpdater.platformKey("deps")
                val nativeKey = DesktopHotUpdater.platformKey("native")
                val desiredKeys = listOf("app", depsKey, nativeKey, "res").filter { it in manifest.modules }
                val toDownload = desiredKeys.filter { key ->
                    val mod = manifest.modules[key] ?: return@filter false
                    val existingHash = installed.hashes[key]
                    val existingDir = installed.dirs[key]?.let { File(installDir, it) }
                    existingHash != mod.hash || existingDir == null || !existingDir.isDirectory
                }

                val newHashes = installed.hashes.toMutableMap()
                val newDirs = installed.dirs.toMutableMap()

                val totalBytes = toDownload.sumOf { manifest.modules[it]?.size ?: 0L }.coerceAtLeast(1L)
                var downloadedBytes = 0L

                val modulesRoot = File(installDir, "updates/modules").apply { mkdirs() }
                val stagingRoot = File(installDir, "updates/tmp").apply { mkdirs() }

                for (key in toDownload) {
                    if (cancelledByUser || isStopped) return@withIOContext Result.failure()
                    val mod = manifest.modules.getValue(key)
                    val shortHash = mod.hash.take(12)
                    val slotName = "$key-$shortHash"
                    val slotDir = File(modulesRoot, slotName)
                    val relSlot = "updates/modules/$slotName"

                    val tmpFile = File(stagingRoot, "$slotName.download")
                    val call = network.client.newCall(GET(mod.url))
                    activeCall = call
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("Download failed for $key: HTTP ${resp.code}")
                        }
                        val body = resp.body
                        val buf = ByteArray(65536)
                        tmpFile.outputStream().buffered().use { out ->
                            body.byteStream().use { inp ->
                                var n: Int
                                var lastPct = -1
                                while (inp.read(buf).also { n = it } > 0) {
                                    if (cancelledByUser || isStopped) {
                                        tmpFile.delete()
                                        return@withIOContext Result.failure()
                                    }
                                    out.write(buf, 0, n)
                                    downloadedBytes += n
                                    val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        notifier.onProgressChange(pct)
                                    }
                                }
                            }
                        }
                    }

                    val actualHash = DesktopHotUpdater.sha256(tmpFile)
                    if (!actualHash.equals(mod.hash, ignoreCase = true)) {
                        tmpFile.delete()
                        throw SecurityException("SHA-256 mismatch for $key (expected ${mod.hash}, got $actualHash)")
                    }

                    slotDir.deleteRecursively()
                    slotDir.mkdirs()
                    if (mod.kind.equals("jar", ignoreCase = true)) {
                        tmpFile.copyTo(File(slotDir, "app.jar"), overwrite = true)
                    } else {
                        DesktopHotUpdater.unzipTo(tmpFile, slotDir)
                    }
                    tmpFile.delete()

                    newHashes[key] = mod.hash
                    newDirs[key] = relSlot
                }

                stagingRoot.deleteRecursively()
                DesktopHotUpdater.writeInstalledState(
                    installDir,
                    InstalledModulesState(
                        version = manifest.version,
                        hashes = newHashes,
                        dirs = newDirs,
                    ),
                )
                DesktopHotUpdater.writePendingEnv(
                    installDir = installDir,
                    appRelDir = newDirs["app"],
                    libRelDir = newDirs[depsKey],
                    nativeRelDir = newDirs[nativeKey],
                    resRelDir = newDirs["res"],
                )
                notifier.cancel()
                withUIContext {
                    context.toast("Update ${manifest.version} ready — restarting Chimahon...")
                }
                delay(1200L)
                DesktopHotUpdater.relaunch(installDir)
                Result.success()
            } catch (e: Exception) {
                if (!cancelledByUser) {
                    System.err.println("[desktop-updater] update failed: $e")
                    notifier.onDownloadError(title, url, e.message)
                    withUIContext {
                        context.toast("Update failed: ${e.message ?: "check network"}")
                    }
                }
                Result.failure()
            } finally {
                activeCall = null
            }
        }
    }

    companion object {
        private const val TAG = "AppUpdateDownload"

        const val PACKAGE_INSTALLED_ACTION =
            "${BuildConfig.APPLICATION_ID}.SESSION_SELF_API_PACKAGE_INSTALLED"
        internal const val EXTRA_FILE_URI = "${BuildConfig.APPLICATION_ID}.AppInstaller.FILE_URI"
        private const val SCHEDULED_RUN = "scheduled_run"

        const val EXTRA_DOWNLOAD_URL = "DOWNLOAD_URL"
        const val EXTRA_DOWNLOAD_TITLE = "DOWNLOAD_TITLE"

        private var instance: WeakReference<AppUpdateDownloadJob>? = null

        fun start(
            context: Context,
            url: String,
            title: String? = null,
            scheduled: Boolean = false,
        ) {
            val data = Data.Builder()
                .putString(EXTRA_DOWNLOAD_URL, url)
                .putString(EXTRA_DOWNLOAD_TITLE, title)
                .putBoolean(SCHEDULED_RUN, scheduled)
                .build()
            val request = OneTimeWorkRequestBuilder<AppUpdateDownloadJob>()
                .addTag(TAG)
                .setInputData(data)
                .build()
            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request)
        }

        fun stop(context: Context) {
            instance?.get()?.let { job ->
                job.cancelledByUser = true
                job.activeCall?.cancel()
            }
            context.workManager.cancelUniqueWork(TAG)
            AppUpdateNotifier(context).cancel()
        }
    }
}
