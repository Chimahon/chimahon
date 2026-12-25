package tachiyomi.presentation.core.components.material

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent

/** Desktop replacement for the upstream PullRefresh: also refreshes with F5 or the mouse wheel. */
@Composable
fun PullRefresh(
    refreshing: Boolean,
    enabled: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    indicatorPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    val state = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    val wheelPull = remember { WheelPull(scope) }

    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val canRefresh by rememberUpdatedState(enabled && !refreshing)
    DisposableEffect(Unit) {
        val dispatcher = KeyEventDispatcher { event ->
            val refresh = event.id == KeyEvent.KEY_PRESSED && event.keyCode == KeyEvent.VK_F5 && canRefresh
            if (refresh) currentOnRefresh()
            refresh
        }
        val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        manager.addKeyEventDispatcher(dispatcher)
        onDispose { manager.removeKeyEventDispatcher(dispatcher) }
    }

    Box(
        modifier = modifier
            .pullToRefresh(
                isRefreshing = refreshing,
                state = state,
                enabled = enabled,
                onRefresh = onRefresh,
            )
            .nestedScroll(wheelPull, wheelPull.dispatcher)
            .pointerInput(wheelPull) { with(wheelPull) { detectWheel() } },
    ) {
        content()

        PullToRefreshDefaults.Indicator(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(indicatorPadding),
            isRefreshing = refreshing,
            state = state,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Pulls with the wheel events the content leaves unused, which are those at its top. A wheel is never
 * released, which is what makes pullToRefresh refresh or hide its indicator, so a pause counts as that.
 */
private class WheelPull(private val scope: CoroutineScope) : NestedScrollConnection {
    val dispatcher = NestedScrollDispatcher()
    private var usingWheel = false
    private var release: Job? = null

    suspend fun PointerInputScope.detectWheel() = awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when (event.type) {
                PointerEventType.Press -> usingWheel = false
                PointerEventType.Scroll -> {
                    usingWheel = true
                    val change = awaitPointerEvent(PointerEventPass.Main).changes.first()
                    if (!change.isConsumed && change.scrollDelta.y < 0) {
                        pull(-change.scrollDelta.y * PULL_PER_NOTCH.toPx())
                    }
                }
            }
        }
    }

    private fun pull(distance: Float) {
        dispatcher.dispatchPostScroll(Offset.Zero, Offset(0f, distance), NestedScrollSource.UserInput)
        release?.cancel()
        release = scope.launch {
            delay(RELEASE_DELAY_MS)
            dispatcher.dispatchPreFling(Velocity.Zero)
        }
    }

    // What is left of a wheel scroll that reached the top doesn't pull.
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (usingWheel) available.copy(x = 0f) else Offset.Zero

    private companion object {
        val PULL_PER_NOTCH = 48.dp
        const val RELEASE_DELAY_MS = 300L
    }
}
