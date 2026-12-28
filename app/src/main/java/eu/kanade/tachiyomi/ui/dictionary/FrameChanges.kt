package eu.kanade.tachiyomi.ui.dictionary

/** Native sampling returns the fingerprint above a 32-bit mask in 4x8 tile order.
 * Accumulate until a successful settle, including all cancelled detection passes. */
internal class FrameChanges {
    var fingerprint = 0L
        private set
    var resetBaseline = true
        private set
    var dirty = -1
        private set

    fun reset() {
        resetBaseline = true
        dirty = -1
    }

    fun record(sample: Long): Boolean {
        resetBaseline = false
        fingerprint = sample ushr 32
        dirty = dirty or sample.toInt()
        return sample.toInt() != 0
    }

    fun settled() {
        dirty = 0
    }
}
