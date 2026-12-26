package chimahon.novel.audio

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    fun notify(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    fun makeDefault() {
        if (percent !in choices) presets += percent.toString()
        preferences.audioDefaultSpeed().set(speed)
        notify(context.stringResource(MR.strings.listening_speed_default, speedLabel(percent)))
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onChange((percent - 5).coerceAtLeast(50) / 100f) },
                enabled = percent > 50,
            ) {
                Icon(Icons.Default.Remove, contentDescription = stringResource(MR.strings.listening_decrease_speed), modifier = Modifier.size(16.dp))
            }
            Box(
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(speedLabel(percent), style = MaterialTheme.typography.labelLarge)
            }
            IconButton(
                onClick = { onChange((percent + 5).coerceAtMost(300) / 100f) },
                enabled = percent < 300,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(MR.strings.listening_increase_speed), modifier = Modifier.size(16.dp))
            }
            OutlinedButton(onClick = ::makeDefault) { Text(stringResource(MR.strings.player_sheets_speed_make_default)) }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            choices.forEach { choice ->
                key(choice) {
                    val active = percent == choice
                    val removing = pendingRemoval == choice
                    AudioSpeedChip(
                        label = if (removing) stringResource(MR.strings.listening_remove_speed, speedLabel(choice)) else speedLabel(choice),
                        active = active,
                        onClick = {
                            pendingRemoval = null
                            if (removing) presets -= choice.toString() else onChange(choice / 100f)
                        },
                        onLongClickLabel = stringResource(if (removing) MR.strings.listening_cancel_removal else MR.strings.listening_mark_removal),
                        onLongClick = { pendingRemoval = choice.takeUnless { removing } },
                    )
                }
            }
            if (percent !in choices && choices.size < MANUAL_PRESET_LIMIT) {
                val save = {
                    presets += percent.toString()
                    notify(context.stringResource(MR.strings.listening_saved_speed, speedLabel(percent)))
                }
                AudioSpeedChip(
                    label = "+ ${speedLabel(percent)}",
                    active = false,
                    onClick = save,
                    onLongClickLabel = stringResource(MR.strings.listening_save_speed),
                    onLongClick = save,
                )
            }
        }
        Text(
            if (pendingRemoval != null) stringResource(MR.strings.listening_confirm_removal)
            else stringResource(MR.strings.listening_hold_remove),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AudioSpeedChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    onLongClickLabel: String,
    onLongClick: (() -> Unit)?,
) {
    Surface(
        modifier = Modifier.minimumInteractiveComponentSize(),
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
    ) {
        Box(
            modifier = Modifier
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClickLabel = onLongClickLabel,
                    onLongClick = onLongClick,
                )
                .semantics { selected = active }
                .defaultMinSize(minWidth = 48.dp, minHeight = ButtonDefaults.MinHeight)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}
