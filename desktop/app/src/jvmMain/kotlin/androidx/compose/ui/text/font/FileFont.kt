package androidx.compose.ui.text.font

import java.io.File

/**
 * Desktop shim: Android `Font(File)` overload (fonts from disk). Desktop uses
 * the system family until a real file-font loader is wired.
 */
fun Font(
    file: File,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
): Font = Font(0, weight, style)
