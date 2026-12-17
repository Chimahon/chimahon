package androidx.compose.animation.graphics.vector

import androidx.compose.ui.graphics.vector.ImageVector

/** Desktop shim: Android-only animated vector drawables. Carries the static vector. */
class AnimatedImageVector internal constructor(
    val staticVector: ImageVector? = null,
) {
    companion object
}
