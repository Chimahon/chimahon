package chimahon.novel.audio

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.player.getFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AudioFilesSheet(controller: AudioController, onDismiss: () -> Unit) {
    if (controller.conflicts.isNotEmpty()) {
        var overwrite by remember(controller.conflicts) { mutableStateOf(emptySet<AudioConflict>()) }
        AlertDialog(
            onDismissRequest = controller::dismissOverwrite,
            title = { Text(stringResource(MR.strings.listening_overwrite)) },
            text = {
                Column {
                    Text(stringResource(MR.strings.listening_overwrite_summary))
                    controller.conflicts.forEach { file ->
                        val checked = file in overwrite
                        LabeledCheckbox(
                            label = file.name,
                            checked = checked,
                            onCheckedChange = { overwrite = if (it) overwrite + file else overwrite - file },
                            modifier = Modifier.semantics { toggleableState = ToggleableState(checked) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { controller.confirmOverwrite(overwrite) }) {
                    Text(stringResource(if (overwrite.isEmpty()) MR.strings.listening_keep else MR.strings.listening_replace))
                }
            },
            dismissButton = { TextButton(onClick = controller::dismissOverwrite) { Text(stringResource(MR.strings.action_cancel)) } },
        )
    }
    if (controller.conflicts.isEmpty()) {
        ListeningSettingsSheet(stringResource(MR.strings.listening_files), onDismiss) {
            if (controller.loading) {
                CircularProgressIndicator()
            } else {
                SetupPane(controller, onDismiss)
                if (controller.isLocalBook) {
                    OutlinedButton(onClick = controller::useFolder, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(MR.strings.listening_use_folder))
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupPane(controller: AudioController, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var pickedAudio by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pickedSrt by rememberSaveable { mutableStateOf<Uri?>(null) }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pickedAudio = uri
    }
    val srtPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pickedSrt = uri
    }

    val picked = pickedAudio ?: pickedSrt
    if (picked != null) {
        LaunchedEffect(picked) {
            val name = withContext(Dispatchers.IO) { picked.getFileName(context) ?: picked.lastPathSegment }
            if (pickedAudio != null) controller.setAudio(picked, name) else controller.setSrt(picked, name)
            pickedAudio = null
            pickedSrt = null
        }
        CircularProgressIndicator()
        return
    }

    val files = controller.draft ?: controller.state
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        files.audioName?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        ReaderFileActions(
            chooseLabel = stringResource(MR.strings.listening_choose_audio),
            onChoose = { audioPicker.launch(arrayOf("audio/*", "application/octet-stream")) },
            removeLabel = stringResource(MR.strings.listening_remove_audio),
            onRemove = if (files.audioUri != null) ({ controller.removeFile(false) }) else null,
        )
        files.srtName?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        ReaderFileActions(
            chooseLabel = stringResource(MR.strings.listening_choose_srt),
            onChoose = { srtPicker.launch(arrayOf("*/*")) },
            removeLabel = stringResource(MR.strings.listening_remove_srt),
            onRemove = if (files.srtUri != null) ({ controller.removeFile(true) }) else null,
        )
        controller.error?.let {
            Text(
                it,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (controller.ready) {
                TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
            }
            val complete = files.audioUri != null && files.srtUri != null
            Button(
                enabled = files.filesUnlinked || complete,
                onClick = controller::applyFiles,
            ) {
                Text(stringResource(if (complete) MR.strings.listening_open else MR.strings.action_save))
            }
        }
    }
}

@Composable
internal fun AudioSettings(
    controller: AudioController,
    onChooseFiles: () -> Unit,
) {
    if (controller.filesAvailable) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(MR.strings.listening_playback_mode), style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                PlayMode.entries.forEach { mode ->
                    SegmentedButton(
                        selected = controller.mode == mode,
                        onClick = { controller.setMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(mode.ordinal, PlayMode.entries.size),
                    ) { Text(stringResource(mode.label)) }
                }
            }
            Text(stringResource(controller.mode.description), style = MaterialTheme.typography.bodyMedium)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(MR.strings.player_playback_speed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            AudioSpeedControl(controller.state.speed, controller::setSpeed)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(MR.strings.pref_player_audio), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        OutlinedButton(onClick = onChooseFiles, enabled = !controller.loading, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (controller.filesAvailable) MR.strings.listening_change_files else MR.strings.listening_choose_files))
        }
    }
}

@Composable
private fun ReaderFileActions(
    chooseLabel: String,
    onChoose: () -> Unit,
    removeLabel: String,
    onRemove: (() -> Unit)?,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onChoose, modifier = Modifier.weight(1f)) {
            Text(chooseLabel)
        }
        if (onRemove != null) {
            OutlinedButton(
                onClick = onRemove,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(removeLabel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningSettingsSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            content()
        }
    }
}
