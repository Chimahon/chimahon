@file:JvmName("AndroidPaint_androidKt")

package androidx.compose.ui.graphics

/**
 * Desktop bridge for Android-compiled Compose libraries (such as
 * `colorpicker-compose`) that invoke `AndroidPaint_androidKt.Paint()`.
 */
@JvmName("Paint")
fun androidPaintFactory(): Paint = Paint()
