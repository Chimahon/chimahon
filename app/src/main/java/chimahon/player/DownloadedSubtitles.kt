package chimahon.player

import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import tachiyomi.domain.episode.model.Episode

object DownloadedSubtitles {
    const val DIRECTORY_NAME = "_subs"

    private val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub")

    fun isSubtitleFile(name: String?, length: Long): Boolean {
        if (name.isNullOrBlank() || length <= 0) return false
        return name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXTENSIONS
    }

    fun sortSubtitleFiles(names: List<String>): List<String> {
        return names.sortedWith { first, second -> first.compareToCaseInsensitiveNaturalOrder(second) }
    }

    fun positionsForEpisodes(episodes: List<Episode>): Map<Long, Int> {
        val numberedNumbers = episodes
            .filter { it.isRecognizedNumber }
            .map { it.episodeNumber }
            .distinct()
            .sorted()
        val positionsByNumber = numberedNumbers
            .withIndex()
            .associate { (index, number) -> number to index + 1 }

        var nextUnnumberedPosition = numberedNumbers.size + 1
        return episodes.associate { episode ->
            val position = if (episode.isRecognizedNumber) {
                positionsByNumber.getValue(episode.episodeNumber)
            } else {
                nextUnnumberedPosition++
            }
            episode.id to position
        }
    }
}
