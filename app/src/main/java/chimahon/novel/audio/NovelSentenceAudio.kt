package chimahon.novel.audio

import android.content.Context
import android.net.Uri
import chimahon.anki.LazyAnkiSentenceAudioProvider
import eu.kanade.tachiyomi.ui.player.mining.AndroidSentenceAudioInputAcquirer
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioCaptureRequest
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioCaptureService
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioInputKind
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioInputOrigin
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioInputSpec
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun novelSentenceAudioProvider(context: Context, audio: Uri, line: SrtLine) =
    LazyAnkiSentenceAudioProvider {
        val file = audio.scheme == "file"
        val input = SentenceAudioInputSpec(
            value = if (file) audio.path.orEmpty() else audio.toString(),
            kind = if (file) SentenceAudioInputKind.LOCAL_FILE else SentenceAudioInputKind.CONTENT_URI,
            headers = emptyList(),
            origin = SentenceAudioInputOrigin.NOVEL_AUDIO,
        )
        SentenceAudioCaptureService(context.cacheDir, AndroidSentenceAudioInputAcquirer(context)).prepare(
            SentenceAudioCaptureRequest(input, line.startMs / 1000.0, line.endMs / 1000.0)
                .withSubtitlePadding(Injekt.get<SubtitlePreferences>()),
        )
    }
