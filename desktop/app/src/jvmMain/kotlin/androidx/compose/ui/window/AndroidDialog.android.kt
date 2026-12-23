@file:JvmName("AndroidDialog_androidKt")

package androidx.compose.ui.window

import androidx.compose.runtime.Composable

/**
 * Desktop bridge for Android-compiled Compose libraries (such as
 * `aboutlibraries-compose-m3-android`) that call `AndroidDialog_androidKt.Dialog(...)`.
 */
@Composable
@JvmName("Dialog")
fun androidDialogBridge(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
        content = content,
    )
}
