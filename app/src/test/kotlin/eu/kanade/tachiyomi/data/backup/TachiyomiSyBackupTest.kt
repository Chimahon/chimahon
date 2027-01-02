package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupFlatMetadata
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchTag
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchTitle
import eu.kanade.tachiyomi.data.backup.models.referencesForRestore
import exh.source.MERGED_SOURCE_ID
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TachiyomiSyBackupTest {
    @Test
    fun restoresMergedSourcesWithSeparateSettings() {
        val source = SyManga(
            source = MERGED_SOURCE_ID,
            url = "/merged",
            entries = listOf(SyEntry("/child", 3), SyEntry("/child")),
            settings = SySettings(2, "/child", 3),
        )
        val bytes = ProtoBuf.encodeToByteArray(SyManga.serializer(), source)
        val manga = ProtoBuf.decodeFromByteArray(BackupManga.serializer(), bytes)
        val references = manga.referencesForRestore()

        assertEquals(3, references.size)
        assertTrue(references.all { it.mergeUrl == "/merged" })
        assertTrue(references.single { it.mangaSourceId == 3L }.isInfoManga)
        assertFalse(references.single { it.mangaSourceId == 0L }.isInfoManga)
        val parent = references.single { it.mangaSourceId == MERGED_SOURCE_ID }
        assertEquals(2, parent.chapterSortMode)
        assertEquals("/merged", parent.mangaUrl)
    }

    @Test
    fun preservesLegacyMergeReferencesWithoutDuplicatingParent() {
        val manga = BackupManga(source = MERGED_SOURCE_ID, url = "/merged")
        manga.mergedMangaReferences = listOf(
            BackupMergedMangaReference(true, true, 0, 1, false, "/merged", "/child", 2),
            BackupMergedMangaReference(false, false, 3, -1, false, "/merged", "/merged", MERGED_SOURCE_ID),
        )
        val bytes = ProtoBuf.encodeToByteArray(BackupManga.serializer(), manga)
        assertEquals(manga.mergedMangaReferences, ProtoBuf.decodeFromByteArray(BackupManga.serializer(), bytes).referencesForRestore())
    }

    @Test
    fun acceptsOmittedDefaultSearchFields() {
        // Only a one-character tag name or title, with no type field.
        val tag = ProtoBuf.decodeFromByteArray(BackupSearchTag.serializer(), byteArrayOf(18, 1, 97))
        val title = ProtoBuf.decodeFromByteArray(BackupSearchTitle.serializer(), byteArrayOf(10, 1, 98))
        assertEquals("a", tag.name)
        assertEquals(0, tag.type)
        assertEquals("b", title.title)
        assertEquals(0, title.type)
        assertEquals("", ProtoBuf.decodeFromByteArray(BackupSavedSearch.serializer(), byteArrayOf()).name)
        assertEquals(0, ProtoBuf.decodeFromByteArray(BackupFlatMetadata.serializer(), byteArrayOf()).searchMetadata.extraVersion)
    }

    @Test
    fun reexportKeepsFieldsRequiredByOlderChimahonVersions() {
        val tag = ProtoBuf.decodeFromByteArray(BackupSearchTag.serializer(), byteArrayOf(18, 1, 97))
        val bytes = ProtoBuf.encodeToByteArray(BackupSearchTag.serializer(), tag)
        val legacy = ProtoBuf.decodeFromByteArray(LegacyTag.serializer(), bytes)
        assertEquals("a", legacy.name)
        assertEquals(0, legacy.type)
    }

    @Serializable
    private class LegacyTag(
        @ProtoNumber(2) val name: String,
        @ProtoNumber(3) val type: Int,
    )

    @Test
    fun stillRejectsMangaMissingItsUrl() {
        assertThrows(SerializationException::class.java) {
            ProtoBuf.decodeFromByteArray(BackupManga.serializer(), byteArrayOf(8, 1))
        }
    }

    // Model the SY wire format independently of Chimahon's serializer.
    @Serializable
    private class SyManga(
        @ProtoNumber(1) val source: Long,
        @ProtoNumber(2) val url: String,
        @ProtoNumber(600) val entries: List<SyEntry>,
        @ProtoNumber(604) val settings: SySettings,
    )

    @Serializable
    private class SyEntry(
        @ProtoNumber(7) val url: String,
        @ProtoNumber(8) val source: Long = 0,
    )

    @Serializable
    private class SySettings(
        @ProtoNumber(1) val sort: Int,
        @ProtoNumber(2) val infoUrl: String,
        @ProtoNumber(3) val infoSource: Long,
    )
}
