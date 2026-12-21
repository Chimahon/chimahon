package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Desktop vector lookup backed by the real Chimahon drawable XML files
 * ([AndroidDrawables]); the transparent vector is only a last-resort
 * fallback when no resource matches the id.
 */
@Composable
fun vectorResource(id: Int): ImageVector = AndroidDrawables.imageVector(id) ?: EmptyVector

private val EmptyVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "empty",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes("M0,0 L24,0 L24,24 L0,24 Z"),
        fill = SolidColor(Color.Transparent),
    ).build()
}
