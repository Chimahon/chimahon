package chimahon.sync.drive

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Direct Google Drive API v3 REST client over Chimahon's shared OkHttpClient (HTTP/2).
 *
 * Performance improvements over legacy `GoogleDriveSyncService`:
 * - Caches OAuth token expiry so normal syncs skip the `oauth2.googleapis.com/token` round trip.
 * - Uses single-request `uploadType=multipart` instead of 2-step resumable uploads.
 * - Uses strict `fields` + `Accept-Encoding: gzip` + `User-Agent: Chimahon (gzip)`.
 * - Uses `/batch/drive/v3` to delete up to 100 compacted delta files in 1 HTTP request.
 */
class DriveRestClient(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val syncPreferences: SyncPreferences,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val uploadBaseUrl: String = DEFAULT_UPLOAD_BASE_URL,
    private val batchBaseUrl: String = DEFAULT_BATCH_BASE_URL,
    private val tokenServerUrl: String = DEFAULT_TOKEN_SERVER_URL,
    private val fallbackTokenServerUrl: String = FALLBACK_TOKEN_SERVER_URL,
) : DriveTransport {

    private val tokenRefreshMutex = Mutex()

    override suspend fun getAccountId(): String? = withIOContext {
        val url = "$apiBaseUrl/about".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "user(permissionId)")
            .build()
        val responseBody = executeAuthorized { token ->
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
        }
        val root = json.decodeFromString(JsonObject.serializer(), responseBody.decodeToString())
        root["user"]?.jsonObject?.get("permissionId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    }

    override suspend fun listAppDataFiles(modifiedAfterIso: String?): List<DriveFileMeta> = withIOContext {
        val allFiles = mutableListOf<DriveFileMeta>()
        var pageToken: String? = null

        do {
            val urlBuilder = "$apiBaseUrl/files".toHttpUrl().newBuilder()
                .addQueryParameter("spaces", "appDataFolder")
                .addQueryParameter("orderBy", "modifiedTime")
                .addQueryParameter("pageSize", "1000")
                .addQueryParameter("fields", "nextPageToken,files(id,name,modifiedTime,appProperties)")

            if (!modifiedAfterIso.isNullOrBlank()) {
                urlBuilder.addQueryParameter("q", "modifiedTime > '$modifiedAfterIso' and trashed = false")
            } else {
                urlBuilder.addQueryParameter("q", "trashed = false")
            }
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }

            val responseBody = executeAuthorized { token ->
                Request.Builder()
                    .url(urlBuilder.build())
                    .header("Authorization", "Bearer $token")
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()
            }

            val parsed = json.decodeFromString(DriveFileListResponse.serializer(), responseBody.decodeToString())
            parsed.files.forEach { f ->
                allFiles.add(
                    DriveFileMeta(
                        id = f.id,
                        name = f.name,
                        modifiedTime = f.modifiedTime.orEmpty(),
                        appProperties = f.appProperties.orEmpty(),
                    ),
                )
            }
            pageToken = parsed.nextPageToken
        } while (!pageToken.isNullOrBlank())

        allFiles
    }

    override suspend fun uploadMultipart(
        name: String,
        content: ByteArray,
        appProperties: Map<String, String>,
        mimeType: String,
    ): DriveFileMeta = withIOContext {
        val boundary = "chimahon_${UUID.randomUUID().toString().replace("-", "")}"
        val metadataJson = buildJsonObject {
            put("name", name)
            put("parents", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("appDataFolder"))))
            if (appProperties.isNotEmpty()) {
                put(
                    "appProperties",
                    buildJsonObject {
                        appProperties.forEach { (k, v) -> put(k, v) }
                    },
                )
            }
        }.toString()

        val multipartBytes = ByteArrayOutputStream().apply {
            write("--$boundary\r\n".toByteArray())
            write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
            write(metadataJson.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray())
            write("Content-Type: $mimeType\r\n\r\n".toByteArray())
            write(content)
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()

        val url = "$uploadBaseUrl/files".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", "id,name,modifiedTime,appProperties")
            .build()

        val responseBody = executeAuthorized { token ->
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("User-Agent", USER_AGENT)
                .post(multipartBytes.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                .build()
        }

        val parsed = json.decodeFromString(DriveFileDto.serializer(), responseBody.decodeToString())
        DriveFileMeta(
            id = parsed.id,
            name = parsed.name,
            modifiedTime = parsed.modifiedTime.orEmpty(),
            appProperties = parsed.appProperties.orEmpty(),
        )
    }

    override suspend fun downloadMedia(fileId: String): ByteArray = withIOContext {
        val url = "$apiBaseUrl/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "media")
            .build()

        executeAuthorized { token ->
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
        }
    }

    override suspend fun batchDelete(fileIds: List<String>) = withIOContext {
        if (fileIds.isEmpty()) return@withIOContext

        var remaining = fileIds
        var attempt = 0
        while (remaining.isNotEmpty()) {
            val retryIds = mutableListOf<String>()
            remaining.chunked(MAX_BATCH_SIZE).forEach { chunk ->
                val boundary = "batch_${UUID.randomUUID().toString().replace("-", "")}"
                val batchPayload = buildString {
                    chunk.forEachIndexed { idx, fileId ->
                        append("--").append(boundary).append("\r\n")
                        append("Content-Type: application/http\r\n")
                        append("Content-ID: <delete-").append(idx).append(">\r\n\r\n")
                        append("DELETE /drive/v3/files/").append(fileId).append(" HTTP/1.1\r\n\r\n")
                    }
                    append("--").append(boundary).append("--\r\n")
                }.toByteArray(Charsets.UTF_8)

                val responseBody = executeAuthorized { token ->
                    Request.Builder()
                        .url(batchBaseUrl)
                        .header("Authorization", "Bearer $token")
                        .header("User-Agent", USER_AGENT)
                        .post(batchPayload.toRequestBody("multipart/mixed; boundary=$boundary".toMediaType()))
                        .build()
                }.decodeToString()

                val failedStatuses = parseBatchDeleteFailures(responseBody, chunk)
                failedStatuses.forEach { (id, code) ->
                    if (code == 429 || code in 500..599) {
                        retryIds.add(id)
                    } else if (code != 404) {
                        logcat(LogPriority.WARN) { "Drive batchDelete part failed for $id with HTTP $code" }
                    }
                }
            }
            if (retryIds.isEmpty() || attempt >= MAX_RETRIES) {
                if (retryIds.isNotEmpty()) {
                    logcat(LogPriority.WARN) { "Drive batchDelete gave up on ${retryIds.size} rate-limited/5xx files" }
                }
                break
            }
            delay(backoffMs(attempt++))
            remaining = retryIds
        }
    }

    internal fun parseBatchDeleteFailures(responseBody: String, chunk: List<String>): List<Pair<String, Int>> {
        val failures = mutableListOf<Pair<String, Int>>()
        val contentIdRegex = Regex("""Content-ID:\s*<response-delete-(\d+)>""", RegexOption.IGNORE_CASE)
        val statusRegex = Regex("""HTTP/\d(?:\.\d)?\s+(\d{3})""")
        val parts = responseBody.split(Regex("""\r?\n--"""))
        for (part in parts) {
            val idMatch = contentIdRegex.find(part) ?: continue
            val idx = idMatch.groupValues[1].toIntOrNull() ?: continue
            if (idx !in chunk.indices) continue
            val statusCode = statusRegex.find(part)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (statusCode !in 200..299) {
                failures.add(chunk[idx] to statusCode)
            }
        }
        return failures
    }

    private suspend fun executeAuthorized(buildRequest: (accessToken: String) -> Request): ByteArray {
        var token = getValidAccessToken(forceRefresh = false)
        var retriedAuth = false
        var attempt = 0

        while (true) {
            val request = buildRequest(token)
            val response = try {
                okHttpClient.newCall(request).await()
            } catch (e: IOException) {
                if (attempt < MAX_RETRIES) {
                    delay(backoffMs(attempt++))
                    continue
                }
                throw e
            }

            response.use { res ->
                when {
                    res.isSuccessful -> return res.body.bytes()
                    res.code == 401 && !retriedAuth -> {
                        retriedAuth = true
                        token = getValidAccessToken(forceRefresh = true)
                    }
                    res.code == 429 || res.code in 500..599 -> {
                        if (attempt < MAX_RETRIES) {
                            val retryAfterSec = res.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 60L)
                            val delayMs = retryAfterSec?.times(1000L) ?: backoffMs(attempt)
                            attempt++
                            delay(delayMs)
                        } else {
                            throw DriveSyncHttpException(res.code, "Drive API error ${res.code}: ${res.body.string()}")
                        }
                    }
                    else -> {
                        throw DriveSyncHttpException(res.code, "Drive API error ${res.code}: ${res.body.string()}")
                    }
                }
            }
        }
    }

    private suspend fun getValidAccessToken(forceRefresh: Boolean): String {
        val currentToken = syncPreferences.googleDriveAccessToken().get()
        val expiresAt = syncPreferences.googleDriveAccessTokenExpiresAt().get()
        val now = System.currentTimeMillis()

        if (!forceRefresh && currentToken.isNotBlank() && expiresAt > now + TOKEN_EXPIRY_BUFFER_MS) {
            return currentToken
        }

        return tokenRefreshMutex.withLock {
            val recheckedToken = syncPreferences.googleDriveAccessToken().get()
            val recheckedExpiry = syncPreferences.googleDriveAccessTokenExpiresAt().get()
            if (!forceRefresh && recheckedToken.isNotBlank() && recheckedExpiry > System.currentTimeMillis() + TOKEN_EXPIRY_BUFFER_MS) {
                return@withLock recheckedToken
            }

            val refreshToken = syncPreferences.googleDriveRefreshToken().get()
            if (refreshToken.isBlank()) {
                throw DriveSyncAuthException("Google Drive is not signed in")
            }

            val (clientId, clientSecret) = loadClientSecrets()
            val formBody = FormBody.Builder()
                .add("client_id", clientId)
                .apply { if (clientSecret.isNotBlank()) add("client_secret", clientSecret) }
                .add("refresh_token", refreshToken)
                .add("grant_type", "refresh_token")
                .build()

            val parsed = executeTokenRefreshWithFallback(formBody)
            val newExpiry = System.currentTimeMillis() + (parsed.expiresIn * 1000L)
            syncPreferences.googleDriveAccessToken().set(parsed.accessToken)
            syncPreferences.googleDriveAccessTokenExpiresAt().set(newExpiry)
            if (!parsed.refreshToken.isNullOrBlank()) {
                syncPreferences.googleDriveRefreshToken().set(parsed.refreshToken)
            }
            parsed.accessToken
        }
    }

    private suspend fun executeTokenRefreshWithFallback(formBody: FormBody): OAuthTokenResponse {
        return try {
            executeTokenRefresh(tokenServerUrl, formBody)
        } catch (primaryError: Exception) {
            if (fallbackTokenServerUrl.isBlank() || fallbackTokenServerUrl == tokenServerUrl) {
                throw primaryError
            }
            logcat(LogPriority.WARN, primaryError) {
                "Drive OAuth refresh to $tokenServerUrl failed, retrying with $fallbackTokenServerUrl"
            }
            executeTokenRefresh(fallbackTokenServerUrl, formBody)
        }
    }

    private suspend fun executeTokenRefresh(url: String, formBody: FormBody): OAuthTokenResponse {
        val request = Request.Builder()
            .url(url)
            .post(formBody)
            .build()

        return okHttpClient.newCall(request).await().use { res ->
            val bodyText = res.body.string()
            if (!res.isSuccessful) {
                logcat(LogPriority.ERROR) { "Drive OAuth refresh failed (${res.code}) at $url: $bodyText" }
                throw DriveSyncAuthException("Failed to refresh Google Drive token (${res.code})")
            }
            json.decodeFromString(OAuthTokenResponse.serializer(), bodyText)
        }
    }

    private fun loadClientSecrets(): Pair<String, String> {
        val raw = context.assets.open("client_secrets.json").bufferedReader().use { it.readText() }
        val root = json.decodeFromString(JsonObject.serializer(), raw)
        val installed = root["installed"]?.jsonObject
            ?: root["web"]?.jsonObject
            ?: throw DriveSyncAuthException("Invalid client_secrets.json")
        val clientId = installed["client_id"]?.jsonPrimitive?.content
            ?: throw DriveSyncAuthException("Missing client_id in client_secrets.json")
        val clientSecret = installed["client_secret"]?.jsonPrimitive?.content.orEmpty()
        return clientId to clientSecret
    }

    private fun backoffMs(attempt: Int): Long = (300L shl attempt).coerceAtMost(5_000L)

    @Serializable
    private data class DriveFileListResponse(
        val nextPageToken: String? = null,
        val files: List<DriveFileDto> = emptyList(),
    )

    @Serializable
    private data class DriveFileDto(
        val id: String,
        val name: String,
        val modifiedTime: String? = null,
        val appProperties: Map<String, String>? = null,
    )

    @Serializable
    private data class OAuthTokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("expires_in") val expiresIn: Long = 3600L,
        @SerialName("refresh_token") val refreshToken: String? = null,
    )

    companion object {
        const val DEFAULT_API_BASE_URL = "https://www.googleapis.com/drive/v3"
        const val DEFAULT_UPLOAD_BASE_URL = "https://www.googleapis.com/upload/drive/v3"
        const val DEFAULT_BATCH_BASE_URL = "https://www.googleapis.com/batch/drive/v3"
        const val DEFAULT_TOKEN_SERVER_URL = "https://oauth2.googleapis.com/token"
        const val FALLBACK_TOKEN_SERVER_URL = "https://www.googleapis.com/oauth2/v4/token"

        private const val USER_AGENT = "Chimahon (gzip)"
        private const val TOKEN_EXPIRY_BUFFER_MS = 60_000L
        private const val MAX_BATCH_SIZE = 100
        private const val MAX_RETRIES = 3
    }
}
