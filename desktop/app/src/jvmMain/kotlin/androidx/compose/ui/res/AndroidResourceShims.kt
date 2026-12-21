package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter

/**
 * Desktop resource lookups backed by the real Chimahon res/drawable files
 * (see AndroidDrawables). Production replaces the file lookup with generated
 * Compose resources; ids and call sites stay unchanged.
 */
@Composable
fun stringResource(id: Int, vararg formatArgs: Any): String {
    val s = try { desktopand.ResourceTable.text(id) } catch (t: Throwable) { "" }
    if (s.isEmpty() || formatArgs.isEmpty()) return s
    return runCatching { String.format(s, *formatArgs) }.getOrDefault(s)
}

@Composable
fun painterResource(id: Int): Painter {
    AndroidDrawables.imageVector(id)?.let { return rememberVectorPainter(it) }
    AndroidDrawables.imageBitmap(id)?.let { return BitmapPainter(it) }
    return ColorPainter(Color.Transparent)
}

@Composable
fun ImageVector.Companion.vectorResource(id: Int): ImageVector =
    AndroidDrawables.imageVector(id) ?: EmptyVectorFor(id)

private val emptyVectors = HashMap<Int, ImageVector>()

private fun EmptyVectorFor(id: Int): ImageVector = emptyVectors.getOrPut(id) {
    ImageVector.Builder(
        name = "empty-$id",
        defaultWidth = androidx.compose.ui.unit.Dp(24f),
        defaultHeight = androidx.compose.ui.unit.Dp(24f),
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).build()
}
