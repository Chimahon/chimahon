package chimahon.anki

import chimahon.LookupResult
import chimahon.TermResult
import chimahon.TransformGroup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AnkiCardCreatorFuriganaTest {

    @Test
    fun `conjugated verbs attach furigana only to kanji stems and kana-only words get none`() {
        val sentence = "大量に焚いときました言わない操縦してみたい!"
        val entries = mapOf(
            "大量" to result(matched = "大量", expression = "大量", reading = "たいりょう"),
            "焚いときました" to result(matched = "焚いときました", expression = "焚く", reading = "たく"),
            "言わない" to result(matched = "言わない", expression = "言う", reading = "いう"),
            "操縦" to result(matched = "操縦", expression = "操縦", reading = "そうじゅう"),
            "してみたい" to result(matched = "してみたい", expression = "為る", reading = "する"),
        )
        val lookup: (String) -> List<LookupResult> = { suffix ->
            entries.entries
                .filter { (key, _) -> suffix.startsWith(key) }
                .map { it.value }
        }

        assertEquals(
            "大量[たいりょう]に 焚[た]いときました 言[い]わない 操縦[そうじゅう]してみたい!",
            AnkiCardCreator.buildSentenceFuriganaPlain(sentence, lookup),
        )
        assertEquals(
            "<ruby>大量<rt>たいりょう</rt></ruby>に<ruby>焚<rt>た</rt></ruby>いときました<ruby>言<rt>い</rt></ruby>わない<ruby>操縦<rt>そうじゅう</rt></ruby>してみたい!",
            AnkiCardCreator.buildSentenceFuriganaHtml(sentence, lookup),
        )
    }

    @Test
    fun `compound verbs keep readings on each kanji stem`() {
        val sentence = "思い出さなかったし書き換えた"
        val entries = mapOf(
            "思い出さなかった" to result(matched = "思い出さなかった", expression = "思い出す", reading = "おもいだす"),
            "書き換えた" to result(matched = "書き換えた", expression = "書き換える", reading = "かきかえる"),
        )
        val lookup: (String) -> List<LookupResult> = { suffix ->
            entries.entries
                .filter { (key, _) -> suffix.startsWith(key) }
                .map { it.value }
        }

        assertEquals(
            "思[おも]い 出[だ]さなかったし 書[か]き 換[か]えた",
            AnkiCardCreator.buildSentenceFuriganaPlain(sentence, lookup),
        )
        assertEquals(
            "<ruby>思<rt>おも</rt></ruby>い<ruby>出<rt>だ</rt></ruby>さなかったし<ruby>書<rt>か</rt></ruby>き<ruby>換<rt>か</rt></ruby>えた",
            AnkiCardCreator.buildSentenceFuriganaHtml(sentence, lookup),
        )
    }

    @Test
    fun `irregular kuru conjugations use the right stem reading`() {
        val sentence = "来ない来た来ます来る"
        val entries = mapOf(
            "来ない" to result(matched = "来ない", expression = "来る", reading = "くる"),
            "来た" to result(matched = "来た", expression = "来る", reading = "くる"),
            "来ます" to result(matched = "来ます", expression = "来る", reading = "くる"),
            "来る" to result(matched = "来る", expression = "来る", reading = "くる"),
        )
        val lookup: (String) -> List<LookupResult> = { suffix ->
            entries.entries
                .filter { (key, _) -> suffix.startsWith(key) }
                .map { it.value }
        }

        assertEquals(
            "来[こ]ない 来[き]た 来[き]ます 来[く]る",
            AnkiCardCreator.buildSentenceFuriganaPlain(sentence, lookup),
        )
    }

    @Test
    fun `opening punctuation before kanji inserts leading space for Anki ruby syntax`() {
        val sentence = "「大量」"
        val lookup: (String) -> List<LookupResult> = { suffix ->
            if (suffix.startsWith("大量")) {
                listOf(result(matched = "大量", expression = "大量", reading = "たいりょう"))
            } else {
                emptyList()
            }
        }

        assertEquals("「 大量[たいりょう]」", AnkiCardCreator.buildSentenceFuriganaPlain(sentence, lookup))
    }

    @Test
    fun `buildFuriganaPlain inserts spaces only before non-initial ruby blocks`() {
        assertEquals("食[た]べる", AnkiCardCreator.buildFuriganaPlain("食べる", "たべる"))
        assertEquals("お 金[かね]", AnkiCardCreator.buildFuriganaPlain("お金", "おかね"))
        assertEquals("食[た]べ 方[かた]", AnkiCardCreator.buildFuriganaPlain("食べ方", "たべかた"))
    }

    @Test
    fun `mismatched dictionary expression emits plain text instead of attaching dictionary reading`() {
        assertEquals(
            listOf("漢字x" to ""),
            AnkiCardCreator.resolveSentenceFuriganaSegments(
                matched = "漢字x",
                expression = "別語",
                reading = "べつご",
            ),
        )
    }

    private fun result(
        matched: String,
        expression: String,
        reading: String,
    ): LookupResult = LookupResult(
        matched = matched,
        deinflected = expression,
        process = emptyArray<TransformGroup>(),
        term = TermResult(
            expression = expression,
            reading = reading,
            rules = "",
            glossaries = emptyArray(),
            frequencies = emptyArray(),
            pitches = emptyArray(),
        ),
        preprocessorSteps = 0,
    )
}
