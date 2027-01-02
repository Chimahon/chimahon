package eu.kanade.tachiyomi.ui.player.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random

class SubtitleAlignmentTest {
    private fun dialogue(seed: Int, count: Int = 300): List<CueTime> {
        val random = Random(seed)
        var time = 10_000L
        return List(count) {
            time += random.nextLong(1200, 7500)
            CueTime(time, time + random.nextLong(600, 2800))
        }
    }

    private val original = dialogue(24)

    @Test
    fun constantOffsetsInBothDirectionsAndIdenticalTracks() {
        for (delta in listOf(-9500L, 0L, 2321L, 92_123L)) {
            val shifted = original.map { CueTime(it.start + delta, it.end + delta) }
            val alignment = requireNotNull(SubtitleAligner.align(original, shifted))
            assertEquals(shifted, original.map(alignment::apply))
        }
    }

    @Test
    fun adjustsDriftAndTwoDifferentCutsAcrossLanguages() {
        for (rate in listOf(1.0, 1.001, 25.025 / 24, 24.0 / 25, 1.012)) {
            val random = Random(329)
            val translated = original.mapIndexed { i, cue ->
                val delta = 2200 + (if (i >= 94) 32_000 else 0) + (if (i >= 212) 15_000 else 0)
                val start = (cue.start * rate).roundToLong() + delta
                CueTime(start, start + random.nextLong(700, 3100))
            }
            val noisy = translated.filterIndexed { i, _ -> i % 7 != 0 }
                .map { it.copy(start = it.start + random.nextLong(-120, 120)) }
            val result = requireNotNull(SubtitleAligner.align(original, noisy)) { "rate=$rate" }
            val errors = original.indices.map { abs(result.apply(original[it]).start - translated[it].start) }.sorted()
            assertTrue(errors[errors.size * 95 / 100] < 230, "rate=$rate, p95=${errors[285]}")
            assertTrue(errors.count { it > 500 } <= 2, "rate=$rate")
        }
    }

    @Test
    fun supportsRemovingAnAdBreakAndOverlappingAssLayers() {
        val external = original.mapIndexed { i, cue ->
            val extra = if (i < 160) 0 else 60_000
            CueTime(cue.start + extra, cue.end + extra)
        }
        val alignment = requireNotNull(SubtitleAligner.align(external + external, original))
        assertEquals(original, external.map(alignment::apply))
    }

    @Test
    fun missingTranslationAtTheEdgeOfABreakDoesNotReverseTheTimeline() {
        val source = original.mapIndexed { i, cue ->
            val delay = if (i < 18) 0L else 10_000L
            CueTime(cue.start + delay, cue.end + delay)
        }
        val reference = original.filterIndexed { i, _ -> i !in 16..18 }
        val result = requireNotNull(SubtitleAligner.align(source, reference))
        assertEquals(original, source.map(result::apply))
    }

    @Test
    fun rejectsSparseUnrelatedAndSharedOpeningOnly() {
        assertNull(SubtitleAligner.align(original, emptyList()))
        assertNull(SubtitleAligner.align(original, original.take(30)))
        assertNull(SubtitleAligner.align(original, original.take(150)))
        assertNull(SubtitleAligner.align(original.take(10), original.take(10)))
        for (seed in 0..4) {
            val other = dialogue(seed)
            assertNull(SubtitleAligner.align(original, other))
            assertNull(SubtitleAligner.align(original, original.take(30) + other.drop(30)))
        }
    }

    @Test
    fun honorsCancellationDuringAlignment() {
        var calls = 0
        assertThrows(InterruptedException::class.java) {
            SubtitleAligner.align(original, original) {
                if (++calls > 10) throw InterruptedException()
            }
        }
    }

    @Test
    fun aCueAcrossACutKeepsItsDurationAndNegativeTimesAreClipped() {
        val mapping = SubtitleAlignment(
            listOf(
                SubtitleAlignment.Part(0, 1.0, -500.0),
                SubtitleAlignment.Part(5000, 1.0, 9000.0),
            ),
        )
        assertEquals(CueTime(0, 1500), mapping.apply(CueTime(100, 2000)))
        assertEquals(CueTime(3500, 5500), mapping.apply(CueTime(4000, 6000)))
        assertEquals(CueTime(14000, 15000), mapping.apply(CueTime(5000, 6000)))
    }

    @Test
    fun onlyRewritesCueTimestamps(@TempDir dir: File) {
        val examples = listOf(
            "1\r\n00:00:10,000 --> 00:00:12,300\r\n<i>雪</i>\r\n" to "00:00:11,250 --> 00:00:13,550",
            "WEBVTT\n\n00:10.000 --> 00:12.300 align:start\nHello" to "00:00:11.250 --> 00:00:13.550",
            "[Events]\nDialogue: 0,0:00:10.00,0:00:12.30,Default,,0,0,0,,{\\i1}文字, 日本語" to "0:00:11.25,0:00:13.55",
            "Dialogue: Marked=0,0:00:10.00,0:00:12.30,Text,,0,0,0,,A" to "0:00:11.25,0:00:13.55",
        )
        val mapping = SubtitleAlignment(listOf(SubtitleAlignment.Part(0, 1.0, 1250.0)))
        for ((text, expected) in examples) {
            val source = dir.resolve("source").apply { writeText(text) }
            val out = dir.resolve("out")
            val document = requireNotNull(SubtitleDocument.read(source.inputStream()))
            assertEquals(listOf(CueTime(10_000, 12_300)), document.cues)
            document.write(out, mapping)
            assertEquals(text, source.readText())
            val old = Regex("""(?:0{1,2}:)?00:10[.,]0+.*?12[.,]30+""")
            assertEquals(text.replaceFirst(old, expected), out.readText())
        }
        assertNull(SubtitleDocument.read("WEBVTT\ninvalid".byteInputStream()))
        assertNull(SubtitleDocument.read("0".repeat(4 * 1024 * 1024 + 1).byteInputStream()))
    }
}
