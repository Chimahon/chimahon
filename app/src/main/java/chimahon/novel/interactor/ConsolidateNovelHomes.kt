package chimahon.novel.interactor

import android.app.Application
import android.content.Context
import chimahon.novel.data.BookImporter
import chimahon.novel.data.BookStorage
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.source.NovelLocalSource
import com.hippo.unifile.UniFile
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.service.NovelLibraryPreferences
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.model.NovelChapterUpdate
import tachiyomi.domain.novel.model.NovelUpdate
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/** Promote a verified EPUB without pruning user files or losing the private original. */
class ConsolidateNovelHomes(
    private val novelRepository: NovelRepository = Injekt.get(),
    private val novelChapterRepository: NovelChapterRepository = Injekt.get(),
    private val registerLocalHome: RegisterLocalNovelHome = Injekt.get(),
    private val novelLibraryPreferences: NovelLibraryPreferences = Injekt.get(),
    private val app: Application = Injekt.get(),
) {

    suspend fun await(): Boolean {
        val prefs = app.getSharedPreferences(MIGRATION_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(MARKER_DONE, false)) return true
        // Sidecars are redundant only after the fold; never prune trees before that.
        if (!novelLibraryPreferences.sidecarsFolded().get()) return false
        val clean = runCatching { consolidate() }.getOrDefault(false)
        if (clean) prefs.edit().putBoolean(MARKER_DONE, true).apply()
        return clean
    }

    private suspend fun consolidate(): Boolean {
        val publicUni = LocalNovelFiles.publicRootUni(app) ?: return false
        var failed = false
        // Slots claimed this run: two rows sharing a sanitized title must
        // not overwrite each other's epub; the loser takes a suffix.
        val claimedSlots = mutableSetOf<String>()
        val locals = novelRepository.getNovelsBySourceId(Novel.LOCAL_SOURCE_ID)
        for (novel in locals) {
            runCatching { consolidateNovel(novel, publicUni, claimedSlots) }
                .onFailure {
                    failed = true
                    logcat(LogPriority.WARN, it) { "Novel consolidation failed for novel ${novel.id}" }
                }
        }
        return !failed
    }

    private fun claimSlot(base: String, claimed: MutableSet<String>): String {
        if (claimed.add(base)) return base
        var n = 1
        while (!claimed.add("$base ($n)")) n++
        return "$base ($n)"
    }

    private suspend fun consolidateNovel(
        novel: Novel,
        publicUni: UniFile,
        claimedSlots: MutableSet<String>,
    ) {
        val folder = novel.localFolder?.takeIf { it.isNotBlank() }
        val title = novel.title.takeIf { it.isNotBlank() } ?: folder ?: return
        val privateDir = folder?.let { File(BookStorage.getBooksDirectory(app), it) }?.takeIf { it.isDirectory }
        val bundled = privateDir?.let { dir ->
            checkNotNull(dir.listFiles()).singleOrNull { it.isFile && it.extension.equals("epub", true) }
        }
        if (bundled == null && privateDir != null && BookStorage.hasImportedBookContent(privateDir)) return

        // Keep existing folder identities when possible, including suffixes assigned on a prior run.
        val base = folder?.takeIf { it == BookStorage.sanitizeFileName(it) } ?: BookStorage.sanitizeFileName(title)
        if (base.startsWith("src_")) return
        var slot = claimSlot(base, claimedSlots)
        while (true) {
            val dir = publicUni.findFile(slot)
            if (dir == null) break
            val entries = checkNotNull(dir.listFiles())
            val epub = entries.singleOrNull { it.isFile && it.name?.endsWith(".epub", true) == true }
            if (epub != null && (bundled?.let { BookImporter.matchesEpub(it, epub) } ?: (slot == folder))) {
                check(epub.length() > 0)
                checkNotNull(LocalNovelFiles.ensureExtracted(app, slot))
                repointRow(novel, folder, slot)
                check(registerLocalHome.register(slot, addToLibrary = false) == novel.id)
                return
            }
            if (entries.isEmpty() || (slot == folder && entries.none { it.name?.endsWith(".epub", true) == true })) break
            slot = claimSlot(base, claimedSlots)
        }
        val dir = checkNotNull(publicUni.findFile(slot) ?: publicUni.createDirectory(slot))
        check(dir.isDirectory)
        if (bundled != null) {
            val name = "$slot.epub"
            val temp = ".${java.util.UUID.randomUUID()}.part"
            val staged = checkNotNull(dir.createFile(temp))
            try {
                bundled.inputStream().use { input ->
                    checkNotNull(staged.openOutputStream()).use { input.copyTo(it) }
                }
                check(BookImporter.matchesEpub(bundled, staged))
                check(dir.findFile(name) == null && staged.renameTo(name))
                check(BookImporter.matchesEpub(bundled, checkNotNull(dir.findFile(name))))
                checkNotNull(LocalNovelFiles.ensureExtracted(app, slot))
            } finally {
                dir.findFile(temp)?.delete()
            }
        }
        repointRow(novel, folder, slot)
        if (bundled != null) check(registerLocalHome.register(slot, addToLibrary = false) == novel.id)
        // Retain legacy originals. A previous version could leave unrelated files
        // or annotations here, and a provider can lose access after this pass.
    }

    private suspend fun repointRow(novel: Novel, folder: String?, slot: String) {
        val newUrl = NovelLocalSource.novelUrl(slot)
        // Chapters may carry any historical prefix (row url or an older
        // folder); normalize every non-conforming one, skip conforming.
        val newPrefix = "$newUrl/"
        val legacyPrefixes = listOfNotNull(
            "${novel.url}/".takeIf { it != newPrefix },
            folder?.let { "${NovelLocalSource.novelUrl(it)}/" }?.takeIf { it != newPrefix },
        )
        novelChapterRepository.getChaptersByNovelId(novel.id)
            .forEach { chapter ->
                if (chapter.url.startsWith(newPrefix)) return@forEach
                val legacy = legacyPrefixes.firstOrNull { chapter.url.startsWith(it) } ?: return@forEach
                check(
                    novelChapterRepository.update(
                        NovelChapterUpdate(id = chapter.id, url = newPrefix + chapter.url.removePrefix(legacy)),
                    ),
                )
            }
        // Keep the old parent prefix available if a child update needs to be retried.
        if (folder != slot || novel.url != newUrl) {
            check(novelRepository.update(
                NovelUpdate(
                    id = novel.id,
                    url = newUrl.takeIf { it != novel.url },
                    localFolder = slot.takeIf { it != folder },
                ),
            ))
        }
    }

    companion object {
        private const val MIGRATION_PREFS = "novel_sync_migration"
        private const val MARKER_DONE = "novel_migration_v7_verified_public_consolidation_done"
    }
}
