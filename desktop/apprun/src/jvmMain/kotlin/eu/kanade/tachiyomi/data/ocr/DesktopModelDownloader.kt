package eu.kanade.tachiyomi.data.ocr

import android.content.Context
import android.net.Uri
import chimahon.dictionary.hasNewerRevision
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.model.ModelBundleInstaller
import eu.kanade.tachiyomi.data.model.ModelVersionResolver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.toast
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.withUIContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ModelDownloader(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val versionResolver: ModelVersionResolver,
    preferenceStore: PreferenceStore,
) {
    companion object {
        private const val MODELS_VERSION = "2.8"
        private const val RELEASE_URL =
            "https://github.com/Chimahon/chimahon-local-models/releases/download/v"
        private const val PADDLE_DIR = "paddle_ocr"
        private const val LENS_DIR = "screenai_models"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lensDownloading = AtomicBoolean(false)
    private val paddleDownloading = AtomicBoolean(false)

    private val installedLensVersion =
        preferenceStore.getString(Preference.appStateKey("ocr_lens_model_version"), "")
    private val installedPaddleVersion =
        preferenceStore.getString(Preference.appStateKey("ocr_paddle_model_version"), "")
    private val knownVersion =
        preferenceStore.getString(Preference.appStateKey("ocr_models_known_version"), "")

    val latestVersion: String
        get() = knownVersion.get().ifBlank { MODELS_VERSION }

    val lensVersionInstalled: String
        get() = installedLensVersion.get().ifBlank { latestVersion }

    val paddleVersionInstalled: String
        get() = installedPaddleVersion.get().ifBlank { latestVersion }

    val hasLensUpdate: Boolean
        get() = isDownloaded && hasNewerRevision(lensVersionInstalled, latestVersion)

    val hasPaddleUpdate: Boolean
        get() = isPaddleDownloaded && hasNewerRevision(paddleVersionInstalled, latestVersion)

    suspend fun checkForUpdates(): Boolean {
        val latest = versionResolver.latestOcrVersion() ?: return false
        if (isDownloaded && installedLensVersion.get().isBlank()) installedLensVersion.set(MODELS_VERSION)
        if (isPaddleDownloaded && installedPaddleVersion.get().isBlank()) installedPaddleVersion.set(MODELS_VERSION)
        if (knownVersion.get().isBlank()) {
            knownVersion.set(MODELS_VERSION)
        }
        if (hasNewerRevision(latestVersion, latest)) {
            knownVersion.set(latest)
        }
        return true
    }

    private fun desktopPlatform(): String? {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        val isX64 = arch == "amd64" || arch == "x86_64" || arch == "x64"
        if (!isX64) return null
        return when {
            "win" in os -> "windows-x64"
            "linux" in os -> "linux-x64"
            else -> null
        }
    }

    private fun lensArchiveName(platform: String): String = "screenai-$platform.zip"
    private fun paddleArchiveName(platform: String): String = "paddle-ocr-$platform.zip"

    private fun screenAiLibRelPath(platform: String): String =
        if (platform.startsWith("windows")) "lib/$platform/chromescreenai.dll" else "lib/$platform/libchromescreenai.so"

    private fun paddleLibRelPath(platform: String): String =
        if (platform.startsWith("windows")) "lib/$platform/libpaddle_ocr.dll" else "lib/$platform/libpaddle_ocr.so"

    val isDownloaded: Boolean
        get() = desktopPlatform()?.let { platform ->
            ModelBundleInstaller.recover(context.filesDir, LENS_DIR)
            val root = File(context.filesDir, LENS_DIR)
            val hasNative = File(root, screenAiLibRelPath(platform)).let { it.isFile && it.length() > 0L }
            val hasChromeGocr = File(root, "gocr/gocr_models/detection/gocr_group_rpn_text_detection_model_2024_q4.tflite")
                .let { it.isFile && it.length() > 0L }
            hasNative && (hasChromeGocr || requiredLensFiles(platform).all { it.isFile && it.length() > 0L })
        } ?: false

    val isPaddleDownloaded: Boolean
        get() = desktopPlatform()?.let { platform ->
            ModelBundleInstaller.recover(context.filesDir, PADDLE_DIR)
            requiredPaddleFiles(platform).all { it.isFile && it.length() > 0L }
        } ?: false

    fun deleteLensModels(): Boolean = deleteDir(File(context.filesDir, LENS_DIR)) {
        installedLensVersion.delete()
    }

    fun deletePaddleModels(): Boolean = deleteDir(File(context.filesDir, PADDLE_DIR)) {
        installedPaddleVersion.delete()
    }

    private fun deleteDir(dir: File, onDeleted: () -> Unit): Boolean = synchronized(ModelBundleInstaller) {
        val previous = File(dir.parentFile, ".${dir.name}.previous")
        val deleted = (!dir.exists() || dir.deleteRecursively()) &&
            (!previous.exists() || previous.deleteRecursively())
        if (deleted) onDeleted()
        deleted
    }

    private fun requiredLensFiles(platform: String): List<File> {
        val root = File(context.filesDir, LENS_DIR)
        return listOf(
            File(root, screenAiLibRelPath(platform)),
            File(root, "lots_multiscript_v8_runner.binarypb"),
            File(root, "lots_multiscript_v8_engine_patched.binarypb"),
            File(root, "third_party/lens/line_detector/v688492737/gocr_group_rpn_text_detection_config_2024_q4.binarypb"),
            File(root, "third_party/lens/line_recognition/v678672708/recognizer_jpan.tflite"),
            File(root, "third_party/lens/line_recognition/v678672708/recognizer_jpan_lm.compact_fst.gz"),
        )
    }

    private fun requiredPaddleFiles(platform: String): List<File> {
        val root = File(context.filesDir, PADDLE_DIR)
        return listOf(
            File(root, "manga_det_fp16.param"),
            File(root, "manga_det_fp16.bin"),
            File(root, "manga_rec_fp16.param"),
            File(root, "manga_rec_fp16.bin"),
            File(root, "ppocrv6_dict.txt"),
            File(root, paddleLibRelPath(platform)),
        )
    }

    fun triggerDownload(force: Boolean = false) {
        if (isDownloaded && !force) return
        if (!lensDownloading.compareAndSet(false, true)) return
        scope.launch {
            try {
                downloadWithNotifications(
                    progressText = "Downloading Chrome AI OCR models...",
                    successText = "Chrome AI OCR models downloaded successfully",
                ) {
                    downloadAndExtract()
                }
            } finally {
                lensDownloading.set(false)
            }
        }
    }

    fun triggerPaddleDownload(force: Boolean = false) {
        if (isPaddleDownloaded && !force) return
        if (!paddleDownloading.compareAndSet(false, true)) return
        scope.launch {
            try {
                downloadWithNotifications(
                    progressText = "Downloading Paddle OCR models...",
                    successText = "Paddle OCR models downloaded successfully",
                ) {
                    downloadPaddleAndExtract()
                }
            } finally {
                paddleDownloading.set(false)
            }
        }
    }

    private fun versionDownloadedFrom(): String = latestVersion

    private suspend fun downloadWithNotifications(
        progressText: String,
        successText: String,
        download: suspend () -> Result<Unit>,
    ): Result<Unit> {
        withUIContext { context.toast(progressText) }
        context.notify(
            Notifications.ID_OCR_PROGRESS,
            Notifications.CHANNEL_OCR_MODEL_DOWNLOAD,
        ) {
            setSmallIcon(android.R.drawable.stat_sys_download)
            setContentTitle("Downloading OCR models")
            setContentText(progressText)
            setOngoing(true)
            setOnlyAlertOnce(true)
        }
        val result = download()
        context.cancelNotification(Notifications.ID_OCR_PROGRESS)
        if (result.isSuccess) {
            withUIContext { context.toast(successText) }
            context.notify(
                Notifications.ID_OCR_PROGRESS,
                Notifications.CHANNEL_OCR_MODEL_DOWNLOAD,
            ) {
                setSmallIcon(android.R.drawable.stat_sys_download_done)
                setContentTitle("OCR models ready")
                setContentText(successText)
                setAutoCancel(true)
                setOngoing(false)
            }
        } else {
            val message = result.exceptionOrNull()?.message ?: "Unknown error"
            withUIContext { context.toast("OCR model download failed: $message") }
            context.notify(
                Notifications.ID_OCR_PROGRESS,
                Notifications.CHANNEL_OCR_MODEL_DOWNLOAD,
            ) {
                setSmallIcon(android.R.drawable.stat_sys_warning)
                setContentTitle("OCR model download failed")
                setContentText(message)
                setAutoCancel(true)
                setOngoing(false)
            }
        }
        return result
    }

    suspend fun updateInstalledModels(): Result<Unit> {
        if (hasLensUpdate) {
            val result = downloadWithNotifications(
                "Updating Chrome AI OCR models...",
                "Chrome AI OCR models updated",
            ) { downloadAndExtract() }
            if (result.isFailure) return result
        }
        if (hasPaddleUpdate) {
            val result = downloadWithNotifications(
                "Updating Paddle OCR models...",
                "Paddle OCR models updated",
            ) { downloadPaddleAndExtract() }
            if (result.isFailure) return result
        }
        return Result.success(Unit)
    }

    suspend fun downloadAndExtract(): Result<Unit> = downloadBundle(LENS_DIR)

    suspend fun downloadPaddleAndExtract(): Result<Unit> = downloadBundle(PADDLE_DIR)

    private suspend fun downloadBundle(bundle: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val platform = desktopPlatform()
                ?: return@withContext Result.failure(
                    UnsupportedOperationException(
                        "On-device OCR models are available for Windows x64 and Linux x64 only",
                    ),
                )
            val version = versionDownloadedFrom()
            val zipName = if (bundle == LENS_DIR) lensArchiveName(platform) else paddleArchiveName(platform)
            val url = "$RELEASE_URL$version/$zipName"
            val request = Request.Builder().url(url).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        RuntimeException("Download failed: HTTP ${response.code}"),
                    )
                }

                val body = response.body ?: return@withContext Result.failure(
                    RuntimeException("Empty response body"),
                )

                body.byteStream().use { input -> extractZip(input, bundle, platform) }
            }
            onBundleInstalled(bundle, version)

            return@withContext Result.success(Unit)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
    }

    suspend fun importFromUri(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val source = UniFile.fromUri(context, uri)
                ?: return@withContext Result.failure(RuntimeException("Could not open file"))
            val platform = desktopPlatform() ?: error("Unsupported desktop OS/arch")
            val bundle = source.openInputStream().use { input ->
                ModelBundleInstaller.install(input, context.filesDir) { detectedBundle ->
                    if (detectedBundle == LENS_DIR) {
                        listOf(screenAiLibRelPath(platform))
                    } else {
                        requiredRelativePaths(detectedBundle, platform)
                    }
                }
            }
            onBundleInstalled(bundle, versionDownloadedFrom())
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun onBundleInstalled(bundle: String, version: String) {
        if (bundle == LENS_DIR) {
            installedLensVersion.set(version)
            Injekt.get<LocalOcrBridge>().invalidateModels()
        } else {
            installedPaddleVersion.set(version)
            Injekt.get<PaddleOcrBridge>().invalidateModels()
        }
    }

    private fun requiredRelativePaths(bundle: String, platform: String): List<String> {
        val bundleRoot = File(context.filesDir, bundle)
        val required = if (bundle == LENS_DIR) requiredLensFiles(platform) else requiredPaddleFiles(platform)
        return required.map { it.relativeTo(bundleRoot).path }
    }

    private fun extractZip(input: InputStream, bundle: String, platform: String) {
        ModelBundleInstaller.install(input, context.filesDir, bundle, requiredRelativePaths(bundle, platform))
    }
}

private fun Context.cancelNotification(id: Int) {
    val manager = androidx.core.app.NotificationManagerCompat.from(this)
    manager.cancel(id)
}
