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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.player.getFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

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
    } else {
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
    var subtitle by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked = it }
    picked?.let { uri ->
        LaunchedEffect(uri) {
            val name = withContext(Dispatchers.IO) { uri.getFileName(context) ?: uri.lastPathSegment }
            controller.setFile(subtitle, uri, name)
            picked = null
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
        for (isSubtitle in listOf(false, true)) {
            val name = if (isSubtitle) files.srtName else files.audioName
            val uri = if (isSubtitle) files.srtUri else files.audioUri
            name?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        subtitle = isSubtitle
                        picker.launch(if (isSubtitle) arrayOf("*/*") else arrayOf("audio/*", "application/octet-stream"))
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (isSubtitle) MR.strings.listening_choose_srt else MR.strings.listening_choose_audio))
                }
                if (uri != null) {
                    OutlinedButton(
                        onClick = { controller.setFile(isSubtitle, null, null) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text(stringResource(if (isSubtitle) MR.strings.listening_remove_srt else MR.strings.listening_remove_audio))
                    }
                }
            }
        }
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
            val complete = files.hasFiles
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
    doubleTapToPlay: Preference<Boolean>,
    onChooseFiles: () -> Unit,
) {
    if (controller.filesAvailable) {
        Column {
            Text(
                stringResource(MR.strings.listening_playback_mode),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                PlayMode.entries.forEach { mode ->
                    SegmentedButton(
                        selected = controller.mode == mode,
                        onClick = { controller.setMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(mode.ordinal, PlayMode.entries.size),
                        icon = {},
                    ) { Text(stringResource(mode.label), style = MaterialTheme.typography.labelMedium) }
                }
            }
            Text(
                stringResource(controller.mode.description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AudioSpeedControl(controller.state.speed, controller::setSpeed)
    }
    val enabled by doubleTapToPlay.collectAsState()
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = doubleTapToPlay::set),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(MR.strings.listening_double_tap), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = enabled, onCheckedChange = null)
    }
    OutlinedButton(
        onClick = onChooseFiles,
        enabled = !controller.loading,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(Icons.Outlined.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp))
        Text(
            stringResource(if (controller.filesAvailable) MR.strings.listening_change_files else MR.strings.listening_choose_files),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.labelMedium,
        )
        if (controller.filesAvailable) {
            Text(
                stringResource(MR.strings.listening_file_pair),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ListeningHelpButton() {
    var showHelp by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { showHelp = true }) {
        Icon(Icons.AutoMirrored.Outlined.HelpOutline, stringResource(MR.strings.label_help), modifier = Modifier.size(18.dp))
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(stringResource(MR.strings.listening_gestures)) },
            text = {
                Text(stringResource(MR.strings.listening_hint), modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text(stringResource(MR.strings.action_ok)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningSettingsSheet(
    title: String,
    onDismiss: () -> Unit,
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = compact),
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 20.dp else 24.dp)
                .padding(bottom = if (compact) 16.dp else 32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 24.dp),
        ) {
            if (compact) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    ListeningHelpButton()
                }
            } else {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
            }
            content()
        }
    }
}
