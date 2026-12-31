package desktop.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.window.DialogWindow
import java.awt.Color
import java.awt.Dialog
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowStateListener
import javax.swing.JFrame
import javax.swing.SwingUtilities

/**
 * Hosts [content] in an undecorated transparent owned window pinned over [owner]'s
 * content pane. Because Windows DWM composites owned top-level windows strictly
 * above heavyweight child HWNDs (`SwingPanel` + `mpv --wid`), all Compose HUDs,
 * sheets, side panels, dialogs, and lookup popups render seamlessly over full-GPU
 * video without airspace occlusion or CPU pixel-buffer copies.
 */
@OptIn(InternalComposeUiApi::class)
@Composable
internal fun PlayerOverlayWindow(
    owner: JFrame,
    focusable: Boolean = true,
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    content: @Composable () -> Unit,
) {
    // DialogWindow only uses the handler it is created with.
    val currentOnPreviewKeyEvent by rememberUpdatedState(onPreviewKeyEvent)
    // A new window starts with the system's theme instead of the app's.
    val systemTheme = LocalSystemTheme.current
    DialogWindow(
        create = {
            ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                background = Color(0, 0, 0, 0)
                focusableWindowState = focusable
                coverContentOf(owner)
            }
        },
        dispose = ComposeDialog::dispose,
        update = { dialog ->
            dialog.focusableWindowState = focusable
            dialog.coverContentOf(owner)
        },
        onPreviewKeyEvent = { currentOnPreviewKeyEvent(it) },
    ) {
        DisposableEffect(owner, window) {
            fun syncBounds() {
                SwingUtilities.invokeLater {
                    val iconified = (owner.extendedState and Frame.ICONIFIED) != 0
                    if (iconified || !owner.isVisible) {
                        if (window.isVisible) window.isVisible = false
                    } else {
                        if (!window.isVisible) window.isVisible = true
                        window.coverContentOf(owner)
                    }
                }
            }

            val compListener = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent) = syncBounds()
                override fun componentResized(e: ComponentEvent) = syncBounds()
                override fun componentShown(e: ComponentEvent) = syncBounds()
                override fun componentHidden(e: ComponentEvent) {
                    SwingUtilities.invokeLater { window.isVisible = false }
                }
            }
            val windowListener = object : WindowAdapter() {
                override fun windowIconified(e: WindowEvent) {
                    SwingUtilities.invokeLater { window.isVisible = false }
                }

                override fun windowDeiconified(e: WindowEvent) = syncBounds()
                override fun windowActivated(e: WindowEvent) = syncBounds()
            }
            val stateListener = WindowStateListener { syncBounds() }

            owner.addComponentListener(compListener)
            owner.contentPane.addComponentListener(compListener)
            owner.addWindowListener(windowListener)
            owner.addWindowStateListener(stateListener)
            syncBounds()

            onDispose {
                owner.removeComponentListener(compListener)
                owner.contentPane.removeComponentListener(compListener)
                owner.removeWindowListener(windowListener)
                owner.removeWindowStateListener(stateListener)
            }
        }
        CompositionLocalProvider(LocalSystemTheme provides systemTheme, content = content)
    }
}

private fun ComposeDialog.coverContentOf(owner: JFrame) {
    val content = owner.contentPane
    if (content.isShowing && content.width > 0 && content.height > 0) {
        val target = Rectangle(content.locationOnScreen, content.size)
        if (bounds != target) {
            bounds = target
        }
    }
}
