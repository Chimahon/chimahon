package chimahon.anki

import chimahon.MediaInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PositionMarkerTest {
    @Test
    fun formatsPagesAndPercentageWithoutGuessingMissingPositions() {
        val media = MediaInfo("Title", "Chapter", 14, 52, .369)
        assertEquals("14/52", media.positionMarker(Marker.PAGE) + "/" + media.positionMarker(Marker.PAGE_COUNT))
        assertEquals("37%", media.positionMarker(Marker.PROGRESS))
        assertEquals("100%", media.copy(progress = 1.01).positionMarker(Marker.PROGRESS))
        assertEquals("", media.copy(progress = Double.NaN).positionMarker(Marker.PROGRESS))
        assertEquals("", MediaInfo("", "").positionMarker(Marker.PAGE))
        assertEquals("", null.positionMarker(Marker.PAGE_COUNT))
    }
}
