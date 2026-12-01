package chimahon.player

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.data.animedownload.AnimeDownloadProvider
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import exh.log.xLogW
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class DownloadedSubtitleLoader(
    private val provider: AnimeDownloadProvider = Injekt.get(),
    private val subtitlePreferences: SubtitlePreferences = Injekt.get(),
) {
    fun findForPosition(
        animeTitle: String,
        source: AnimeSource,
        position: Int,
    ): UniFile? {
        if (position < 1) return null
        if (!subtitlePreferences.downloadedSubtitlesEnabled().get()) return null

        return try {
            val animeDir = provider.findAnimeDir(animeTitle, source) ?: return null
            val subsDir = animeDir.findFile(DownloadedSubtitles.DIRECTORY_NAME) ?: return null
            if (!subsDir.isDirectory) return null

            val files = subsDir.listFiles().orEmpty()
                .filter { it.isFile && DownloadedSubtitles.isSubtitleFile(it.name, it.length()) }
            val selectedName = DownloadedSubtitles.sortSubtitleFiles(files.mapNotNull { it.name })
                .getOrNull(position - 1)
                ?: return null
            files.firstOrNull { it.name == selectedName }
        } catch (e: Exception) {
            xLogW("Failed to find a downloaded subtitle for position $position", e)
            null
        }
    }
}
