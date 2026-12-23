package desktop.ui

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionsScreen
import eu.kanade.tachiyomi.ui.download.DownloadQueueScreen
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.libraryUpdateError.LibraryUpdateErrorScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import kotlinx.coroutines.delay
import tachiyomi.core.common.Constants
import java.io.File
import java.net.URI
import javax.swing.SwingUtilities

private data class DesktopNotificationItem(
    val id: Int,
    val title: String,
    val body: String,
    val contentIntent: Intent?,
    val actionLabel: String?,
    val actionIntent: Intent?,
    val timestampMs: Long = System.currentTimeMillis(),
)

private data class NotificationLogDialogState(
    val title: String,
    val content: String,
    val showExtensionsButton: Boolean,
)

/**
 * In-app desktop notification cards wired directly to [NotificationManager].
 * Surfaces non-ongoing completion and error notifications (sync summary,
 * missing extensions/sources after restore/sync, library update errors,
 * downloads) and routes clicks to the target screen or an in-app log viewer.
 */
@Composable
fun DesktopNotificationOverlay(
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val items = remember { mutableStateListOf<DesktopNotificationItem>() }
    var logDialog by remember { mutableStateOf<NotificationLogDialogState?>(null) }

    DisposableEffect(Unit) {
        val listener = object : NotificationManager.Listener {
            override fun onNotify(id: Int, notification: Notification) {
                if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
                val extras = notification.extras
                val title = extras?.getCharSequence("android.title")?.toString()?.trim().orEmpty()
                val bigText = extras?.getCharSequence("android.bigText")?.toString()?.trim().orEmpty()
                val text = bigText.ifEmpty {
                    extras?.getCharSequence("android.text")?.toString()?.trim().orEmpty()
                }
                if (title.isEmpty() && text.isEmpty()) return

                val contentIntent = notification.contentIntent?.intent
                val firstAction = notification.actions?.firstOrNull()
                val actionLabel = firstAction?.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val actionIntent = firstAction?.actionIntent?.intent

                SwingUtilities.invokeLater {
                    items.removeAll { it.id == id }
                    items.add(
                        DesktopNotificationItem(
                            id = id,
                            title = title.ifEmpty { "Chimahon" },
                            body = text,
                            contentIntent = contentIntent,
                            actionLabel = actionLabel,
                            actionIntent = actionIntent,
                        ),
                    )
                    if (items.size > 4) {
                        items.removeAt(0)
                    }
                }
            }

            override fun onCancel(id: Int) {
                SwingUtilities.invokeLater {
                    if (id < 0) items.clear() else items.removeAll { it.id == id }
                }
            }
        }
        NotificationManager.setListener(listener)
        onDispose {
            NotificationManager.setListener(null)
        }
    }

    fun handleNotificationClick(item: DesktopNotificationItem, intent: Intent?) {
        items.removeAll { it.id == item.id }
        if (intent == null) return

        // 1. Text/error log file (e.g. BackupNotifier / Sync missing sources log)
        val uriStr = intent.dataString
        if (intent.action == Intent.ACTION_VIEW && !uriStr.isNullOrBlank()) {
            val file = resolveLocalFile(uriStr)
            if (file != null && file.isFile) {
                val content = runCatching { file.readText(Charsets.UTF_8) }
                    .getOrElse { "Could not read log file: ${file.absolutePath}" }
                val mentionsMissing = content.contains("missing", ignoreCase = true) ||
                    content.contains("source", ignoreCase = true) ||
                    content.contains("extension", ignoreCase = true)
                logDialog = NotificationLogDialogState(
                    title = item.title,
                    content = content.ifBlank { item.body },
                    showExtensionsButton = mentionsMissing,
                )
                return
            }
        }

        // 2. MainActivity shortcuts -> Voyager screens
        when (intent.action) {
            Constants.SHORTCUT_EXTENSIONS -> {
                navigator.push(ExtensionsScreen())
                return
            }
            Constants.SHORTCUT_DOWNLOADS -> {
                navigator.push(DownloadQueueScreen)
                return
            }
            Constants.SHORTCUT_LIBRARY_UPDATE_ERRORS -> {
                navigator.push(LibraryUpdateErrorScreen())
                return
            }
            Constants.SHORTCUT_MANGA -> {
                val mangaId = intent.getLongExtra(Constants.MANGA_EXTRA, -1L)
                if (mangaId >= 0L) {
                    navigator.push(MangaScreen(mangaId))
                    return
                }
            }
            Constants.SHORTCUT_ANIME -> {
                val animeId = intent.getLongExtra(Constants.ANIME_EXTRA, -1L)
                if (animeId >= 0L) {
                    navigator.push(AnimeScreen(animeId))
                    return
                }
            }
        }

        // 3. Reader / Player / OAuth / generic Activity intents
        desktopand.ActivityStarter.start(intent)
    }

    Column(
        modifier = modifier.padding(16.dp).widthIn(max = 380.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End,
    ) {
        items.forEach { item ->
            LaunchedEffect(item.id, item.timestampMs) {
                delay(12_000L)
                items.removeAll { it.id == item.id && it.timestampMs == item.timestampMs }
            }
            val clickIntent = item.contentIntent ?: item.actionIntent
            AnimatedVisibility(
                visible = true,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = clickIntent != null) {
                            handleNotificationClick(item, clickIntent)
                        },
                ) {
                    Column(modifier = Modifier.padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { items.removeAll { it.id == item.id } },
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Dismiss",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (item.body.isNotEmpty()) {
                            Text(
                                text = item.body,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        if (item.actionLabel != null && item.actionIntent != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = { handleNotificationClick(item, item.actionIntent) }) {
                                    Text(item.actionLabel)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    logDialog?.let { dlg ->
        AlertDialog(
            onDismissRequest = { logDialog = null },
            title = { Text(dlg.title) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = dlg.content,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (dlg.showExtensionsButton) {
                        TextButton(
                            onClick = {
                                logDialog = null
                                navigator.push(ExtensionsScreen())
                            },
                        ) {
                            Text("Open Extensions")
                        }
                    }
                    TextButton(onClick = { logDialog = null }) {
                        Text("Close")
                    }
                }
            },
        )
    }
}

private fun resolveLocalFile(uriString: String): File? {
    runCatching {
        val u = URI(uriString)
        if (u.scheme == "file") {
            return File(u)
        }
    }
    val raw = uriString.removePrefix("file:///").removePrefix("file://")
    val direct = File(raw)
    if (direct.isFile) return direct
    return null
}
