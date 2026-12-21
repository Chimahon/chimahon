package androidx.activity.compose

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * Desktop activity-result launcher for Compose screens: builds the real
 * ManagedActivityResultLauncher (whose constructor is module-internal) around
 * a Swing file/folder chooser implementation of the common
 * ActivityResultContracts. Desktop permissions are always granted; contracts
 * with no desktop analogue receive their canceled result.
 */
private class PickerLauncher<I, O>(
    override val contract: ActivityResultContract<I, O>,
    private val deliver: (O) -> Unit,
) : ActivityResultLauncher<I>() {
    override fun launch(input: I, options: androidx.core.app.ActivityOptionsCompat?) {
        SwingUtilities.invokeLater {
            val result = runCatching { resolve(contract, input) }
                .getOrElse { canceled(contract) }
            @Suppress("UNCHECKED_CAST")
            deliver(result as O)
        }
    }

    override fun unregister() {}
}

@Composable
@Suppress("UNCHECKED_CAST")
fun <I, O> rememberLauncherForActivityResult(
    contract: ActivityResultContract<I, O>,
    onResult: (O) -> Unit,
): ManagedActivityResultLauncher<I, O> {
    val currentOnResult = rememberUpdatedState(onResult)
    return remember(contract) {
        val holderCls = Class.forName("androidx.activity.compose.ActivityResultLauncherHolder")
        val holder = holderCls.getConstructor().newInstance()
        holderCls.getMethod("setLauncher", ActivityResultLauncher::class.java)
            .invoke(holder, PickerLauncher(contract) { result -> currentOnResult.value(result) })
        val managedCls = Class.forName("androidx.activity.compose.ManagedActivityResultLauncher")
        val ctor = managedCls.getConstructor(holderCls, State::class.java)
        ctor.newInstance(holder, mutableStateOf(contract)) as ManagedActivityResultLauncher<I, O>
    }
}

private fun <I, O> resolve(contract: ActivityResultContract<I, O>, input: I): Any? {
    return when (contract) {
        is ActivityResultContracts.GetContent,
        is ActivityResultContracts.OpenDocument -> chooseFile(input)?.let { Uri.fromFile(it) }
        is ActivityResultContracts.GetMultipleContents,
        is ActivityResultContracts.OpenMultipleDocuments -> chooseFiles(input).map { Uri.fromFile(it) }
        is ActivityResultContracts.CreateDocument -> chooseSaveTarget(input)?.let { Uri.fromFile(it) }
        is ActivityResultContracts.OpenDocumentTree -> chooseFolder()?.let { Uri.fromFile(it) }
        is ActivityResultContracts.RequestPermission,
        is ActivityResultContracts.RequestMultiplePermissions -> true
        is ActivityResultContracts.TakePicture -> false
        is ActivityResultContracts.StartActivityForResult -> canceled(contract)
        else -> runCatching { contract.parseResult(Activity.RESULT_CANCELED, Intent()) }.getOrNull()
    }
}

private fun <I, O> canceled(contract: ActivityResultContract<I, O>): Any? = runCatching {
    contract.parseResult(Activity.RESULT_CANCELED, Intent())
}.getOrNull()

private fun newChooser(input: Any?): JFileChooser {
    val chooser = JFileChooser()
    val mimes = when (input) {
        is String -> listOf(input)
        is Array<*> -> input.filterIsInstance<String>()
        else -> emptyList()
    }
    val extensions = mimes.flatMap(::extensionsForMime).distinct()
    if (extensions.isNotEmpty() && "*/*" !in mimes) {
        chooser.fileFilter = FileNameExtensionFilter(mimes.first(), *extensions.toTypedArray())
    }
    return chooser
}

private fun chooseFile(input: Any?): File? {
    val chooser = newChooser(input).apply { fileSelectionMode = JFileChooser.FILES_ONLY }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun chooseFiles(input: Any?): List<File> {
    val chooser = newChooser(input).apply {
        fileSelectionMode = JFileChooser.FILES_ONLY
        isMultiSelectionEnabled = true
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        chooser.selectedFiles.toList()
    } else {
        emptyList()
    }
}

private fun chooseSaveTarget(input: Any?): File? {
    val chooser = JFileChooser().apply {
        fileSelectionMode = JFileChooser.FILES_ONLY
        (input as? String)?.takeIf { it.isNotBlank() }?.let { suggested ->
            selectedFile = File(currentDirectory, suggested)
        }
    }
    if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val file = chooser.selectedFile
    runCatching {
        file.parentFile?.mkdirs()
        if (!file.exists()) file.createNewFile()
    }
    return file
}

private fun chooseFolder(): File? {
    val chooser = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun extensionsForMime(mime: String): List<String> = when {
    mime.startsWith("image/") -> listOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg")
    mime.startsWith("audio/") -> listOf("mp3", "ogg", "wav", "m4a", "flac")
    mime.startsWith("video/") -> listOf("mp4", "mkv", "webm", "avi", "mov")
    mime.startsWith("text/") -> listOf("txt", "md", "csv", "json")
    mime == "application/pdf" -> listOf("pdf")
    mime == "application/zip" || mime == "application/x-cbz" -> listOf("zip", "cbz", "rar")
    mime == "application/epub+zip" -> listOf("epub")
    else -> emptyList()
}
