package chimahon.ocr.history

import eu.kanade.tachiyomi.ui.reader.viewer.OcrTextBlock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal const val SCREEN_OCR_HISTORY_MIN_LIMIT = 5
internal const val SCREEN_OCR_HISTORY_MAX_LIMIT = 100
internal const val SCREEN_OCR_HISTORY_DEFAULT_LIMIT = 20

internal enum class ScreenOcrHistorySwipe {
    OLDER,
    NEWER,
}

internal fun ScreenOcrHistorySwipe.targetIndex(currentIndex: Int, size: Int): Int? {
    if (currentIndex !in 0 until size) return null
    val target = currentIndex + when (this) {
        ScreenOcrHistorySwipe.OLDER -> 1
        ScreenOcrHistorySwipe.NEWER -> -1
    }
    return target.takeIf { it in 0 until size }
}

internal class ScreenOcrHistoryImage(
    val preview: ByteArray,
    val thumbnail: ByteArray,
)

internal class ScreenOcrHistoryEntry(
    val id: Long,
    val capturedAtMillis: Long,
    val image: ScreenOcrHistoryImage,
    val blocks: List<OcrTextBlock>,
) {
    val timeLabel: String
        get() = formatScreenOcrHistoryTimestamp(capturedAtMillis)

    val displayLabel: String
        get() = "#$id · $timeLabel"
}

internal class ScreenOcrHistoryStore {

    private val entries = ArrayDeque<ScreenOcrHistoryEntry>()
    private var nextId = 1L
    private var openedId: Long? = null
    private var maxEntries = SCREEN_OCR_HISTORY_DEFAULT_LIMIT

    val lastOpenedId: Long?
        @Synchronized get() = openedId

    @Synchronized
    fun setLimit(limit: Int) {
        maxEntries = limit.coerceAtLeast(0)
        trimLocked()
    }

    @Synchronized
    fun add(
        image: ScreenOcrHistoryImage,
        blocks: List<OcrTextBlock>,
        capturedAtMillis: Long = System.currentTimeMillis(),
    ): ScreenOcrHistoryEntry {
        val entry = ScreenOcrHistoryEntry(
            id = nextId++,
            capturedAtMillis = capturedAtMillis,
            image = image,
            blocks = blocks.toList(),
        )
        entries.addFirst(entry)
        trimLocked()
        return entry
    }

    @Synchronized
    fun snapshot(): List<ScreenOcrHistoryEntry> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
        nextId = 1L
        openedId = null
    }

    @Synchronized
    fun markOpened(id: Long) {
        if (entries.any { it.id == id }) {
            openedId = id
        }
    }

    private fun trimLocked() {
        while (entries.size > maxEntries) {
            entries.removeLast()
        }
        if (openedId != null && entries.none { it.id == openedId }) {
            openedId = null
        }
    }
}

private fun formatScreenOcrHistoryTimestamp(capturedAtMillis: Long): String {
    val captured = Instant.ofEpochMilli(capturedAtMillis).atZone(ZoneId.systemDefault())
    val formatter = if (captured.toLocalDate() == LocalDate.now()) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    } else {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    }
    return formatter.format(captured)
}
