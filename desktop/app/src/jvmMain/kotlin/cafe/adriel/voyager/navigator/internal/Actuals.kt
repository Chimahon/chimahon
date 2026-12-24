package cafe.adriel.voyager.navigator.internal

import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler as ActivityBackHandler

/** Voyager's own desktop version does nothing. */
@Composable
fun BackHandler(enabled: Boolean, onBack: () -> Unit) = ActivityBackHandler(enabled, onBack)
