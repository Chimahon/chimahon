package desktop.util

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.FilenameFilter
import javax.swing.JFileChooser
import javax.swing.UIManager

/**
 * Native OS file & folder dialogs for Chimahon Desktop.
 *
 * - File open (single & multi-select) and save use [java.awt.FileDialog], which
 *   invokes the native Windows Explorer / macOS Cocoa dialog with full multi-file
 *   support and zero extra dependencies. Linux uses `zenity`/`kdialog` instead: Java's
 *   GTK dialog runs a second GTK main loop, which crashes WebKitGTK.
 * - Folder selection uses Windows modern Explorer (`IFileOpenDialog` with
 *   `FOS_PICKFOLDERS`), macOS `apple.awt.fileDialogForDirectories`, or
 *   `zenity`/`kdialog` on Linux, with a system-LookAndFeel fallback.
 */
object NativeFileDialogs {

    private val isWindows = System.getProperty("os.name").lowercase().contains("win")
    private val isMac = System.getProperty("os.name").lowercase().contains("mac")
    private val isLinux = !isWindows && !isMac

    init {
        System.setProperty("sun.awt.disableGtkFileDialogs", "true")
    }

    private fun ownerFrame(): Frame? =
        Frame.getFrames().firstOrNull { it.isShowing && it.isActive }
            ?: Frame.getFrames().firstOrNull { it.isShowing }

    fun pickFile(
        title: String = "Open",
        extensions: List<String> = emptyList(),
        initialDir: File? = null,
    ): File? = pickFiles(title = title, extensions = extensions, initialDir = initialDir, multiple = false).firstOrNull()

