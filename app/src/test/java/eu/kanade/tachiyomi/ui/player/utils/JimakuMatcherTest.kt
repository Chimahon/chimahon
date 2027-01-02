package eu.kanade.tachiyomi.ui.player.utils

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

class JimakuMatcherTest {
    private val anime = JimakuEntry(1404, "Hana Yori Dango", "Boys Over Flowers", "花より男子")
    private val drama = JimakuEntry(4907, "Hana Yori Dango", "BOYS OVER FLOWERS", "花より男子", JimakuFlags(anime = false))
    private val film = JimakuEntry(7816, "Hana Yori Dango Final", flags = JimakuFlags(anime = false, movie = true))
    private val guess = JimakuMediaGuess("Hana Yori Dango", episode = 1, season = 1)

    @Test
    fun exactAliasesIncludeBothAdaptationsButExcludeTheMovie() {
        val entries = listOf(film, anime, drama)
        for (title in listOf("hana-yori dango", "Boys Over Flowers", "花より男子")) {
            assertEquals(listOf(anime, drama), selectJimakuEntries(entries, title))
        }
        assertEquals(1, selectJimakuEntries(entries, "Hana Yori").size)
        assertEquals(emptyList<JimakuEntry>(), selectJimakuEntries(emptyList(), guess.title))
    }

    @Test
    fun matchesBothAdaptationsAndRetriesOnlyTheEntryThatNeedsIt() = runBlocking {
        val requests = mutableListOf<Pair<Long, Int?>>()
        val files = findMatchingJimakuFiles(listOf(anime, drama, film), guess) { entry, episode ->
            requests += entry.id to episode
            when {
                entry == anime -> listOf(file("anime", "S01E01.srt"))
                episode != null -> emptyList()
                else -> listOf(
                    file("drama", "S01E01.srt"),
                    file("resynced", "花より男子１st ＃01 (resynced).srt"),
                    file("other-season", "花より男子２nd ＃01.srt"),
                    file("other-episode", "花より男子１st ＃02.srt"),
                    file("styled", "S01E01.ass"),
                    file("archive", "S01E01.ass.zip"),
                    file("anime", "S01E01 copy.srt"),
                )
            }
        }
        assertEquals(listOf(1404L to 1, 4907L to 1, 4907L to null), requests)
        assertEquals(
            mapOf(
                "anime" to "[Anime] S01E01.srt",
                "drama" to "[Live action] S01E01.srt",
                "styled" to "[Live action] S01E01.ass",
                "resynced" to "[Live action] 花より男子１st ＃01 (resynced).srt",
            ),
            files.associate { it.url to it.name },
        )
        assertEquals(4, files.size)
    }

    @Test
    fun matchesTextSubtitlesCaseInsensitivelyAndSkipsOtherEpisodes() {
        val files = listOf(
            "S01E01.srt",
            "S01E01.ASS",
            "S01E01.sSa",
            "S01E01.vtt",
            "S01E01.ass.zip",
            "S01E01.mkv",
            "S01E01.ass.bak",
            "S01E02.ass",
            "S02E01.ssa",
        ).map { file(it, it) }

        val matches = files.matchedSubtitleFiles(guess, episodeFiltered = true)
        assertEquals(
            setOf("S01E01.srt", "S01E01.ASS", "S01E01.sSa", "S01E01.vtt"),
            matches.map { it.name }.toSet(),
        )
    }

    @Test
    fun duplicateAssNamesKeepTheirExtensionWithoutRetryingTheEpisode() = runBlocking {
        val files = findMatchingJimakuFiles(listOf(anime), guess) { _, episode ->
            assertEquals(1, episode)
            listOf(file("a", "S01E01.ASS"), file("b", "S01E01.ASS"))
        }
        assertEquals(listOf("S01E01.ASS", "S01E01 (2).ASS"), files.map { it.name })
    }

    @Test
    fun charlotteMatchesEachEpisodeWithAndWithoutTheApiFilter() = runBlocking {
        val entry = JimakuEntry(1125, "Charlotte")
        val tracks = (1..13).map { episode ->
            val number = episode.toString().padStart(2, '0')
            file("ep$episode", "[kamigami] Charlotte - $number [1280×720 x264 AAC][JPN].ass")
        }
        val archive = file("batch", "[kamigami] Charlotte [1280×720 x264 AAC][JPN, ENG].7z")
        for ((index, expected) in tracks.withIndex()) {
            val episode = index + 1
            val target = JimakuMediaGuess("Charlotte", episode)
            val parsed = requireNotNull(guessJimakuMedia(expected.name))
            assertEquals(target, parsed)
            val filtered = findMatchingJimakuFiles(listOf(entry), target) { _, requested ->
                assertEquals(episode, requested)
                listOf(expected)
            }
            assertEquals(listOf(expected), filtered)
            val fallback = findMatchingJimakuFiles(listOf(entry), target) { _, requested ->
                if (requested == null) tracks + archive else emptyList()
            }
            assertEquals(listOf(expected), fallback)
        }
    }

    @Test
    fun videoMetadataDoesNotOverrideEpisodeOrSeasonMarkers() {
        for (tag in listOf("640x480 x264", "1280×720 x265", "1920 X 1080 H.264 10-bit", "720p 10bit")) {
            val numbered = requireNotNull(guessJimakuMedia("Show - 10 [$tag].ass"))
            assertEquals(10, numbered.episode)
            assertEquals(setOf(10), numbered.episodeCandidates)
            assertNull(numbered.season)
            val unnumbered = requireNotNull(guessJimakuMedia("Show [$tag].ass"))
            assertNull(unnumbered.episode)
            assertNull(unnumbered.season)
        }
        for (marker in listOf("2x10", "S02E10")) {
            val parsed = requireNotNull(guessJimakuMedia("Show $marker [1280×720 x264].srt"))
            assertEquals(2, parsed.season)
            assertEquals(10, parsed.episode)
        }
        assertEquals(2, guessJimakuMedia("Show [02] [1280×720 x264].ass")?.episode)
        assertEquals(2, guessJimakuMedia("Show - 02 x264.ass")?.episode)
    }

    @Test
    fun unnumberedVideoDoesNotFetchEveryEpisode() = runBlocking {
        val files = findMatchingJimakuFiles(listOf(anime), guess.copy(episode = null)) { _, _ ->
            listOf(file("a", "S01E01.srt"), file("b", "S01E02.srt"), file("c", "Show.srt"))
        }
        assertEquals(listOf("Show.srt"), files.map { it.name })
        val movie = findMatchingJimakuFiles(listOf(film), JimakuMediaGuess(film.name, null)) { _, _ ->
            listOf(file("film", "Hana Yori Dango Final (2008).srt"))
        }
        assertEquals(1, movie.size)
    }

    @Test
    fun unavailableEntryDoesNotHideOtherMatches() = runBlocking {
        val files = findMatchingJimakuFiles(listOf(anime, drama), guess) { entry, _ ->
            if (entry == anime) throw IOException("unavailable")
            listOf(file("a", "花より男子1st #01.srt"))
        }
        assertEquals(listOf("[Live action] 花より男子1st #01.srt"), files.map { it.name })
    }

    @Test
    fun cancellationStopsFetchingMoreEntries() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                findMatchingJimakuFiles(listOf(anime, drama), guess) { _, _ -> throw CancellationException() }
            }
        }
    }

    private fun file(url: String, name: String) = JimakuFile(url, name, 1, "")
}
