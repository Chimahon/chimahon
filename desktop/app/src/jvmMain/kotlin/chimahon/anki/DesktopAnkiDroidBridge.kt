package chimahon.anki

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64

interface AnkiCardBridge {
    fun hasPermission(): Boolean
    suspend fun ensureDefaultDeckName(): String
    suspend fun ensureLapisModelName(): String
    suspend fun getDeckId(deckName: String): Long
    suspend fun findNotes(expression: String, modelName: String? = null, deckId: Long? = null): List<Long>
    suspend fun getNoteFields(noteId: Long): Map<String, String> = emptyMap()
    suspend fun addNote(deckName: String, modelName: String, fields: Map<String, String>, tags: List<String>): Long
    suspend fun updateNoteFields(noteId: Long, fields: Map<String, String>): Any?
    suspend fun storeMedia(filename: String, data: ByteArray): String
    suspend fun storeDeduplicatedMedia(filename: String, data: ByteArray): String = storeMedia(filename, data)
    suspend fun storeMedia(source: AnkiSentenceAudioSource): String
    fun triggerSync()
}

/**
 * Desktop Anki bridge backed by AnkiConnect v6 (http://127.0.0.1:8765).
 * Drop-in replacement for upstream Android ContentProvider AnkiDroidBridge so
 * AnkiCardCreator, LapisPreset, OCR popup, Novel reader, Anime player mining,
 * and Settings -> Anki work unmodified against Anki Desktop.
 */
