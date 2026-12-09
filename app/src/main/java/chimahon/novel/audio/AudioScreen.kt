package chimahon.novel.audio

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import chimahon.novel.ui.reader.ReaderSettingsChoice
import chimahon.novel.ui.reader.ReaderSettingsDisclosure
import chimahon.novel.ui.reader.ReaderSettingsSheet
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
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
            title = { Text("Overwrite existing files?") },
            text = {
                Column {
                    Text("Select the files to replace. For unchecked files, different versions are kept under separate names.")
                    controller.conflicts.forEach { file ->
                        val checked = file in overwrite
                        LabeledCheckbox(
                            label = "${if (file.subtitle) "SRT" else "Audio"}: ${file.name}",
                            checked = checked,
                            onCheckedChange = { overwrite = if (it) overwrite + file else overwrite - file },
                            modifier = Modifier.semantics { toggleableState = ToggleableState(checked) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { controller.confirmOverwrite(overwrite) }) {
                    Text(if (overwrite.isEmpty()) "Keep existing files" else "Overwrite selected")
                }
            },
            dismissButton = { TextButton(onClick = controller::dismissOverwrite) { Text(stringResource(MR.strings.action_cancel)) } },
        )
    }
    if (controller.conflicts.isEmpty()) {
        ReaderSettingsSheet("Audio files", onDismiss) {
            if (controller.loading) {
                CircularProgressIndicator()
            } else {
                SetupPane(controller, onDismiss)
                TextButton(onClick = controller::useFolder) { Text("Use files in book folder") }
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
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TextPreferenceWidget(
            title = "Choose audio",
            subtitle = files.audioName,
            icon = Icons.Outlined.AudioFile,
            onLongClickLabel = "Remove audio",
            onLongClick = if (files.audioUri != null) ({ controller.removeFile(false) }) else null,
            onPreferenceClick = { audioPicker.launch(arrayOf("audio/*", "application/octet-stream")) },
        )
        TextPreferenceWidget(
            title = "Choose SRT",
            subtitle = files.srtName,
            icon = Icons.Outlined.Subtitles,
            onLongClickLabel = "Remove SRT",
            onLongClick = if (files.srtUri != null) ({ controller.removeFile(true) }) else null,
            onPreferenceClick = { srtPicker.launch(arrayOf("*/*")) },
        )
        if (files.audioUri != null || files.srtUri != null) {
            Text("Hold a selected file to remove it.", style = MaterialTheme.typography.bodySmall)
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
            Button(
                enabled = files.filesUnlinked || (files.audioUri != null && files.srtUri != null),
                onClick = controller::applyFiles,
            ) { Text(if (files.filesUnlinked && (files.audioUri == null || files.srtUri == null)) "Save" else "Open audio") }
        }
    }
}

@Composable
internal fun AudioSettings(
    controller: AudioController,
    active: Boolean,
    onChooseFiles: () -> Unit,
) {
    var expanded by remember(active) { mutableStateOf(active) }
    ReaderSettingsDisclosure(stringResource(MR.strings.pref_listening), expanded) { expanded = !expanded }
    if (!expanded) return
    if (controller.filesAvailable) {
        ReaderSettingsChoice("Playback mode", PlayMode.entries.map { it.label }, controller.mode.ordinal, controller.mode.description) {
            controller.setMode(PlayMode.entries[it])
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Playback speed", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            AudioSpeedControl(controller.state.speed, controller::setSpeed)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(MR.strings.pref_novel_audio), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        OutlinedButton(onClick = onChooseFiles, enabled = !controller.loading, modifier = Modifier.fillMaxWidth()) {
            Text(if (controller.filesAvailable) "Change audio files" else "Choose audio files")
        }
    }
}

@Composable
internal fun AudioPlaybackPill(controller: AudioController, onPlayPause: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row {
            IconButton(enabled = controller.ready, onClick = {
                controller.revealLine()
                controller.step(-1)
            }) {
                Icon(Icons.Filled.SkipPrevious, "Previous line", Modifier.size(20.dp))
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .combinedClickable(
                        enabled = controller.ready,
                        role = Role.Button,
                        onClick = onPlayPause,
                        onLongClickLabel = "Show current audio line",
                        onLongClick = controller::revealLine,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val playing = controller.isPlaying
                Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (playing) stringResource(MR.strings.action_pause) else "Play line",
                    Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            IconButton(enabled = controller.ready, onClick = {
                controller.revealLine()
                controller.step(1)
            }) {
                Icon(Icons.Filled.SkipNext, "Next line", Modifier.size(20.dp))
            }
        }
    }
}
