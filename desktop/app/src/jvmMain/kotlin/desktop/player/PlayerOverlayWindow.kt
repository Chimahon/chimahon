package desktop.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.window.DialogWindow
import java.awt.Dialog
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JFrame

/**
 * Hosts [content] in a transparent window that covers [owner]. The native video
 * surface hides everything the owner itself draws in the same place.
 */
@Composable
internal fun PlayerOverlayWindow(
    owner: JFrame,
    focusable: Boolean,
    content: @Composable () -> Unit,
) {
    DialogWindow(
        create = {
            ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                coverContentOf(owner)
            }
        },
        dispose = ComposeDialog::dispose,
        update = { it.focusableWindowState = focusable },
    ) {
        DisposableEffect(owner) {
            val listener = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent) = window.coverContentOf(owner)
                override fun componentResized(e: ComponentEvent) = window.coverContentOf(owner)
            }
            owner.addComponentListener(listener)
            onDispose { owner.removeComponentListener(listener) }
        }
        content()
    }
}

private fun ComposeDialog.coverContentOf(owner: JFrame) {
    val content = owner.contentPane
    if (content.isShowing) bounds = Rectangle(content.locationOnScreen, content.size)
}
