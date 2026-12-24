package desktop.player

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.serialize
import eu.kanade.tachiyomi.ui.youtube.YouTubePreferences
import eu.kanade.tachiyomi.ui.youtube.YouTubeResolver
import eu.kanade.tachiyomi.ui.youtube.YouTubeSource
import eu.kanade.tachiyomi.ui.youtube.YouTubeVideoMetadata
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.episode.repository.EpisodeRepository
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Plays a video picked in YouTubeBrowserScreen, mirroring PlayerViewModel.loadYoutubeVideo. */
@Composable
fun DesktopYouTubePlayer(
    videoUrl: String,
    onToggleFullscreen: () -> Unit,
    isFullscreen: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var playback by remember { mutableStateOf<YouTubePlayback?>(null) }

    LaunchedEffect(videoUrl) {
        try {
            playback = withIOContext { loadYouTubeVideo(videoUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            context.toast("Failed to load video: ${e.message}")
            onBack()
        }
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        val loaded = playback
        if (loaded == null) {
            BackHandler(onBack = onBack)
            LoadingScreen()
        } else {
            DesktopPlayerScreen(
                animeId = loaded.episode.animeId,
                episodeId = loaded.episode.id,
                standaloneUrl = null,
                standaloneTitle = null,
                initialHostListJson = loaded.hostListJson,
                initialHostIndex = 0,
                initialVidIndex = loaded.vidIndex,
                onToggleFullscreen = onToggleFullscreen,
                isFullscreen = isFullscreen,
                onBack = onBack,
            )
        }
    }
}

private class YouTubePlayback(val episode: Episode, val hostListJson: String, val vidIndex: Int)

private suspend fun loadYouTubeVideo(videoUrl: String): YouTubePlayback {
    val prefs = YouTubePreferences(Injekt.get<Application>())
    val video = YouTubeResolver.resolveVideo(YouTubeResolver.getVideoId(videoUrl), prefs.preferredQuality)
    val streams = video.videoStreams
    check(streams.isNotEmpty()) { "No playable video streams found" }
    return YouTubePlayback(
        episode = getOrInsertEpisode(video, prefs),
        hostListJson = listOf(Hoster(hosterName = "YouTube", videoList = streams)).serialize(),
        vidIndex = streams.indexOfFirst { it.preferred }.coerceAtLeast(0),
    )
}

private suspend fun getOrInsertEpisode(video: YouTubeVideoMetadata, prefs: YouTubePreferences): Episode {
    val animeRepository = Injekt.get<AnimeRepository>()
    val episodeRepository = Injekt.get<EpisodeRepository>()

    val animeId = animeRepository.getAnimeByUrlAndSourceId(video.channelUrl, YouTubeSource.id)?.id
        ?: animeRepository.insertAnime(createChannel(video, prefs))
        ?: error("Failed to create youtube channel")
    return episodeRepository.getEpisodeByUrlAndAnimeId(video.videoUrl, animeId)
        ?: episodeRepository.addAll(
            listOf(
                Episode.create().copy(
                    animeId = animeId,
                    url = video.videoUrl,
                    name = video.videoName,
                    totalSeconds = video.videoLength,
                    dateFetch = System.currentTimeMillis(),
                    dateUpload = video.videoUploadDate,
                    scanlator = video.videoType,
                    previewUrl = video.videoThumbnailUrl,
                    episodeNumber = 0.0,
                ),
            ),
        ).first()
}

private suspend fun createChannel(video: YouTubeVideoMetadata, prefs: YouTubePreferences): Anime {
    val channel = YouTubeResolver.resolveChannel(video.channelId)
    val now = System.currentTimeMillis()
    return Anime.create().copy(
        url = video.channelUrl,
        source = YouTubeSource.id,
        ogTitle = video.channelName,
        ogDescription = channel.description,
        ogThumbnailUrl = channel.avatarUrl,
        backgroundUrl = channel.bannerUrl,
        dateAdded = now,
        lastModifiedAt = now,
        coverLastModified = now,
        backgroundLastModified = now,
        favorite = prefs.addNewChannelsToLibrary,
    )
}
