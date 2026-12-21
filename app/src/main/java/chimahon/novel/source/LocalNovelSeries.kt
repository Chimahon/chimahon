package chimahon.novel.source

import android.content.Context
import com.hippo.unifile.UniFile
import java.io.File
import java.util.UUID

internal data class LocalVolume(val id: String, val filename: String)
internal data class LocalNovelSeries(val id: String, val cover: String?, val volumes: List<LocalVolume>)

private val numbers = Regex("""\d+(?:\.\d+)?""")
private val extra = Regex("""(extra|bonus|special|番外|特典|外伝)""", RegexOption.IGNORE_CASE)

internal fun volumeOrder(name: String): String {
    val base = name.substringBeforeLast('.').lowercase()
    val key = numbers.findAll(base).joinToString("/") {
        val n = it.value
        n.substringBefore('.').padStart(18, '0') + "." + n.substringAfter('.', "").padEnd(10, '0')
    }
    val suffix = when {
        "上" in base -> 1
        "中" in base -> 2
        "下" in base -> 3
        else -> 0
    }
    return "${if (extra.containsMatchIn(base)) 1 else 0}:$key:$suffix:$base"
}

internal fun volumeKey(root: String, folder: String, file: String): String =
    "volume-" + UUID.nameUUIDFromBytes("$root\u0000$folder\u0000$file".toByteArray())

private fun Context.volumePrefs() = getSharedPreferences("local_novel_series", Context.MODE_PRIVATE)

internal fun localSeries(context: Context, folder: String): LocalNovelSeries? {
    val root = LocalNovelFiles.publicRootUni(context) ?: return null
    val directory = root.findFile(folder)?.takeIf { it.isDirectory } ?: return null
    val files = directory.listFiles()?.filter { it.isFile }.orEmpty()
    val epubs = files.filter { it.name?.endsWith(".epub", true) == true }
    if (epubs.isEmpty()) return null
    val prefs = context.volumePrefs()
    val id = volumeKey(root.uri.toString(), folder, "")
    // The old reader opened the largest file. Recover its identity from the extraction marker
    // when another volume already exists. Never silently transfer progress to a replacement.
    val previous = prefs.getString("primary:$id", null)
    val marker = File(LocalNovelFiles.extractedCacheDir(context, folder), ".staged")
    val fingerprint = if (previous == null && marker.isFile) runCatching { marker.readText() }.getOrNull() else null
    val primary = previous ?: epubs.firstOrNull { "${it.length()}:${it.lastModified()}" == fingerprint }?.name
        ?: epubs.maxByOrNull { it.length() }?.name ?: return null
    val edits = prefs.edit().putString("primary:$id", primary)
    val volumes = epubs.mapNotNull { file ->
        val name = file.name ?: return@mapNotNull null
        val key = if (name == primary) folder else volumeKey(root.uri.toString(), folder, name)
        if (key != folder) {
            edits.putString("folder:$key", folder).putString("name:$key", name)
        }
        LocalVolume(key, name)
    }.sortedBy { volumeOrder(it.filename) }
    edits.apply()
    val cover = files.firstOrNull { it.name?.lowercase() in setOf("cover.jpg", "cover.jpeg", "cover.png", "cover.webp") }
    return LocalNovelSeries(id, cover?.uri?.toString(), volumes)
}

internal fun seriesFile(context: Context, stableId: String): UniFile? {
    val root = LocalNovelFiles.publicRootUni(context) ?: return null
    val prefs = context.volumePrefs()
    val folder = prefs.getString("folder:$stableId", null) ?: stableId
    val name = if (folder == stableId) {
        prefs.getString("primary:${volumeKey(root.uri.toString(), folder, "")}", null)
            ?: localSeries(context, folder)?.volumes?.find { it.id == stableId }?.filename
    } else {
        prefs.getString("name:$stableId", null)?.takeIf { volumeKey(root.uri.toString(), folder, it) == stableId }
    } ?: return null
    return root.findFile(folder)?.findFile(name)?.takeIf { it.isFile && it.name?.endsWith(".epub", true) == true }
}
