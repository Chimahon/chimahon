package chimahon.novel.ui.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReadingSpeedTest {
    @Test
    fun skipsSkimmingAndIdleSamplesWithoutChargingThemToTheNextPage() {
        var time = 0L
        val tracker = ReaderStatisticsTracker("Test", emptyList(), true, { 3000..12000 }, { time })
        tracker.start(0)
        time = 1000
        tracker.update(150)
        time += 300000
        tracker.update(200)
        time += 29000
        tracker.update(200)
        time += 1000
        tracker.update(250)
        assertEquals(50, tracker.state.session.charactersRead)
        assertEquals(30.0, tracker.state.session.readingTime)
        assertEquals(6000, tracker.state.session.lastReadingSpeed)
    }
}
