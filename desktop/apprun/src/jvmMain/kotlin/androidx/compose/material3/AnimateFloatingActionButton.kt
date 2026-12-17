package androidx.compose.material3

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** Desktop shim: experimental M3 API not in Compose Multiplatform material3 1.9. */
@Composable
fun Modifier.animateFloatingActionButton(
    visible: Boolean,
    alignment: Alignment,
): Modifier = this
