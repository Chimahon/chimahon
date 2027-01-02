package chimahon.novel.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chimahon.novel.data.NovelProgressFormat
import eu.kanade.presentation.reader.ReaderPageIndicator
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

private const val ContinuousStatsRefreshMillis = 60_000L

@Composable
fun NovelReaderFooter(
    visible: Boolean,
    continuousMode: Boolean,
    chapterIndex: Int,
    format: NovelProgressFormat,
    showPercentage: Boolean,
    showReadingSpeed: Boolean,
    showTimeLeft: Boolean,
    pageIndex: Int,
    pageCount: Int,
    currentCharacter: Int,
    totalCharacters: Int,
    currentProgress: Double,
    readingSpeed: Int,
    bookTimeRemainingSeconds: Double,
    modifier: Modifier = Modifier,
) {
    val eInkMode = tachiyomi.presentation.core.theme.LocalEInkMode.current
    val contentColor = if (eInkMode) {
        MaterialTheme.colorScheme.onBackground
    } else {
        MaterialTheme.colorScheme.onBackground.copy(alpha = 0.58f)
    }
    val labelStyle = MaterialTheme.typography.bodySmall.copy(
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.4.sp,
    )

    // Snapshot speed and ETA instead of redrawing every second:
    // refresh on page turn in paginated mode, and once a minute in continuous mode.
    val latestSpeed by rememberUpdatedState(readingSpeed)
    val latestEta by rememberUpdatedState(bookTimeRemainingSeconds)
    val hasSpeed = readingSpeed > 0
    var displayedSpeed by remember(chapterIndex) { mutableIntStateOf(readingSpeed) }
    var displayedEta by remember(chapterIndex) { mutableDoubleStateOf(bookTimeRemainingSeconds) }

    LaunchedEffect(continuousMode, chapterIndex, pageIndex, visible, showReadingSpeed, showTimeLeft, hasSpeed) {
        if (!continuousMode) {
            displayedSpeed = latestSpeed
            displayedEta = latestEta
        }
    }

    LaunchedEffect(continuousMode, chapterIndex, visible, showReadingSpeed, showTimeLeft, hasSpeed) {
        if (continuousMode && visible && (showReadingSpeed || showTimeLeft)) {
            displayedSpeed = latestSpeed
            displayedEta = latestEta
            while (true) {
                delay(ContinuousStatsRefreshMillis)
                displayedSpeed = latestSpeed
                displayedEta = latestEta
            }
        }
    }

    val usePages = format == NovelProgressFormat.PAGES && pageCount > 0
    val progressText = when {
        usePages -> "${pageIndex + 1} / $pageCount"
        totalCharacters > 0 -> "${formatCount(currentCharacter)} / ${formatCount(totalCharacters)}"
        else -> ""
    }

    val percentText = if (showPercentage) {
        val fraction = if (totalCharacters > 0) {
            currentCharacter.toDouble() / totalCharacters.toDouble()
        } else {
            currentProgress
        }
        String.format(Locale.US, "%.1f%%", (fraction * 100.0).coerceIn(0.0, 100.0))
    } else {
        null
    }

    val speedText = if (showReadingSpeed && displayedSpeed > 0) {
        "${formatCount(displayedSpeed)} / h"
    } else {
        null
    }

    val timeLeftText = if (showTimeLeft && displayedSpeed > 0) {
        formatCompactDuration(displayedEta)
    } else {
        null
    }

    val rightStats = listOfNotNull(speedText, timeLeftText)
    val onlyProgress = percentText == null && rightStats.isEmpty()

    AnimatedVisibility(
        visible = visible && progressText.isNotEmpty(),
        enter = if (eInkMode) EnterTransition.None else fadeIn(tween(150)),
        exit = if (eInkMode) ExitTransition.None else fadeOut(tween(150)),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            if (onlyProgress) {
                if (usePages) {
                    ReaderPageIndicator(
                        currentPage = (pageIndex + 1).toString(),
                        totalPages = pageCount,
                        color = contentColor,
                        showStroke = false,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                } else {
                    Text(
                        text = progressText,
                        style = labelStyle,
                        color = contentColor,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = progressText,
                            style = labelStyle,
                            color = contentColor,
                        )
                        if (percentText != null && rightStats.isNotEmpty()) {
                            Text(
                                text = percentText,
                                style = labelStyle,
                                color = contentColor,
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        when {
                            rightStats.isEmpty() && percentText != null -> {
                                Text(
                                    text = percentText,
                                    style = labelStyle,
                                    color = contentColor,
                                )
                            }
                            rightStats.size == 1 -> {
                                Text(
                                    text = rightStats.first(),
                                    style = labelStyle,
                                    color = contentColor,
                                )
                            }
                            else -> {
                                rightStats.forEach { line ->
                                    Text(
                                        text = line,
                                        style = labelStyle,
                                        color = contentColor,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatCount(value: Int): String =
    NumberFormat.getIntegerInstance(Locale.getDefault()).format(value.coerceAtLeast(0))

private fun formatCompactDuration(seconds: Double): String {
    val totalMinutes = (seconds.coerceAtLeast(0.0) / 60.0).toLong()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        minutes > 0 -> "${minutes}m"
        else -> "<1m"
    }
}
