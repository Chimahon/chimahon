package chimahon.novel.ui.reader

import android.graphics.Bitmap
import chimahon.anki.LazyAnkiSentenceAudioProvider

data class ReaderLookup(
    val lookupText: String,
    val sentence: String,
    val sentenceOffset: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val vertical: Boolean = false,
    val fromWebView: Boolean = false,
    val screenshot: Bitmap? = null,
    val audio: LazyAnkiSentenceAudioProvider? = null,
)
