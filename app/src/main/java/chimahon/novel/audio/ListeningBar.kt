package chimahon.novel.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.isTabletUi
import tachiyomi.domain.library.service.NovelLibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun listeningBarPosition(left: Float, travel: Float): Int =
    if (travel <= 0f) 1 else (2f * left / travel).roundToInt().coerceIn(0, 2)

@Composable
internal fun ListeningBar(
    controller: AudioController,
    compact: Boolean,
    pinned: Boolean,
    onCompact: (Boolean) -> Unit,
    onPin: () -> Unit,
    onSettings: () -> Unit,
    previousChapter: (() -> Unit)?,
    nextChapter: (() -> Unit)?,
    onPlayPause: () -> Unit,
) {
    val prefs = remember { Injekt.get<NovelLibraryPreferences>() }
    var hint by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val surface = colors.surfaceColorAtElevation(3.dp)
        .copy(alpha = if (colors.background.luminance() < 0.5f) 0.9f else 0.95f)
    val padding = if (isTabletUi()) 24.dp else 8.dp
    val shrink = {
        onCompact(true)
        if (!prefs.compactListeningHintShown().get()) {
            hint = true
            prefs.compactListeningHintShown().set(true)
        }
    }

    // Playback order and physical docking positions are independent of book direction.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(horizontal = padding).padding(bottom = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val narrow = maxWidth < 336.dp
            val showChapters = !compact && maxWidth >= 432.dp
            val transport: @Composable () -> Unit = {
                TransportButtons(
                    controller, if (compact || narrow) surface else Color.Transparent,
                    previousChapter, nextChapter, showChapters, onPlayPause,
                )
            }
            if (compact) {
                CompactControls(prefs, onExpand = { onCompact(false) }, content = transport)
            } else {
                val pinLabel = if (pinned) "Unpin listening bar" else "Pin listening bar"
                val jumpLabel = "Jump to current play position"
                val buttonColors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = surface,
                    contentColor = colors.primary,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (narrow) {
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            FilledIconButton(onClick = { expanded = true }, colors = buttonColors) {
                                Icon(Icons.Filled.MoreVert, "Listening actions")
                            }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("Listening settings") },
                                    onClick = { expanded = false; onSettings() },
                                )
                                DropdownMenuItem(
                                    text = { Text(pinLabel) },
                                    onClick = { expanded = false; onPin() },
                                )
                                DropdownMenuItem(
                                    text = { Text(jumpLabel) },
                                    enabled = controller.ready,
                                    onClick = { expanded = false; controller.revealLine() },
                                )
                            }
                        }
                        transport()
                    } else {
                        FilledIconButton(onClick = onSettings, colors = buttonColors) {
                            Icon(Icons.Outlined.Tune, "Listening settings")
                        }
                        Surface(shape = CircleShape, color = surface, contentColor = colors.primary) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconToggleButton(checked = pinned, onCheckedChange = { onPin() }) {
                                    Icon(
                                        if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                        pinLabel,
                                        tint = if (pinned) colors.primary else colors.onSurfaceVariant,
                                    )
                                }
                                transport()
                                IconButton(enabled = controller.ready, onClick = controller::revealLine) {
                                    Icon(Icons.Outlined.MyLocation, jumpLabel)
                                }
                            }
                        }
                    }
                    FilledIconButton(onClick = shrink, colors = buttonColors) {
                        Icon(Icons.Outlined.CloseFullscreen, "Shrink listening bar")
                    }
                }
            }
        }
    }
    if (hint) {
        AlertDialog(
            onDismissRequest = { hint = false },
            title = { Text("Compact listening bar") },
            text = {
                Text("Hold Play to jump to the current playback position. Hold Previous or Next to change chapters. " +
                        "Drag the bar left, right or to the centre. Swipe up to expand it.")
            },
            confirmButton = { TextButton(onClick = { hint = false }) { Text("Got it") } },
        )
    }
}

@Composable
private fun CompactControls(
    prefs: NovelLibraryPreferences,
    onExpand: () -> Unit,
    content: @Composable () -> Unit,
) {
    val preference = remember(prefs) { prefs.listeningBarPosition() }
    var position by remember { mutableIntStateOf(preference.get().coerceIn(0, 2)) }
    fun dock(next: Int) {
        position = next
        preference.set(next)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val travel = (constraints.maxWidth - with(androidx.compose.ui.platform.LocalDensity.current) { 144.dp.toPx() }).coerceAtLeast(0f)
        val start = position * travel / 2f
        var drag by remember(travel) { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.offset { IntOffset((start + drag.x).coerceIn(0f, travel).roundToInt(), 0) }
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("Move left") { dock(0); true },
                        CustomAccessibilityAction("Move to centre") { dock(1); true },
                        CustomAccessibilityAction("Move right") { dock(2); true },
                        CustomAccessibilityAction("Expand listening bar") { onExpand(); true },
                    )
                }
                .pointerInput(start, travel) {
                    detectDragGestures(
                        onDragCancel = { drag = Offset.Zero },
                        onDragEnd = {
                            if (-drag.y > 24.dp.toPx() && -drag.y > abs(drag.x)) {
                                onExpand()
                            } else {
                                dock(listeningBarPosition(start + drag.x, travel))
                            }
                            drag = Offset.Zero
                        },
                    ) { change, amount ->
                        change.consume()
                        drag += amount
                    }
                },
        ) {
            content()
        }
    }
}

@Composable
private fun TransportButtons(
    controller: AudioController,
    surface: Color,
    previousChapter: (() -> Unit)?,
    nextChapter: (() -> Unit)?,
    showChapters: Boolean,
    onPlayPause: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val previousLabel = stringResource(MR.strings.action_previous_chapter)
    val nextLabel = stringResource(MR.strings.action_next_chapter)
    Surface(shape = CircleShape, color = surface, contentColor = colors.primary) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showChapters) {
                IconButton(enabled = previousChapter != null, onClick = { previousChapter?.invoke() }) {
                    Icon(Icons.Outlined.FastRewind, previousLabel)
                }
            }
            LineButton(controller, -1, previousLabel, previousChapter)
            Box(
                modifier = Modifier.size(48.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer)
                    .combinedClickable(
                        enabled = controller.ready,
                        role = Role.Button,
                        onClick = onPlayPause,
                        onLongClickLabel = "Jump to current play position",
                        onLongClick = controller::revealLine,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (controller.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (controller.isPlaying) stringResource(MR.strings.action_pause) else "Play line",
                    tint = colors.onPrimaryContainer,
                )
            }
            LineButton(controller, 1, nextLabel, nextChapter)
            if (showChapters) {
                IconButton(enabled = nextChapter != null, onClick = { nextChapter?.invoke() }) {
                    Icon(Icons.Outlined.FastForward, nextLabel)
                }
            }
        }
    }
}

@Composable
private fun LineButton(controller: AudioController, delta: Int, chapterLabel: String, onChapter: (() -> Unit)?) {
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape)
            .combinedClickable(
                enabled = controller.ready,
                role = Role.Button,
                onClick = {
                    controller.revealLine()
                    controller.step(delta)
                },
                onLongClickLabel = chapterLabel,
                // Consume holds even at a chapter boundary so they never step a line.
                onLongClick = { onChapter?.invoke() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (delta < 0) Icons.Outlined.SkipPrevious else Icons.Outlined.SkipNext,
            if (delta < 0) "Previous line" else "Next line",
            tint = if (controller.ready) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}
