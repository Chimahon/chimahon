package chimahon.novel.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.abs

/**
 * Between-chapters reader page: finished / next (or previous / current) cards,
 * download checkmarks, end cards, and inline loading/error status. Renders in
 * the reader's own theme layer below the HUD and sheets so tapping toggles the
 * HUD and swiping/paging continues or dismisses just like a normal page.
 */
@Composable
fun NovelChapterTransitionOverlay(
    transition: NovelChapterTransition,
    fromTitle: String?,
    toTitle: String?,
    fromDownloaded: Boolean,
    toDownloaded: Boolean,
    continuousMode: Boolean,
    verticalWriting: Boolean,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = MaterialTheme.colorScheme.onBackground,
    onTap: () -> Unit = {},
    onContinue: () -> Unit,
    onRetry: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = !transition.isInitialOpen, onBack = onDismiss)
    val density = LocalDensity.current
    val thresholdPx = with(density) { 64.dp.toPx() }
    var dragTotal by remember(transition) { mutableStateOf(Offset.Zero) }
    val tapInteraction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                enabled = true,
                indication = null,
                interactionSource = tapInteraction,
                onClick = onTap,
            )
            .pointerInput(transition, continuousMode, verticalWriting) {
                detectDragGestures(
                    onDrag = { change, drag ->
                        change.consume()
                        dragTotal += drag
                    },
                    onDragEnd = {
                        // Swiping further along the travel direction continues;
                        // swiping back returns to the current chapter.
                        val continueSwipe = if (transition.direction == NovelTurnDirection.PREV) {
                            Swipe.Back
                        } else {
                            Swipe.Forward
                        }
                        when (resolveSwipe(dragTotal, thresholdPx, continuousMode, verticalWriting)) {
                            continueSwipe -> when {
                                transition.isLoading -> Unit
                                transition.error != null -> onRetry?.invoke()
                                transition.toIndex != null -> onContinue()
                                else -> onDismiss()
                            }
                            Swipe.Forward, Swipe.Back -> if (!transition.isInitialOpen) onDismiss()
                            null -> Unit
                        }
                        dragTotal = Offset.Zero
                    },
                    onDragCancel = { dragTotal = Offset.Zero },
                )
            },
        color = backgroundColor,
        contentColor = contentColor,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                    if (transition.isInitialOpen) {
                        ChapterText(
                            header = stringResource(MR.strings.transition_current),
                            name = fromTitle,
                            downloaded = fromDownloaded,
                        )
                    } else when (transition.direction) {
                        NovelTurnDirection.PREV -> {
                            if (transition.toIndex != null) {
                                ChapterText(
                                    header = stringResource(MR.strings.transition_previous),
                                    name = toTitle,
                                    downloaded = toDownloaded,
                                )
                                Spacer(Modifier.height(24.dp))
                            } else {
                                EndCard(text = stringResource(MR.strings.transition_no_previous))
                                Spacer(Modifier.height(24.dp))
                            }
                            ChapterText(
                                header = stringResource(MR.strings.transition_current),
                                name = fromTitle,
                                downloaded = fromDownloaded,
                            )
                        }
                        NovelTurnDirection.NEXT -> {
                            ChapterText(
                                header = stringResource(MR.strings.transition_finished),
                                name = fromTitle,
                                downloaded = fromDownloaded,
                            )
                            Spacer(Modifier.height(24.dp))
                            if (transition.toIndex != null) {
                                ChapterText(
                                    header = stringResource(MR.strings.transition_next),
                                    name = toTitle,
                                    downloaded = toDownloaded,
                                )
                            } else {
                                EndCard(text = stringResource(MR.strings.transition_no_next))
                            }
                        }
                    }
                }

                if (transition.isLoading) {
                    Spacer(Modifier.height(24.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!tachiyomi.presentation.core.theme.LocalEInkMode.current) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = contentColor,
                            )
                        }
                        Text(
                            text = stringResource(MR.strings.loading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else if (transition.error != null) {
                    Spacer(Modifier.height(24.dp))
                    ErrorCard(
                        text = transition.error,
                        onRetry = onRetry,
                    )
                }
            }
        }
    }
}

private enum class Swipe { Forward, Back }

/** Same direction map as the reader's own fling handling. */
private fun resolveSwipe(
    total: Offset,
    thresholdPx: Float,
    continuousMode: Boolean,
    verticalWriting: Boolean,
): Swipe? {
    val dx = total.x
    val dy = total.y
    return if (continuousMode && !verticalWriting) {
        if (abs(dy) < thresholdPx || abs(dy) < abs(dx)) return null
        if (dy < 0f) Swipe.Forward else Swipe.Back
    } else {
        if (abs(dx) < thresholdPx || abs(dx) < abs(dy)) return null
        val forward = if (verticalWriting) dx > 0f else dx < 0f
        if (forward) Swipe.Forward else Swipe.Back
    }
}

@Composable
private fun ChapterText(
    header: String,
    name: String?,
    downloaded: Boolean,
) {
    Column {
        Text(
            text = header,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (downloaded) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = stringResource(MR.strings.label_downloaded),
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
            Text(
                text = name?.takeIf { it.isNotBlank() } ?: stringResource(KMR.strings.novel_unknown_chapter),
                fontSize = 20.sp,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

@Composable
private fun EndCard(
    text: String,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        modifier = modifier,
        colors = androidx.compose.material3.CardDefaults.outlinedCardColors(
            containerColor = Color.Transparent,
            contentColor = LocalContentColor.current,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                tint = MaterialTheme.colorScheme.primary,
                contentDescription = null,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ErrorCard(
    text: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        modifier = modifier.clickable(enabled = onRetry != null, onClick = { onRetry?.invoke() }),
        colors = androidx.compose.material3.CardDefaults.outlinedCardColors(
            containerColor = Color.Transparent,
            contentColor = LocalContentColor.current,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Warning,
                tint = MaterialTheme.colorScheme.error,
                contentDescription = null,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

enum class NovelTurnDirection { NEXT, PREV }

/**
 * Between-chapters transition state (manga ChapterTransition equivalent).
 * [toIndex] null means the novel edge (no next/previous chapter card).
 */
data class NovelChapterTransition(
    val fromIndex: Int,
    val toIndex: Int?,
    val direction: NovelTurnDirection,
    val isLoading: Boolean = false,
    val error: String? = null,
) {
    val isInitialOpen: Boolean get() = fromIndex == toIndex
}
