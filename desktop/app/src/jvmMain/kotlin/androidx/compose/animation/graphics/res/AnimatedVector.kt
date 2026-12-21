package androidx.compose.animation.graphics.res

import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.AndroidDrawables

/**
 * Desktop animated-vector lookup: renders the target vector's static state
 * (the animation itself is Android-specific; icon identity is preserved).
 */
@Composable
fun rememberAnimatedVectorPainter(
    image: AnimatedImageVector,
    atEnd: Boolean = false,
): Painter {
    val vector = image.staticVector
    return if (vector != null) rememberVectorPainter(vector) else remember(image) {
        androidx.compose.ui.graphics.painter.ColorPainter(androidx.compose.ui.graphics.Color.Transparent)
    }
}

/** Desktop companion extension: loads the referenced drawable's static vector. */
fun AnimatedImageVector.Companion.animatedVectorResource(id: Int): AnimatedImageVector =
    AnimatedImageVector(AndroidDrawables.imageVector(id))