    fun pickFiles(
        title: String = "Open",
        extensions: List<String> = emptyList(),
        initialDir: File? = null,
        multiple: Boolean = true,
    ): List<File> {
        if (isLinux) {
            pickLinux(
                title = title,
                start = initialDir,
                zenity = if (multiple) listOf("--multiple", "--separator=\n") else emptyList(),
                kdialog = (if (multiple) listOf("--multiple", "--separate-output") else emptyList()) + "--getopenfilename",
                extensions = extensions,
            ).onSuccess { return it }
        }
        val dialog = FileDialog(ownerFrame(), title, FileDialog.LOAD)
        dialog.isMultipleMode = multiple
        initialDir?.takeIf { it.isDirectory }?.let { dialog.directory = it.absolutePath }
        val cleanExts = extensions.map { it.trimStart('.').lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (cleanExts.isNotEmpty()) {
            if (isWindows) {
                dialog.file = cleanExts.joinToString(";") { "*.$it" }
            }
            dialog.filenameFilter = FilenameFilter { _, name ->
                val ext = name.substringAfterLast('.', "").lowercase()
                ext in cleanExts
            }
        }
        dialog.isVisible = true
        val files = dialog.files?.toList().orEmpty()
        dialog.dispose()
        if (files.isNotEmpty()) return files
        val dir = dialog.directory ?: return emptyList()
        val file = dialog.file ?: return emptyList()
        return listOf(File(dir, file))
    }

    fun pickSaveFile(
        title: String = "Save",
        suggestedName: String? = null,
        extensions: List<String> = emptyList(),
        initialDir: File? = null,
    ): File? {
        if (isLinux) {
            pickLinux(
                title = title,
                start = File(initialDir ?: File(System.getProperty("user.home")), suggestedName.orEmpty()),
                zenity = listOf("--save", "--confirm-overwrite"),
                kdialog = listOf("--getsavefilename"),
                extensions = extensions,
            ).onSuccess { return it.firstOrNull() }
        }
        val dialog = FileDialog(ownerFrame(), title, FileDialog.SAVE)
        initialDir?.takeIf { it.isDirectory }?.let { dialog.directory = it.absolutePath }
        val cleanExts = extensions.map { it.trimStart('.').lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (!suggestedName.isNullOrBlank()) {
            dialog.file = suggestedName
        } else if (isWindows && cleanExts.isNotEmpty()) {
            dialog.file = cleanExts.joinToString(";") { "*.$it" }
        }
        if (cleanExts.isNotEmpty()) {
            dialog.filenameFilter = FilenameFilter { _, name ->
                val ext = name.substringAfterLast('.', "").lowercase()
                ext in cleanExts
            }
        }
        dialog.isVisible = true
        val dir = dialog.directory
        val file = dialog.file
        dialog.dispose()
        return if (dir != null && file != null) File(dir, file) else null
    }

    fun pickFolder(
        title: String = "Select Folder",
        initialDir: File? = null,
    ): File? {
        if (isWindows) {
            pickFolderWindows(title, initialDir).onSuccess { return it }
        } else if (isMac) {
            val prev = System.getProperty("apple.awt.fileDialogForDirectories")
            System.setProperty("apple.awt.fileDialogForDirectories", "true")
            try {
                val dialog = FileDialog(ownerFrame(), title, FileDialog.LOAD)
                initialDir?.takeIf { it.isDirectory }?.let { dialog.directory = it.absolutePath }
                dialog.isVisible = true
                val dir = dialog.directory
                val file = dialog.file
                dialog.dispose()
                if (dir != null && file != null) return File(dir, file)
                return null
            } finally {
                if (prev == null) System.clearProperty("apple.awt.fileDialogForDirectories")
                else System.setProperty("apple.awt.fileDialogForDirectories", prev)
            }
        } else {
            pickLinux(title, initialDir, zenity = listOf("--directory"), kdialog = listOf("--getexistingdirectory"))
                .onSuccess { return it.firstOrNull() }
        }
        return pickFolderSwingFallback(title, initialDir)
    }

    /** Null if cancelled, a failure if the dialog couldn't be shown. */
    private fun pickFolderWindows(title: String, initialDir: File?): Result<File?> = runCatching {
        val safeTitle = title.replace("'", "''")
        val initPath = initialDir?.takeIf { it.isDirectory }?.absolutePath?.replace("'", "''").orEmpty()
        val script = """
            Add-Type -TypeDefinition @"
            using System;
            using System.Runtime.InteropServices;
            public static class NativeFolderPicker {
                [ComImport, Guid("DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7")]
                private class FileOpenDialog {}
                [ComImport, Guid("42f85136-db7e-439c-85f1-e4075d135fc8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
                private interface IFileOpenDialog {
                    [PreserveSig] int Show(IntPtr parent);
                    void SetFileTypes();
                    void SetFileTypeIndex();
                    void GetFileTypeIndex();
                    void Advise();
                    void Unadvise();
                    void SetOptions(uint fos);
                    void GetOptions(out uint fos);
                    void SetDefaultFolder(IShellItem psi);
                    void SetFolder(IShellItem psi);
                    void GetFolder(out IShellItem ppsi);
                    void GetCurrentSelection(out IShellItem ppsi);
                    void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string pszName);
                    void GetFileName([MarshalAs(UnmanagedType.LPWStr)] out string pszName);
                    void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string pszTitle);
                    void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string pszText);
                    void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string pszLabel);
                    void GetResult(out IShellItem ppsi);
                }
                [ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
                private interface IShellItem {
                    void BindToHandler();
                    void GetParent();
                    void GetDisplayName(uint sigdnName, [MarshalAs(UnmanagedType.LPWStr)] out string ppszName);
                }
                [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
                private static extern void SHCreateItemFromParsingName(string path, IntPtr pbc, [MarshalAs(UnmanagedType.LPStruct)] Guid riid, out IShellItem ppv);
                public static string Pick(string title, string initialDir) {
                    var dlg = (IFileOpenDialog)new FileOpenDialog();
                    uint opts;
                    dlg.GetOptions(out opts);
                    dlg.SetOptions(opts | 0x20u | 0x40u);
                    if (!string.IsNullOrEmpty(title)) dlg.SetTitle(title);
                    if (!string.IsNullOrEmpty(initialDir) && System.IO.Directory.Exists(initialDir)) {
                        try {
                            IShellItem folder;
                            SHCreateItemFromParsingName(initialDir, IntPtr.Zero, typeof(IShellItem).GUID, out folder);
                            dlg.SetFolder(folder);
                        } catch {}
                    }
                    int hr = dlg.Show(IntPtr.Zero);
                    if (hr != 0) return "";
                    IShellItem item;
                    dlg.GetResult(out item);
                    string path;
                    item.GetDisplayName(0x80058000u, out path);
                    return path ?? "";
                }
            }
            "@
            [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
            [NativeFolderPicker]::Pick('$safeTitle', '$initPath')
        """.trimIndent()
        val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-STA", "-Command", script)
            .redirectErrorStream(false)
            .start()
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
        val code = proc.waitFor()
        check(code == 0) { "Folder dialog exited with $code" }
        out.ifEmpty { null }?.let(::File)
    }

    /** Empty if cancelled, a failure if neither program is installed. */
    private fun pickLinux(
        title: String,
        start: File?,
        zenity: List<String>,
        kdialog: List<String>,
        extensions: List<String> = emptyList(),
    ): Result<List<File>> {
        val path = start?.let { if (it.isDirectory) "${it.absolutePath}/" else it.absolutePath }
        // Both match the case of the name.
        val filter = extensions.map { it.trimStart('.') }.filter { it.isNotEmpty() }
            .flatMap { listOf(it.lowercase(), it.uppercase()) }.joinToString(" ") { "*.$it" }
        val candidates = listOf(
            listOf("zenity", "--file-selection", "--title=$title") + zenity +
                listOfNotNull(path?.let { "--filename=$it" }, "--file-filter=$filter".takeIf { filter.isNotEmpty() }),
            listOf("kdialog", "--title", title) + kdialog + (path ?: System.getProperty("user.home")) +
                listOfNotNull(filter.ifEmpty { null }),
        )
        return candidates.firstNotNullOfOrNull { cmd ->
            runCatching {
                val proc = ProcessBuilder(cmd).start()
                val out = proc.inputStream.bufferedReader().readLines()
                // Both exit with 1 when cancelled.
                check(proc.waitFor() <= 1) { "${cmd.first()} failed" }
                out.filter { it.isNotEmpty() }.map(::File)
            }.takeIf { it.isSuccess }
        } ?: Result.failure(IllegalStateException("No file dialog available"))
    }

    private fun pickFolderSwingFallback(title: String, initialDir: File?): File? {
        if (!isLinux) runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val chooser = JFileChooser(initialDir).apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        return if (chooser.showOpenDialog(ownerFrame()) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile
        } else {
            null
        }
    }
}
