package eu.kanade.tachiyomi.data.download

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.lang.Hash
import java.io.IOException

// Recovery copies are never ordinary unfinished downloads that cleanup may discard.
internal fun String.isDownloadBackup() = startsWith(".previous-") && endsWith(".backup")

/** Keep the previous copy recoverable until the provider exposes the replacement by name. */
@Synchronized
internal fun UniFile.publishDownload(staged: UniFile, name: String): UniFile {
    val backupName = ".previous-${Hash.sha256(name)}.backup"
    val directory = staged.isDirectory
    val pending = findFile(backupName)
    if (pending != null && (findFile(name) != null || !pending.renameTo(name))) {
        throw IOException("Unresolved previous copy of $name at $backupName")
    }
    val previous = findFile(name)
    if (previous != null && !previous.renameTo(backupName)) {
        throw IOException("Could not move the previous download aside: $name")
    }

    val published = try {
        if (!staged.renameTo(name)) throw IOException("Could not finalize download: $name")
        findFile(name)?.takeIf { it.exists() && it.isDirectory == directory }
            ?: throw IOException("Missing finalized download: $name")
    } catch (failure: Exception) {
        if (previous != null) {
            val restored = runCatching {
                findFile(name) == null && findFile(backupName)?.renameTo(name) == true
            }.getOrDefault(false)
            if (!restored) throw IOException("Previous copy of $name retained at $backupName", failure)
        }
        throw failure
    }
    if (previous != null) findFile(backupName)?.delete()
    return published
}
