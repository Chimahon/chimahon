package desktop.ui

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Loads Chimahon's 256x256 PNG icon using pure AWT ImageIO (no Skia init order
 * dependency) and produces multi-size window/taskbar icons plus a Compose Painter.
 */
object DesktopAppIcon {
    private val baseImage: BufferedImage? by lazy { loadBaseImage() }

    private fun loadBaseImage(): BufferedImage? = runCatching {
        DesktopAppIcon::class.java.getResourceAsStream("/chimahon.png")?.use { ImageIO.read(it) }
            ?: listOfNotNull(
                System.getProperty("chimahon.installDir")?.let { File(it, "chimahon.png") },
                System.getProperty("chimahon.resDir")?.let { File(it, "chimahon.png") },
                File("desktop/native-build/launcher/chimahon.png"),
            ).firstOrNull { it.isFile }?.let { ImageIO.read(it) }
    }.getOrNull()

    fun painter(): Painter? = runCatching {
        baseImage?.let { BitmapPainter(it.toComposeImageBitmap()) }
    }.getOrNull()

    fun applyTo(window: Window) {
        val src = baseImage ?: return
        val sizes = intArrayOf(16, 24, 32, 48, 64, 128, 256)
        val icons = ArrayList<Image>(sizes.size)
        for (sz in sizes) {
            val dst = BufferedImage(sz, sz, BufferedImage.TYPE_INT_ARGB)
            val g = dst.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.drawImage(src, 0, 0, sz, sz, null)
            g.dispose()
            icons.add(dst)
        }
        window.iconImages = icons
    }
}

fun rememberDesktopAppIconPainter(): Painter? = DesktopAppIcon.painter()
