package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** Desktop resource lookup backed by the real Chimahon drawable files. */
@Composable
fun ImageBitmap.Companion.imageResource(id: Int): ImageBitmap =
    AndroidDrawables.imageBitmap(id) ?: ImageBitmap(1, 1)
