package eu.kanade.tachiyomi.ui.library.novels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chimahon.novel.data.BookMetadata
import chimahon.novel.source.LocalNovelSeries
import chimahon.novel.source.LocalVolume
import chimahon.novel.source.localSeries
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun LocalSeriesDetails(
    book: BookMetadata,
    onDismiss: () -> Unit,
    onVolume: suspend (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    val series by produceState<LocalNovelSeries?>(null, book.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { localSeries(context, book.id) }.getOrNull()
                ?: LocalNovelSeries("private:${book.id}", null, listOf(LocalVolume(book.id, book.title ?: book.id)))
        }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            val current = series
            if (current == null) {
                Column(Modifier.padding(32.dp)) { CircularProgressIndicator() }
                return@Surface
            }
            val title = if (current.volumes.size > 1) book.folder ?: book.id else book.title ?: book.id
            Column(Modifier.padding(16.dp)) {
                TextButton(onClick = onDismiss) { Text("‹  Library") }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            AsyncImage(
                                model = current.cover ?: book.cover,
                                contentDescription = null,
                                modifier = Modifier.size(100.dp, 144.dp),
                            )
                            Column {
                                Text(title, style = MaterialTheme.typography.titleLarge)
                                book.author?.let { Text(it) }
                                Text("Local novels · ${current.volumes.size} volumes")
                            }
                        }
                    }
                    item { NovelTracking(current.id, title) }
                    item { HorizontalDivider() }
                    items(current.volumes, key = { it.id }) { volume ->
                        Text(
                            volume.filename.removeSuffix(".epub"),
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !opening) {
                                scope.launch {
                                    opening = true
                                    try {
                                        onVolume(volume.id)
                                    } finally {
                                        opening = false
                                    }
                                }
                            }.padding(vertical = 14.dp),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelTracking(seriesId: String, title: String) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("novel_tracker_links", android.content.Context.MODE_PRIVATE) }
    val trackers = remember { Injekt.get<TrackerManager>() }
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Track volumes", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (name in listOf("AniList", "MyAnimeList")) {
                FilterChip(
                    selected = provider == name,
                    onClick = { provider = if (provider == name) null else name },
                    enabled = !busy,
                    label = { Text(name) },
                )
            }
        }
        val name = provider ?: return@Column
        val aniList = name == "AniList"
        val tracker = if (aniList) trackers.aniList else trackers.myAnimeList
        if (!tracker.isLoggedIn) {
            Text("Sign in to $name in Tracking settings first.")
            return@Column
        }
        val key = "$seriesId:$name:${tracker.getUsername()}"
        var linked by remember(key) { mutableStateOf(prefs.getInt(key, 0)) }
        var query by remember(key) { mutableStateOf(title) }
        var matches by remember(key) { mutableStateOf(emptyList<Pair<Int, String>>()) }
        var progress by remember(key, linked) { mutableStateOf(prefs.getString("$key:progress", "").orEmpty()) }
        var notice by remember(key) { mutableStateOf("") }
        fun request(block: suspend () -> Unit) {
            busy = true
            notice = ""
            scope.launch {
                try {
                    block()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notice = "Could not reach $name. Check your account and try again."
                } finally {
                    busy = false
                }
            }
        }
        if (linked == 0) {
            OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Series title") })
            Button(
                enabled = query.isNotBlank() && !busy,
                onClick = {
                    request {
                        matches = withContext(Dispatchers.IO) {
                            if (aniList) trackers.aniList.findNovels(query) else trackers.myAnimeList.findNovels(query)
                        }
                        if (matches.isEmpty()) notice = "No novels found."
                    }
                },
            ) { Text("Search $name") }
            for ((id, match) in matches) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        prefs.edit().putInt(key, id).putString("$key:title", match).apply()
                        linked = id
                        matches = emptyList()
                    },
                ) { Text("Link $match · #$id") }
            }
        } else {
            Text("${prefs.getString("$key:title", "")} · #$linked")
            OutlinedTextField(
                value = progress,
                onValueChange = { progress = it.filter(Char::isDigit).take(5) },
                enabled = !busy,
                label = { Text("Volumes read") },
                singleLine = true,
            )
            Button(
                enabled = !busy && progress.toIntOrNull() != null,
                onClick = {
                    val count = progress.toInt()
                    request {
                        withContext(Dispatchers.IO) {
                            if (aniList) trackers.aniList.setNovelVolumes(linked, count)
                            else trackers.myAnimeList.setNovelVolumes(linked, count)
                        }
                        prefs.edit().putString("$key:progress", count.toString()).apply()
                        notice = "Sent $count volumes to $name."
                    }
                },
            ) { Text("Send volume count to $name") }
            TextButton(
                enabled = !busy,
                onClick = {
                    prefs.edit().remove(key).remove("$key:title").remove("$key:progress").apply()
                    linked = 0
                    notice = ""
                },
            ) { Text("Unlink on this device") }
        }
        if (busy) CircularProgressIndicator()
        if (notice.isNotBlank()) Text(notice)
    }
}
