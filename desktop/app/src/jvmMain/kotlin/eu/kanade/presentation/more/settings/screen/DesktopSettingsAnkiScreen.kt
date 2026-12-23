package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import chimahon.anki.AnkiDroidBridge
import eu.kanade.presentation.more.settings.Preference
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import tachiyomi.i18n.kmk.KMR

/**
 * Desktop Anki settings screen: replaces Android's AnkiDroid/kuma3 package
 * picker with a clean AnkiConnect status & endpoint card while reusing all
 * upstream deck, note type, field mapping, duplicate, and profile preferences.
 */
object SettingsAnkiScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = KMR.strings.pref_category_anki

    @Composable
    override fun getPreferences(): List<Preference> {
        val base = SettingsDictionaryScreen.ankiPreferences()
        return base.map { pref ->
            if (pref is Preference.PreferenceGroup &&
                pref.preferenceItems.any { it.title == "Anki app" }
            ) {
                pref.copy(
                    preferenceItems = pref.preferenceItems.map { item ->
                        if (item.title == "Anki app") {
                            desktopAnkiConnectPreference()
                        } else {
                            item
                        }
                    }.toImmutableList(),
                )
            } else {
                pref
            }
        }
    }

    private fun desktopAnkiConnectPreference(): Preference.PreferenceItem.CustomPreference =
        Preference.PreferenceItem.CustomPreference(
            title = "AnkiConnect",
            content = {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val bridge = remember { AnkiDroidBridge(context) }

                var endpoint by remember { mutableStateOf(AnkiDroidBridge.getEndpointUrl(context)) }
                var connected by remember { mutableStateOf<Boolean?>(null) }
                var deckCount by remember { mutableIntStateOf(0) }
                var modelCount by remember { mutableIntStateOf(0) }
                var showUrlDialog by remember { mutableStateOf(false) }

                fun refreshStatus() {
                    scope.launch {
                        connected = null
                        val ok = bridge.isAnkiDroidInstalled()
                        connected = ok
                        if (ok) {
                            deckCount = bridge.deckNames().size
                            modelCount = bridge.modelNames().size
                        } else {
                            deckCount = 0
                            modelCount = 0
                        }
                    }
                }

                LaunchedEffect(endpoint) {
                    refreshStatus()
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val dotColor = when (connected) {
                                true -> Color(0xFF2E7D32)
                                false -> MaterialTheme.colorScheme.error
                                null -> MaterialTheme.colorScheme.outline
                            }
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when (connected) {
                                        true -> "Connected to Anki Desktop"
                                        false -> "Anki Desktop not connected"
                                        null -> "Checking AnkiConnect..."
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = when (connected) {
                                        true -> "$endpoint  •  $deckCount decks, $modelCount note types"
                                        false -> "Open Anki Desktop with AnkiConnect add-on (2055492159) at $endpoint"
                                        null -> endpoint
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { refreshStatus() }) {
                                Text("Test connection")
                            }
                            TextButton(onClick = { showUrlDialog = true }) {
                                Text("Change URL")
                            }
                        }
                    }
                }

                if (showUrlDialog) {
                    var draft by remember(endpoint) { mutableStateOf(endpoint) }
                    AlertDialog(
                        onDismissRequest = { showUrlDialog = false },
                        title = { Text("AnkiConnect URL") },
                        text = {
                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                singleLine = true,
                                label = { Text("Endpoint URL") },
                                placeholder = { Text(AnkiDroidBridge.DEFAULT_ENDPOINT) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    val target = draft.trim().ifBlank { AnkiDroidBridge.DEFAULT_ENDPOINT }
                                    AnkiDroidBridge.setEndpointUrl(context, target)
                                    endpoint = target
                                    showUrlDialog = false
                                },
                            ) {
                                Text("Save")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showUrlDialog = false }) {
                                Text("Cancel")
                            }
                        },
                    )
                }
            },
        )
}
