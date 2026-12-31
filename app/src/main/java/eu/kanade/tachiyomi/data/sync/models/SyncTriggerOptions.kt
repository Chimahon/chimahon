package eu.kanade.tachiyomi.data.sync.models

import dev.icerock.moko.resources.StringResource
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.sy.SYMR

data class SyncTriggerOptions(
    val syncOnChapterRead: Boolean = false,
    val syncOnChapterOpen: Boolean = false,
    val syncOnEpisodeSeen: Boolean = false,
    val syncOnAppStart: Boolean = false,
    val syncOnAppResume: Boolean = false,
    val syncOnPageChange: Boolean = false,
    val syncOnLibraryChange: Boolean = false,
    val syncOnReaderExit: Boolean = false,
) {
    fun asBooleanArray() = booleanArrayOf(
        syncOnChapterRead,
        syncOnChapterOpen,
        syncOnEpisodeSeen,
        syncOnAppStart,
        syncOnAppResume,
        syncOnPageChange,
        syncOnLibraryChange,
        syncOnReaderExit,
    )

    fun anyEnabled() = syncOnChapterRead ||
        syncOnChapterOpen ||
        syncOnEpisodeSeen ||
        syncOnAppStart ||
        syncOnAppResume ||
        syncOnPageChange ||
        syncOnLibraryChange ||
        syncOnReaderExit

    companion object {
        val mainOptions = persistentListOf(
            Entry(
                label = SYMR.strings.sync_on_chapter_read,
                getter = SyncTriggerOptions::syncOnChapterRead,
                setter = { options, enabled -> options.copy(syncOnChapterRead = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_chapter_open,
                getter = SyncTriggerOptions::syncOnChapterOpen,
                setter = { options, enabled -> options.copy(syncOnChapterOpen = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_episode_seen,
                getter = SyncTriggerOptions::syncOnEpisodeSeen,
                setter = { options, enabled -> options.copy(syncOnEpisodeSeen = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_app_start,
                getter = SyncTriggerOptions::syncOnAppStart,
                setter = { options, enabled -> options.copy(syncOnAppStart = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_app_resume,
                getter = SyncTriggerOptions::syncOnAppResume,
                setter = { options, enabled -> options.copy(syncOnAppResume = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_page_change,
                getter = SyncTriggerOptions::syncOnPageChange,
                setter = { options, enabled -> options.copy(syncOnPageChange = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_library_change,
                getter = SyncTriggerOptions::syncOnLibraryChange,
                setter = { options, enabled -> options.copy(syncOnLibraryChange = enabled) },
            ),
            Entry(
                label = SYMR.strings.sync_on_reader_exit,
                getter = SyncTriggerOptions::syncOnReaderExit,
                setter = { options, enabled -> options.copy(syncOnReaderExit = enabled) },
            ),
        )

        fun fromBooleanArray(array: BooleanArray) = SyncTriggerOptions(
            syncOnChapterRead = array[0],
            syncOnChapterOpen = array[1],
            syncOnEpisodeSeen = if (array.size > 4) array[2] else false,
            syncOnAppStart = if (array.size > 4) array[3] else array.getOrElse(2) { false },
            syncOnAppResume = if (array.size > 4) array[4] else array.getOrElse(3) { false },
            syncOnPageChange = array.getOrElse(5) { false },
            syncOnLibraryChange = array.getOrElse(6) { false },
            syncOnReaderExit = array.getOrElse(7) { false },
        )
    }

    data class Entry(
        val label: StringResource,
        val getter: (SyncTriggerOptions) -> Boolean,
        val setter: (SyncTriggerOptions, Boolean) -> SyncTriggerOptions,
        val enabled: (SyncTriggerOptions) -> Boolean = { true },
    )
}
