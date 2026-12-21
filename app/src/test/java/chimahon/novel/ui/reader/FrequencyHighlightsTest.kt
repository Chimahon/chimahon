package chimahon.novel.ui.reader

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FrequencyHighlightsTest {
    @Test
    fun longestWordsAndSupplementaryOffsets() = runBlocking {
        val words = findRankedWords("𤲾、日本語と猫", 500) { query ->
            when {
                query.startsWith("𤲾") -> RankedTerm("𤲾", "𤲾", 499)
                query.startsWith("日本語") -> RankedTerm("日本語", "日本語", 500)
                query.startsWith("と") -> RankedTerm("と", "と", null)
                else -> RankedTerm("猫", "猫", 501)
            }
        }
        assertEquals(listOf(WordSpan(0, 1, "𤲾"), WordSpan(3, 3, "日本語")), words)
    }
}
