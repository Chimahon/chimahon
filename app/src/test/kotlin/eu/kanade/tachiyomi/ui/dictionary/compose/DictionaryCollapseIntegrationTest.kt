package eu.kanade.tachiyomi.ui.dictionary.compose

import chimahon.GlossaryEntry
import chimahon.anki.AnkiProfile
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DictionaryCollapseIntegrationTest {

    @Test
    fun `custom collapsible dictionaries honor always_collapsed and always_expanded after dated update`() {
        val oldFolder = "JMdict (English) [2025-12-01]"
        val newTitle = "JMdict (English) [2026-12-25]"
        val otherDict = "大辞林"

        val card = TermCard(
            expression = "食べる",
            reading = "たべる",
            matched = "食べる",
            deinflected = "食べる",
            termTags = "",
            rules = "",
            process = emptyList(),
            dictGroups = listOf(
                DictionaryGroup(
                    dictName = newTitle,
                    title = newTitle,
                    glosses = listOf(GlossaryEntry(dictName = newTitle, glossary = "to eat", definitionTags = "", termTags = "")),
                ),
                DictionaryGroup(
                    dictName = otherDict,
                    title = otherDict,
                    glosses = listOf(GlossaryEntry(dictName = otherDict, glossary = "口に入れて", definitionTags = "", termTags = "")),
                ),
            ),
            frequencies = emptyList(),
            pitches = emptyList(),
            resultIndex = 0,
        )

        // Case 1: Old dated folder key still stored, resolved via resolveTitle or date-stripping.
        val profileStaleKey = AnkiProfile(
            id = "p1",
            name = "JA",
            dictionaryCollapseMode = AnkiProfile.DICTIONARY_COLLAPSE_CUSTOM,
            dictionaryDisplayModes = mapOf(
                oldFolder to AnkiProfile.DICTIONARY_DISPLAY_ALWAYS_COLLAPSED,
                otherDict to AnkiProfile.DICTIONARY_DISPLAY_ALWAYS_EXPANDED,
            ),
        )
        customOpenDictionaryNames(card, profileStaleKey) { dir ->
            if (dir == oldFolder) newTitle else dir
        } shouldBe setOf(otherDict)

        // Even without resolveTitle, date-stripped base name fallback matches.
        customOpenDictionaryNames(card, profileStaleKey) shouldBe setOf(otherDict)

        // Case 2: Migrated via AnkiProfile.renameDictionary -> newTitle key matches directly.
        val profileMigrated = profileStaleKey.renameDictionary(listOf(oldFolder), newTitle)
        customOpenDictionaryNames(card, profileMigrated) shouldBe setOf(otherDict)

        // Case 3: Migrated always_expanded on newTitle.
        val profileExpanded = AnkiProfile(
            id = "p2",
            name = "JA",
            dictionaryCollapseMode = AnkiProfile.DICTIONARY_COLLAPSE_CUSTOM,
            dictionaryDisplayModes = mapOf(
                oldFolder to AnkiProfile.DICTIONARY_DISPLAY_ALWAYS_EXPANDED,
                otherDict to AnkiProfile.DICTIONARY_DISPLAY_ALWAYS_COLLAPSED,
            ),
        ).renameDictionary(listOf(oldFolder), newTitle)
        customOpenDictionaryNames(card, profileExpanded) shouldBe setOf(newTitle)
    }
}
