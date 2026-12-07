package eu.kanade.tachiyomi.data.model

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Validate a complete bundle before swapping directories, removing obsolete files on success. */
internal object ModelBundleInstaller {
    @Synchronized
    fun recover(filesDir: File, bundle: String) {
        val target = File(filesDir, bundle)
        val previous = File(filesDir, ".$bundle.previous")
        if (previous.exists() && !target.exists()) {
            check(previous.renameTo(target)) { "Could not restore previous model bundle" }
        } else if (previous.exists()) {
            check(previous.deleteRecursively()) { "Could not remove obsolete model files" }
        }
    }

    private val OCR_BUNDLES = setOf("screenai_models", "paddle_ocr")

    @Synchronized
    fun install(input: InputStream, filesDir: File, bundle: String, required: List<String>) {
        require(bundle in OCR_BUNDLES)
        installInternal(input, filesDir, expectedBundle = bundle) { required }
    }

    /**
     * Installs either supported OCR model bundle by detecting its top-level directory
     * (`screenai_models/` or `paddle_ocr/`) during extraction. Returns the installed bundle name.
     */
    @Synchronized
    fun install(
        input: InputStream,
        filesDir: File,
        requiredForBundle: (String) -> List<String>,
    ): String = installInternal(input, filesDir, expectedBundle = null, requiredForBundle)

    private fun installInternal(
        input: InputStream,
        filesDir: File,
        expectedBundle: String?,
        requiredForBundle: (String) -> List<String>,
    ): String {
        filesDir.mkdirs()
        if (expectedBundle != null) {
            recover(filesDir, expectedBundle)
        }
        val staging = File.createTempFile(".${expectedBundle ?: "ocr_bundle"}-", ".staging", filesDir)
        check(staging.delete() && staging.mkdir())
        var bundle = expectedBundle
        var candidate = bundle?.let { File(staging, it).canonicalFile }
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name
                    if (bundle == null) {
                        bundle = OCR_BUNDLES.firstOrNull { path == "$it/" || path.startsWith("$it/") }
                            ?: error("Unexpected model archive entry: $path")
                        candidate = File(staging, bundle).canonicalFile
                    }
                    check(path == "$bundle/" || path.startsWith("$bundle/")) { "Unexpected model archive entry: $path" }
                    val root = candidate!!
                    val file = File(staging, path).canonicalFile
                    check(file == root || file.path.startsWith(root.path + File.separator)) {
                        "Unsafe model archive entry: $path"
                    }
                    if (entry.isDirectory) {
                        check(file.isDirectory || file.mkdirs())
                    } else {
                        file.parentFile?.mkdirs()
                        FileOutputStream(file).use { zip.copyTo(it) }
                    }
                    zip.closeEntry()
                }
            }
            val resolvedBundle = bundle ?: error("The model archive is incomplete")
            replace(candidate!!, filesDir, resolvedBundle, requiredForBundle(resolvedBundle))
            return resolvedBundle
        } finally {
            staging.deleteRecursively()
        }
    }

    @Synchronized
    fun replace(candidate: File, filesDir: File, bundle: String, required: List<String>) {
        require(bundle in setOf("screenai_models", "paddle_ocr", "panel_detector"))
        check(required.all { File(candidate, it).let { file -> file.isFile && file.length() > 0L } }) {
            "The model archive is incomplete"
        }
        recover(filesDir, bundle)
        val target = File(filesDir, bundle)
        val previous = File(filesDir, ".$bundle.previous")
        check(!previous.exists() || previous.deleteRecursively()) { "Could not remove previous model backup" }
        if (target.exists()) check(target.renameTo(previous)) { "Could not back up installed models" }
        if (!candidate.renameTo(target)) {
            if (previous.exists()) check(previous.renameTo(target)) { "Could not restore installed models" }
            error("Could not install model bundle")
        }
        previous.deleteRecursively()
    }
}
