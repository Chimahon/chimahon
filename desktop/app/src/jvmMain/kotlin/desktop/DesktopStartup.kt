package desktop

import android.content.Context
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.library.NovelUpdateJob
import eu.kanade.tachiyomi.data.library.anime.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.data.sync.SyncDataJob
import eu.kanade.tachiyomi.extension.api.ExtensionApi
import tachiyomi.domain.library.service.LibraryPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * What App and MainActivity do on launch. Android keeps periodic jobs scheduled
 * on its own, here they have to be set up every time.
 */
internal suspend fun runStartupTasks(context: Context) {
    desktop.updater.DesktopHotUpdater.markCurrentHealthy()
    Injekt.get<BasePreferences>().incognitoMode().set(false)
    if (Injekt.get<LibraryPreferences>().autoClearChapterCache().get()) Injekt.get<ChapterCache>().clear()

    val syncPreferences = Injekt.get<SyncPreferences>()
    if (syncPreferences.isSyncEnabled()) {
        SyncDataJob.setupTask(context)
        // As manual, because the periodic job already takes the name of the automatic one.
        if (syncPreferences.getSyncTriggerOptions().syncOnAppStart) SyncDataJob.startNow(context, manual = true)
    }
    LibraryUpdateJob.setupTask(context)
    AnimeLibraryUpdateJob.setupTask(context)
    NovelUpdateJob.setupTask(context)
    BackupCreateJob.setupTask(context)

    try {
        ExtensionApi().checkForUpdates(context)
    } catch (e: Exception) {
        System.err.println("[desktop] extension update check failed: $e")
    }
}
