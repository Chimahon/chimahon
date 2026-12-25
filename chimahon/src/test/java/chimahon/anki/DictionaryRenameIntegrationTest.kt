package chimahon.anki

import chimahon.GlossaryEntry
import chimahon.LookupResult
import chimahon.TermResult
import chimahon.TransformGroup
import chimahon.dictionary.DictionaryCommitter
import chimahon.dictionary.DictionaryType
import chimahon.dictionary.readDictionaryIndex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DictionaryRenameIntegrationTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `committer replaces old dated folder with new title folder atomically`() {
        val dictionariesDir = File(tempDir, "dictionaries").apply { mkdirs() }
        val oldName = "JMdict (English) [2025-12-01]"
        val newName = "JMdict (English) [2026-12-25]"

        val oldDir = File(File(dictionariesDir, DictionaryType.TERM.dirName), oldName).apply { mkdirs() }
        File(oldDir, "index.json").writeText("""{"title":"$oldName","revision":"2025-12-01"}""")
        File(oldDir, "hash.table").writeText("old-data")

        val stagedImport = File(tempDir, "import/$newName").apply { mkdirs() }
        File(stagedImport, "index.json").writeText("""{"title":"$newName","revision":"2026-12-25"}""")
        File(stagedImport, "hash.table").writeText("new-data")

        val report = DictionaryCommitter.commit(
            importedDir = stagedImport,
            dictionariesDir = dictionariesDir,
            folderName = newName,
            types = listOf(DictionaryType.TERM),
            replacesFolderName = oldName,
        )

        assertTrue(report.writtenDir.isDirectory)
        assertEquals(newName, report.folderName)
        assertEquals(newName, readDictionaryIndex(report.writtenDir)?.title)
        assertEquals("2026-12-25", readDictionaryIndex(report.writtenDir)?.revision)
        assertFalse(oldDir.exists(), "Old dated folder should be removed after replacement commits")
    }

    @Test
    fun `profile store renameDictionary migrates order, enabled, collapse modes, categories, and Anki markers`() {
        val oldName = "JMdict (English) [2025-12-01]"
        val newName = "JMdict (English) [2026-12-25]"

        val initialProfile = AnkiProfile(
            id = "p1",
            name = "JA",
            ankiFieldMap = """{"Glossary":"{single-glossary-$oldName}","Brief":"{single-glossary-$oldName-brief-no-dictionary}","Freq":"{single-frequency-$oldName}","FreqNum":"{single-frequency-number-$oldName}"}""",
            dictionaryOrder = listOf("大辞林", oldName, "明鏡"),
            enabledDictionaries = setOf("大辞林", oldName),
            dictionaryCollapseMode = AnkiProfile.DICTIONARY_COLLAPSE_CUSTOM,
            dictionaryDisplayModes = mapOf(oldName to AnkiProfile.DICTIONARY_DISPLAY_ALWAYS_COLLAPSED),
            dictionaryCategories = mapOf(oldName to DictionaryCategory.BILINGUAL.storageValue),
        )

        val migrated = initialProfile.renameDictionary(listOf(oldName), newName)
        assertEquals(listOf("大辞林", newName, "明鏡"), migrated.dictionaryOrder)
        assertEquals(setOf("大辞林", newName), migrated.enabledDictionaries)
        assertEquals(
            mapOf(newName to AnkiProfile.DICTIONARY_DISPLAY_ALWAYS_COLLAPSED),
            migrated.dictionaryDisplayModes,
        )
        assertEquals(
            mapOf(newName to DictionaryCategory.BILINGUAL.storageValue),
            migrated.dictionaryCategories,
        )
        assertTrue(migrated.ankiFieldMap.contains("{single-glossary-$newName}"))
        assertTrue(migrated.ankiFieldMap.contains("{single-glossary-$newName-brief-no-dictionary}"))
        assertTrue(migrated.ankiFieldMap.contains("{single-frequency-$newName}"))
        assertTrue(migrated.ankiFieldMap.contains("{single-frequency-number-$newName}"))
        assertFalse(migrated.ankiFieldMap.contains(oldName))
    }

    @Test
    fun `single-glossary matches updated dated dictionary name and stale backup date`() {
        val updatedName = "JMdict (English) [2026-12-25]"
        val staleBracketName = "JMdict (English) [2025-12-01]"
        val staleParenName = "JMdict (English) (2025-12-01)"

        val term = TermResult(
            expression = "食べる",
            reading = "たべる",
            rules = "",
            glossaries = arrayOf(
                GlossaryEntry(dictName = "大辞林", glossary = "口に入れて噛み飲み込む", definitionTags = "", termTags = ""),
                GlossaryEntry(dictName = updatedName, glossary = "to eat", definitionTags = "", termTags = ""),
            ),
            frequencies = emptyArray(),
            pitches = emptyArray(),
        )
        val result = LookupResult(
            matched = "食べる",
            deinflected = "食べる",
            process = emptyArray(),
            preprocessorSteps = 0,
            term = term,
        )

        val renderedUpdated = AnkiCardCreator.renderTemplateForTests(
            template = "{single-glossary-$updatedName-plain-no-dictionary}",
            result = result,
            dictionaryOrder = listOf("大辞林", updatedName),
        )
        val renderedStaleBracket = AnkiCardCreator.renderTemplateForTests(
            template = "{single-glossary-$staleBracketName-plain-no-dictionary}",
            result = result,
            dictionaryOrder = listOf("大辞林", updatedName),
        )
        val renderedStaleParen = AnkiCardCreator.renderTemplateForTests(
            template = "{single-glossary-$staleParenName-plain-no-dictionary}",
            result = result,
            dictionaryOrder = listOf("大辞林", updatedName),
        )

        assertTrue(renderedUpdated.contains("to eat"))
        assertFalse(renderedUpdated.contains("口に入れて"))
        assertTrue(renderedStaleBracket.contains("to eat"))
        assertFalse(renderedStaleBracket.contains("口に入れて"))
        assertTrue(renderedStaleParen.contains("to eat"))
        assertFalse(renderedStaleParen.contains("口に入れて"))
    }
}
