package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.sync.SyncNotifier
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.PUT
import eu.kanade.tachiyomi.network.await
import exh.log.xLogE
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.apache.http.HttpStatus
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit

class WebDavSyncService(
    context: Context,
    json: Json,
    syncPreferences: SyncPreferences,
    private val notifier: SyncNotifier,
    private val protoBuf: ProtoBuf = Injekt.get(),
) : SyncService(context, json, syncPreferences) {

    private class WebDavException(message: String?) : Exception(message)

    private val url: String = syncPreferences.webDavUrl().get().trim()
    private val folder: String = syncPreferences.webDavFolder().get().trim('/')
    private val username: String = syncPreferences.webDavUsername().get().trim()
    private val password: String = syncPreferences.webDavPassword().get()
    private val credentials: String = Credentials.basic(username, password)

    private fun buildWebDavFileUrl(fileName: String = "backup.proto"): String {
        val cleanBase = url.trimEnd('/')
        return if (folder.isNotEmpty()) "$cleanBase/$folder/$fileName" else "$cleanBase/$fileName"
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .build()
    }

    private fun validateSettings(): Boolean {
        if (url.isEmpty() || !url.startsWith("http")) {
            notifier.showSyncError("Invalid WebDAV URL. Please check your settings.")
            return false
        }
        if (username.isBlank() || password.isBlank()) {
            notifier.showSyncError("Username or password cannot be empty.")
            return false
        }
        return true
    }

    private suspend fun ensureFolderExists() {
        if (folder.isEmpty()) return
        if (!validateSettings()) return
        val baseUrl = url.trimEnd('/')
        val folderParts = folder.split('/').filter { it.isNotEmpty() }
        if (folderParts.isEmpty()) return

        var currentPath = baseUrl
        for (part in folderParts) {
            currentPath = "$currentPath/$part"
            if (!createSingleFolder(currentPath)) {
                throw WebDavException("Failed to create folder: $currentPath")
            }
        }
    }

    private suspend fun createSingleFolder(folderUrl: String): Boolean {
        val request = Request.Builder()
            .url(folderUrl)
            .method("MKCOL", null)
            .header("Authorization", credentials)
            .header("Content-Length", "0")
            .build()

        val response = client.newCall(request).await()
        val success = response.isSuccessful || response.code == 405 || response.code == 409
        response.close()
        return success
    }

    override suspend fun doSync(syncData: SyncData): Backup? {
        if (!validateSettings()) return null
        return try {
            ensureFolderExists()
            val (remote, etag) = pullSyncData()
            val merged = remote?.let { mergeSyncData(syncData, it) } ?: syncData
            val backup = checkNotNull(merged.backup)
            pushSyncData(backup, etag)
            backup
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("WebDAV sync error", e)
            notifier.showSyncError(e.message)
            null
        }
    }

    // Always read the full snapshot. A previous upload may have succeeded
    // before its local restore finished, or with a different sync scope.
    private suspend fun pullSyncData(): Pair<SyncData?, String?> {
        val headers = Headers.Builder().add("Authorization", credentials).build()
        return client.newCall(GET(buildWebDavFileUrl(), headers = headers)).await().use { response ->
            if (response.code == HttpStatus.SC_NOT_FOUND) return@use null to null
            if (response.code != 200) throw WebDavException("WebDAV download failed (HTTP ${response.code})")
            val etag = response.headers["ETag"]?.takeIf { it.isNotBlank() && !it.startsWith("W/") }
                ?: throw WebDavException("Cannot safely update a backup without a strong ETag")
            val bytes = response.body.bytes()
            check(bytes.isNotEmpty()) { "Empty WebDAV backup" }
            val backup = protoBuf.decodeFromByteArray(Backup.serializer(), bytes)
            SyncData(backup = backup) to etag
        }
    }

    private suspend fun pushSyncData(backup: Backup, etag: String?) {
        val bytes = protoBuf.encodeToByteArray(Backup.serializer(), backup)
        check(bytes.isNotEmpty()) { context.stringResource(MR.strings.empty_backup_error) }
        val headers = Headers.Builder().add("Authorization", credentials)
        if (etag == null) headers.add("If-None-Match", "*") else headers.add("If-Match", etag)
        val body = bytes.toRequestBody("application/octet-stream".toMediaType())
        val request = PUT(buildWebDavFileUrl(), headers = headers.build(), body = body)
        client.newCall(request).await().use { response ->
            if (response.code == HttpStatus.SC_PRECONDITION_FAILED) {
                throw WebDavException("Remote backup changed during sync. Retry to merge the latest changes.")
            }
            if (!response.isSuccessful) throw WebDavException("WebDAV upload failed (HTTP ${response.code})")
            syncPreferences.lastSyncEtag().set(response.headers["ETag"].orEmpty())
        }
    }
}
