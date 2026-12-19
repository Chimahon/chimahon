package chimahon.novel.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

@Composable
fun StatisticsSheet(
    viewModel: ReaderViewModel,
    onDismiss: () -> Unit,
) {
    val scrollState = rememberScrollState()
    val trackerState = viewModel.statisticsTracker.state
    val session = trackerState.session
    val today = trackerState.today
    val allTime = trackerState.allTime

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(MR.strings.label_stats),
                    style = MaterialTheme.typography.titleLarge,
                )
                FilledTonalIconButton(onClick = { viewModel.togglePause() }) {
                    Icon(
                        imageVector = if (!trackerState.isTracking) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = stringResource(
                            if (!trackerState.isTracking) KMR.strings.novel_stats_resume_timer else KMR.strings.novel_stats_pause_timer,
                        ),
                    )
                }
            }
            HorizontalDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                StatSection(title = stringResource(KMR.strings.novel_stats_session)) {
                    StatRow(stringResource(KMR.strings.novel_stats_chars_read), session.charactersRead.toString())
                    StatRow(stringResource(KMR.strings.novel_stats_reading_speed), "${session.lastReadingSpeed} / h")
                    StatRow(stringResource(KMR.strings.novel_stats_reading_time), formatDuration(session.readingTime.toLong()))

                    // Use frozen position for projections when tracking is paused
                    // so page flips during pause don't shift the ETA
                    val projectionChar = if (trackerState.isTracking) {
                        viewModel.currentCharacter
                    } else {
                        viewModel.statisticsTracker.frozenPosition
                    }

                    val bookTimeRemaining = secondsRemaining(
                        viewModel.totalCharacters - projectionChar,
                        session.lastReadingSpeed,
                    )
                    StatRow(stringResource(KMR.strings.novel_stats_time_book), formatDurationSeconds(bookTimeRemaining))

                    val chapterTimeRemaining = secondsRemaining(
                        viewModel.currentChapterEndCharacter - projectionChar,
                        session.lastReadingSpeed,
                    )
                    StatRow(stringResource(KMR.strings.novel_stats_time_chapter), formatDurationSeconds(chapterTimeRemaining))
                }

                StatSection(title = stringResource(KMR.strings.novel_stats_today)) {
                    StatRow(stringResource(KMR.strings.novel_stats_chars_read), today.charactersRead.toString())
                    StatRow(stringResource(KMR.strings.novel_stats_reading_speed), "${today.lastReadingSpeed} / h")
                    StatRow(stringResource(KMR.strings.novel_stats_reading_time), formatDuration(today.readingTime.toLong()))
                }

                StatSection(title = stringResource(KMR.strings.novel_stats_all_time)) {
                    StatRow(stringResource(KMR.strings.novel_stats_chars_read), allTime.charactersRead.toString())
                    StatRow(stringResource(KMR.strings.novel_stats_reading_speed), "${allTime.lastReadingSpeed} / h")
                    StatRow(stringResource(KMR.strings.novel_stats_reading_time), formatDuration(allTime.readingTime.toLong()))
                }
            }
        }
    }
}

@Composable
private fun StatSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / (60 * 60)

    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private fun formatDurationSeconds(seconds: Double): String {
    val totalSeconds = maxOf(seconds.toLong(), 0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val remainingSeconds = totalSeconds % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m ${remainingSeconds}s"
        minutes > 0 -> "${minutes}m ${remainingSeconds}s"
        else -> "${remainingSeconds}s"
    }
}

private fun secondsRemaining(remainingCharacters: Int, speed: Int): Double {
    if (speed <= 0) return 0.0
    return maxOf(remainingCharacters, 0).toDouble() / (speed.toDouble() / 3600.0)
}