class AnkiDroidBridge(
    private val context: Context,
    @Suppress("UNUSED_PARAMETER")
    private val packageName: String = AnkiAppSelection.packageName,
) : AnkiCardBridge {

    companion object {
        private const val TAG = "AnkiConnectBridge"
        private const val ANKI_CONNECT_VERSION = 6
        const val DEFAULT_ENDPOINT = "http://127.0.0.1:8765"
        private const val PREF_FILE = "desktop_anki_connect"
        private const val PREF_KEY_URL = "anki_connect_url"
        private const val REACHABILITY_TTL_MS = 2_000L
        private const val SYNC_COOLDOWN_MS = 120_000L
        const val PERMISSION_REQUEST_CODE = 2001

        private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile private var lastReachableCheckMs = 0L
        @Volatile private var lastReachableResult = false
        @Volatile private var lastSyncTimeMs = 0L
        @Volatile private var savedEndpointOverride: String? = null

        fun getEndpointUrl(context: Context): String {
            savedEndpointOverride?.takeIf { it.isNotBlank() }?.let { return it }
            val pref = runCatching {
                context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                    .getString(PREF_KEY_URL, null)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (pref != null) {
                savedEndpointOverride = pref
                return pref
            }
            return endpointUrl()
        }

        fun setEndpointUrl(context: Context, url: String) {
            val normalized = url.trim().ifBlank { DEFAULT_ENDPOINT }
            savedEndpointOverride = normalized
            lastReachableCheckMs = 0L
            runCatching {
                context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                    .edit()
                    .putString(PREF_KEY_URL, normalized)
                    .apply()
            }
        }

        private fun endpointUrl(): String =
            savedEndpointOverride?.takeIf { it.isNotBlank() }
                ?: System.getProperty("chimahon.ankiConnectUrl")?.takeIf { it.isNotBlank() }
                ?: System.getenv("ANKI_CONNECT_URL")?.takeIf { it.isNotBlank() }
                ?: DEFAULT_ENDPOINT
    }

    // ==========================================================================
    // Public API (matches upstream AnkiDroidBridge surface verbatim)
    // ==========================================================================

    suspend fun isAnkiDroidInstalled(): Boolean = withContext(Dispatchers.IO) {
        checkReachable(force = true)
    }

    override fun hasPermission(): Boolean = checkReachable(force = false)

    fun requestPermission(@Suppress("UNUSED_PARAMETER") activity: android.app.Activity) {
        bgScope.launch { checkReachable(force = true) }
    }

    suspend fun deckNames(): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = invoke("deckNames") as? JSONArray ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
        }.getOrElse { e ->
            Log.w(TAG, "deckNames failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun modelNames(): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = invoke("modelNames") as? JSONArray ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
        }.getOrElse { e ->
            Log.w(TAG, "modelNames failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun modelFieldNames(modelName: String): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val params = JSONObject().put("modelName", modelName)
            val arr = invoke("modelFieldNames", params) as? JSONArray ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
        }.getOrElse { e ->
            Log.w(TAG, "modelFieldNames($modelName) failed: ${e.message}")
            emptyList()
        }
    }

    override suspend fun ensureDefaultDeckName(): String = withContext(Dispatchers.IO) {
        if (!checkReachable(force = false)) return@withContext ""
        val defaultName = LapisPreset.DEFAULT_DECK_NAME
        runCatching {
            invoke("createDeck", JSONObject().put("deck", defaultName))
            defaultName
        }.getOrElse { e ->
            Log.w(TAG, "ensureDefaultDeckName failed: ${e.message}")
            ""
        }
    }

    override suspend fun ensureLapisModelName(): String = withContext(Dispatchers.IO) {
        if (!checkReachable(force = false)) return@withContext ""
        val existing = modelNames()
        if (existing.contains(LapisPreset.MODEL_NAME)) {
            return@withContext LapisPreset.MODEL_NAME
        }
        runCatching {
            val css = readLapisAsset("styling.css")
            val front = readLapisAsset("front.html")
            val back = readLapisAsset("back.html")
            val fieldsArr = JSONArray().apply { LapisPreset.fields.forEach { put(it) } }
            val template = JSONObject()
                .put("Name", "Card 1")
                .put("Front", front)
                .put("Back", back)
            val params = JSONObject()
                .put("modelName", LapisPreset.MODEL_NAME)
                .put("inOrderFields", fieldsArr)
                .put("css", css)
                .put("isCloze", false)
                .put("cardTemplates", JSONArray().put(template))
            invoke("createModel", params)
            LapisPreset.MODEL_NAME
        }.getOrElse { e ->
            Log.e(TAG, "ensureLapisModelName failed: ${e.message}", e)
            ""
        }
    }

    override suspend fun getDeckId(deckName: String): Long = withContext(Dispatchers.IO) {
        val map = deckNamesAndIds()
        map[deckName] ?: throw Exception("Deck '$deckName' not found in Anki")
    }

    override suspend fun findNotes(expression: String, modelName: String?, deckId: Long?): List<Long> =
        withContext(Dispatchers.IO) {
            if (expression.isBlank() || !checkReachable(force = false)) return@withContext emptyList()
            runCatching {
                val deckName = if (deckId != null) {
                    deckNamesAndIds().entries.firstOrNull { it.value == deckId }?.key
                } else {
                    null
                }
                val firstField = if (!modelName.isNullOrBlank()) {
                    modelFieldNames(modelName).firstOrNull()
                } else {
                    null
                }
                val escapedExpr = escapeAnkiQuery(expression.trim())
                val parts = mutableListOf<String>()
                if (!deckName.isNullOrBlank()) {
                    parts += "deck:\"${escapeAnkiQuery(deckName)}\""
                }
                if (!modelName.isNullOrBlank()) {
                    parts += "note:\"${escapeAnkiQuery(modelName)}\""
                }
                if (!firstField.isNullOrBlank()) {
                    parts += "\"${escapeAnkiQuery(firstField)}:$escapedExpr\""
                } else {
                    parts += "\"$escapedExpr\""
                }
                val query = parts.joinToString(" ")
                val arr = invoke("findNotes", JSONObject().put("query", query)) as? JSONArray
                    ?: return@runCatching emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optLong(i).takeIf { it > 0L }
                }
            }.getOrElse { e ->
                Log.w(TAG, "findNotes failed: ${e.message}")
                emptyList()
            }
        }

    override suspend fun getNoteFields(noteId: Long): Map<String, String> = withContext(Dispatchers.IO) {
        if (!checkReachable(force = false)) return@withContext emptyMap()
        runCatching {
            val params = JSONObject().put("notes", JSONArray().put(noteId))
            val arr = invoke("notesInfo", params) as? JSONArray ?: return@runCatching emptyMap()
            if (arr.length() == 0) return@runCatching emptyMap()
            val noteObj = arr.optJSONObject(0) ?: return@runCatching emptyMap()
            val fieldsObj = noteObj.optJSONObject("fields") ?: return@runCatching emptyMap()
            val result = LinkedHashMap<String, String>()
            val keys = fieldsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = fieldsObj.optJSONObject(key)
                result[key] = entry?.optString("value") ?: ""
            }
            result
        }.getOrElse { e ->
            Log.w(TAG, "getNoteFields($noteId) failed: ${e.message}")
            emptyMap()
        }
    }

    override suspend fun addNote(
        deckName: String,
        modelName: String,
        fields: Map<String, String>,
        tags: List<String>,
    ): Long = withContext(Dispatchers.IO) {
        if (!checkReachable(force = true)) {
            throw Exception("AnkiConnect is not reachable at ${endpointUrl()}. Make sure Anki Desktop is open with AnkiConnect (2055492159) installed.")
        }
        val fieldsJson = JSONObject()
        for ((k, v) in fields) {
            fieldsJson.put(k, v)
        }
        val tagsJson = JSONArray().apply { tags.filter { it.isNotBlank() }.distinct().forEach { put(it) } }
        val optionsJson = JSONObject().put("allowDuplicate", true)
        val noteJson = JSONObject()
            .put("deckName", deckName)
            .put("modelName", modelName)
            .put("fields", fieldsJson)
            .put("options", optionsJson)
            .put("tags", tagsJson)
        val result = invoke("addNote", JSONObject().put("note", noteJson))
        when (result) {
            is Number -> result.toLong()
            is String -> result.toLongOrNull() ?: throw Exception("Invalid note ID returned by AnkiConnect: $result")
            else -> throw Exception("AnkiConnect failed to add note (returned null)")
        }
    }

    override suspend fun updateNoteFields(noteId: Long, fields: Map<String, String>) =
        withContext(Dispatchers.IO) {
            val fieldsJson = JSONObject()
            for ((k, v) in fields) {
                fieldsJson.put(k, v)
            }
            val noteJson = JSONObject()
                .put("id", noteId)
                .put("fields", fieldsJson)
            invoke("updateNoteFields", JSONObject().put("note", noteJson))
        }

    fun guiBrowse(query: String) {
        bgScope.launch {
            runCatching {
                invoke("guiBrowse", JSONObject().put("query", query))
            }.onFailure { e ->
                Log.w(TAG, "guiBrowse failed: ${e.message}")
            }
        }
    }

    fun guiEditNote(noteId: Long) {
        guiBrowse("nid:$noteId")
    }

    fun guiBrowseNotes(noteIds: List<Long>) {
        val ids = noteIds.filter { it > 0 }.distinct()
        if (ids.isNotEmpty()) guiBrowse(ids.joinToString(" or ") { "nid:$it" })
    }

    override suspend fun storeMedia(filename: String, data: ByteArray): String =
        withContext(Dispatchers.IO) {
            saveMediaBytes(filename, data)
        }

    override suspend fun storeDeduplicatedMedia(filename: String, data: ByteArray): String =
        withContext(Dispatchers.IO) {
            val prefix = filename.substringBeforeLast('.')
            if (prefix.isNotBlank() && checkReachable(force = false)) {
                runCatching {
                    val arr = invoke("getMediaFilesNames", JSONObject().put("pattern", "$prefix*")) as? JSONArray
                    if (arr != null && arr.length() > 0) {
                        val existing = arr.optString(0)
                        if (existing.isNotBlank()) return@withContext existing
                    }
                }
            }
            saveMediaBytes(filename, data)
        }

    override suspend fun storeMedia(source: AnkiSentenceAudioSource): String =
        withContext(Dispatchers.IO) {
            val baseName = sanitizePreferredBaseName(source.preferredBaseName)
            val extension = AnkiSentenceAudioSource.safeExtension(source.extension, "m4a")
            saveMediaBytes("$baseName.$extension", source.data)
        }

    suspend fun storeMediaFromBase64(filename: String, base64: String): String =
        storeMedia(filename, Base64.getDecoder().decode(base64))

    suspend fun storeMediaFromUrl(filename: String, urlString: String): String =
        withContext(Dispatchers.IO) {
            val url = URL(urlString)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 30_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    throw Exception("HTTP ${conn.responseCode}")
                }
                val buffer = ByteArrayOutputStream()
                conn.inputStream.use { input ->
                    val buf = ByteArray(8192)
                    var r: Int
                    while (true) {
                        r = input.read(buf)
                        if (r == -1) break
                        buffer.write(buf, 0, r)
                    }
                }
                saveMediaBytes(filename, buffer.toByteArray())
            } finally {
                conn.disconnect()
            }
        }

    suspend fun storeMediaFromFile(filename: String, filePath: String): String =
        withContext(Dispatchers.IO) {
            val file = File(filePath)
            if (!file.exists()) throw Exception("File not found: $filePath")
            saveMediaBytes(filename, file.readBytes())
        }

    override fun triggerSync() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSyncTimeMs < SYNC_COOLDOWN_MS) return
        lastSyncTimeMs = now
        bgScope.launch {
            runCatching { invoke("sync") }
                .onFailure { e -> Log.w(TAG, "triggerSync failed: ${e.message}") }
        }
    }

    // ==========================================================================
    // AnkiConnect HTTP JSON-RPC transport
    // ==========================================================================

    private fun checkReachable(force: Boolean): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - lastReachableCheckMs < REACHABILITY_TTL_MS) {
            return lastReachableResult
        }
        val ok = runCatching {
            val res = invoke("version", timeoutMs = 1_500)
            res is Number && res.toInt() >= ANKI_CONNECT_VERSION
        }.getOrDefault(false)
        lastReachableCheckMs = now
        lastReachableResult = ok
        return ok
    }

    private fun deckNamesAndIds(): Map<String, Long> {
        val obj = invoke("deckNamesAndIds") as? JSONObject ?: return emptyMap()
        val result = LinkedHashMap<String, Long>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val id = obj.optLong(key, -1L)
            if (id > 0L) result[key] = id
        }
        return result
    }

    private fun saveMediaBytes(filename: String, data: ByteArray): String {
        val safeName = filename.replace('\\', '_').replace('/', '_')
        val encoded = Base64.getEncoder().encodeToString(data)
        val params = JSONObject()
            .put("filename", safeName)
            .put("data", encoded)
        val stored = invoke("storeMediaFile", params) as? String
        return stored?.takeIf { it.isNotBlank() } ?: safeName
    }

    private fun invoke(
        action: String,
        params: JSONObject? = null,
        timeoutMs: Int = 10_000,
    ): Any? {
        val payload = JSONObject()
            .put("action", action)
            .put("version", ANKI_CONNECT_VERSION)
        if (params != null) payload.put("params", params)

        val conn = (URL(getEndpointUrl(context)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            val bytes = payload.toString().toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(bytes) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
                ?: throw Exception("Empty response from AnkiConnect ($action)")
            val json = JSONObject(body)
            val err = json.opt("error")
            if (err != null && err !== JSONObject.NULL) {
                throw Exception("AnkiConnect error ($action): $err")
            }
            val result = json.opt("result")
            return if (result === JSONObject.NULL) null else result
        } finally {
            conn.disconnect()
        }
    }

    private fun readLapisAsset(filename: String): String =
        context.assets.open("lapis/$filename").use { input ->
            input.bufferedReader(StandardCharsets.UTF_8).readText()
        }

    private fun sanitizePreferredBaseName(value: String): String =
        value
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .trim('_')
            .take(96)
            .ifBlank { "chimahon_media" }

    private fun escapeAnkiQuery(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}
