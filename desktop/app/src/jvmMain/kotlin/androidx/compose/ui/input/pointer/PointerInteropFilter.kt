package androidx.compose.ui.input.pointer

import androidx.compose.ui.Modifier
import android.view.MotionEvent

/** Desktop shim: Android interop pointer filter (no-op on desktop). */
fun Modifier.pointerInteropFilter(
    onTouchEvent: (MotionEvent) -> Boolean,
): Modifier = this
