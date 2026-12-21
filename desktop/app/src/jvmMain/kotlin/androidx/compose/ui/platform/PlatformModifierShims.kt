package androidx.compose.ui.platform

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.LifecycleOwner

/** Desktop shims for Android-only Compose helpers used by shared screens. */
val LocalLifecycleOwner = compositionLocalOf<LifecycleOwner> {
    error("LocalLifecycleOwner not provided on desktop")
}

fun Modifier.systemGestureExclusion(): Modifier = this

fun Modifier.pointerInteropFilter(
    onTouchEvent: (android.view.MotionEvent) -> Boolean,
): Modifier = this
