package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.backhandler.BackHandler as ComposeBackHandler

/**
 * Desktop leaf over Compose's back dispatcher, which Escape triggers. A handler whose
 * callback changes is registered anew and would overtake the screens above it, so the
 * callback passed on stays the same.
 */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val currentOnBack by rememberUpdatedState(onBack)
    ComposeBackHandler(enabled) { currentOnBack() }
}
