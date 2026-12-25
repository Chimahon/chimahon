package chimahon.sync.drive

/**
 * Metadata returned from Google Drive `appDataFolder` listings.
 */
data class DriveFileMeta(
    val id: String,
    val name: String,
    val modifiedTime: String,
    val appProperties: Map<String, String> = emptyMap(),
)

/**
 * Decoupled transport boundary for Google Drive `appDataFolder`.
 *
 * Production uses [DriveRestClient] (direct Drive v3 REST over OkHttp HTTP/2);
 * JVM unit tests swap in an in-memory fake transport with fault injection.
 */
interface DriveTransport {
    /** Stable per-account identifier (Drive `about.user.permissionId`), or null if unavailable. */
    suspend fun getAccountId(): String? = null

    suspend fun listAppDataFiles(modifiedAfterIso: String? = null): List<DriveFileMeta>

    suspend fun uploadMultipart(
        name: String,
        content: ByteArray,
        appProperties: Map<String, String> = emptyMap(),
        mimeType: String = "application/gzip",
    ): DriveFileMeta

    suspend fun downloadMedia(fileId: String): ByteArray

    suspend fun batchDelete(fileIds: List<String>)
}

class DriveSyncAuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

class DriveSyncHttpException(
    val code: Int,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
