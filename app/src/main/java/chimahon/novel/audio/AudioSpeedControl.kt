package chimahon.novel.audio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.minusAssign
import tachiyomi.core.common.preference.plusAssign
import tachiyomi.domain.library.service.NovelLibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.roundToInt

private const val MANUAL_PRESET_LIMIT = 13

internal fun speedPresetPercents(saved: Set<String>): List<Int> = saved
    .mapNotNull { entry -> entry.toIntOrNull()?.takeIf { it.toString() == entry } }
    .filter { it in 50..300 }
    .sorted()

private fun speedLabel(percent: Int) = "${(percent / 100f).toString().removeSuffix(".0")}×"

@Composable
internal fun AudioSpeedControl(speed: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preferences = remember { Injekt.get<NovelLibraryPreferences>() }
    val presets = remember(preferences) { preferences.audioSpeedPresets() }
    val saved by presets.collectAsState()
    val choices = remember(saved) { speedPresetPercents(saved) }
    val percent = (speed * 100).roundToInt()
    var pendingRemoval by remember(percent, saved) { mutableStateOf<Int?>(null) }

    fun makeDefault() {
        if (percent !in choices) presets += percent.toString()
        preferences.audioDefaultSpeed().set(speed)
        context.toast(context.stringResource(MR.strings.listening_speed_default, speedLabel(percent)))
    }

    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(MR.strings.player_playback_speed),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            TextButton(onClick = ::makeDefault) {
                Text(stringResource(MR.strings.listening_set_default), style = MaterialTheme.typography.labelMedium)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, CircleShape),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = { onChange((percent - 5).coerceAtLeast(50) / 100f) },
                enabled = percent > 50,
            ) {
                Icon(Icons.Default.Remove, stringResource(MR.strings.listening_decrease_speed), modifier = Modifier.size(16.dp))
            }
            Text(speedLabel(percent), style = MaterialTheme.typography.labelLarge)
            IconButton(
                onClick = { onChange((percent + 5).coerceAtMost(300) / 100f) },
                enabled = percent < 300,
            ) {
                Icon(Icons.Default.Add, stringResource(MR.strings.listening_increase_speed), modifier = Modifier.size(16.dp))
            }
        }
        val canSave = percent !in choices && choices.size < MANUAL_PRESET_LIMIT
        if (choices.isNotEmpty() || canSave) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val count = choices.size + if (canSave) 1 else 0
                val gap = 6.dp
                val minWidth = with(LocalDensity.current) { 48.sp.toDp().coerceAtLeast(48.dp) }
                val width = maxOf(maxWidth, minWidth * count + gap * (count - 1))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()).width(width),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    choices.forEach { choice ->
                        key(choice) {
                            AudioSpeedChip(
                                label = speedLabel(choice),
                                active = percent == choice,
                                modifier = Modifier.weight(1f),
                                onClick = { onChange(choice / 100f) },
                                onRemove = { pendingRemoval = choice },
                            )
                        }
                    }
                    if (canSave) {
                        AudioSpeedChip(
                            label = "+ ${speedLabel(percent)}",
                            active = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                presets += percent.toString()
                                context.toast(context.stringResource(MR.strings.listening_saved_speed, speedLabel(percent)))
                            },
                        )
                    }
                }
            }
        }
    }
    pendingRemoval?.let { choice ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(MR.strings.listening_remove_speed, speedLabel(choice))) },
            confirmButton = {
                TextButton(onClick = {
                    presets -= choice.toString()
                    pendingRemoval = null
                }) { Text(stringResource(MR.strings.action_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}

@Composable
private fun AudioSpeedChip(
    label: String,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics { selected = active }
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onClickLabel = if (onRemove == null) stringResource(MR.strings.listening_save_speed) else null,
                onLongClickLabel = stringResource(MR.strings.listening_mark_removal),
                onLongClick = onRemove,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = if (active) colors.secondaryContainer else colors.surfaceContainerLow,
            contentColor = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
            border = if (active) null else BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 30.dp), contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}
