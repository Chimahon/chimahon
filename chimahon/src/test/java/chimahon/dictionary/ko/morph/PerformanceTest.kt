package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * A coarse JVM budget so a grammar change that blows up the search is caught. Opt-in (`KO_PERF=1`):
 * wall-clock limits are too noisy for shared CI machines.
 */
@EnabledIfEnvironmentVariable(named = "KO_PERF", matches = "1")
class PerformanceTest {

    @Test
    fun `every case analyzes within budget`() {
        val queries = Fixtures.tsv("ko/cases.tsv").map { it[0] } + Fixtures.tsv("ko/flagged.tsv").map { it[0] }
        val analyzer = Fixtures.analyzer
        repeat(3) { queries.forEach { analyzer.analyze(it, Fixtures.lexiconA) } }
        val times = queries.map { q ->
            val t0 = System.nanoTime()
            analyzer.analyze(q, Fixtures.lexiconA)
            q to (System.nanoTime() - t0) / 1_000_000.0
        }.sortedByDescending { it.second }
        val slowest = times.take(5).joinToString { "${it.first} ${"%.1f".format(it.second)}ms" }
        println("slowest: $slowest; mean ${"%.2f".format(times.map { it.second }.average())}ms")
        assertTrue(times.first().second < 50.0, "slowest: $slowest")
        assertTrue(times.map { it.second }.average() < 5.0, "mean too high; slowest: $slowest")
    }

    @Test
    fun `a long sentence stays within the step limit and budget`() {
        val q = "먹어버렸습니다 높아지셨더군요 바에야 친군데"
        // The grammar and stem index load once, at warm-up in the app.
        Fixtures.analyzer.analyze("가요", Fixtures.lexiconA)
        val t0 = System.nanoTime()
        Fixtures.analyzer.analyze(Normalized.of(q, KoreanMorphologyLookup.MAX_CHARS).text, Fixtures.lexiconA)
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        assertTrue(ms < 100.0, "took ${ms}ms")
    }
}
