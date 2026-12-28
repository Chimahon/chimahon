package chimahon.ocr

import java.io.Closeable
import java.nio.ByteBuffer

class LiveFrame(val width: Int, val height: Int) {
    var generation = 0L
    val pixels: ByteBuffer = ByteBuffer.allocateDirect(Math.multiplyExact(Math.multiplyExact(width, height), 4))
}

/** Frame sampling is main-thread confined. Model calls run on one worker. */
interface LiveOcr : Closeable {
    val executionCoverage: String
    suspend fun prepare(view: LiveViewport, detail: Int, progress: (Int) -> Unit)
    fun processPlane(
        source: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int,
        reset: Boolean, destination: LiveFrame? = null,
    ): Long
    fun detect(frame: LiveFrame, region: LiveBox): List<LiveBox>
    fun recognize(frame: LiveFrame, box: LiveBox, window: LiveWindow): LiveLine
}

data class LiveLine(val text: String, val centers: List<Float>, val timesteps: Int = 0) {
    fun hit(position: Float): Int? = centers.indices.minByOrNull { kotlin.math.abs(centers[it] - position) }
}

/** Greedy CTC with one peak per nonblank run. Positions are normalized to the reading axis. */
fun decodeLiveLine(
    ids: IntArray, scores: FloatArray, vocabulary: List<String>, window: LiveWindow? = null,
): LiveLine {
    require(ids.size == scores.size)
    val text = StringBuilder()
    val centers = mutableListOf<Float>()
    var i = 0
    while (i < ids.size) {
        val id = ids[i]
        var peak = i++
        while (i < ids.size && ids[i] == id) {
            if (scores[i] > scores[peak]) peak = i
            i++
        }
        if (id == 0) continue
        val token = vocabulary[id]
        text.append(token)
        repeat(token.codePointCount(0, token.length)) { centers += window?.center(peak, ids.size) ?: ((peak + .5f) / ids.size) }
    }
    return LiveLine(text.toString(), centers, ids.size)
}

/** Dictionary lengths and hit indices count Unicode code points. The popup uses UTF-16. */
fun liveLookupStart(text: String, hit: Int, match: (String) -> Int): Int? =
    liveLookupMatch(text, hit, match)?.offset

data class LiveWord(val offset: Int, val start: Int, val end: Int)

fun liveLookupMatch(text: String, hit: Int, match: (String) -> Int): LiveWord? {
    if (hit !in 0 until text.codePointCount(0, text.length)) return null
    var best: LiveWord? = null
    var longest = 0
    for (start in hit downTo maxOf(0, hit - 3)) {
        val offset = text.offsetByCodePoints(0, start)
        val cp = text.codePointAt(offset)
        if (!Character.isLetterOrDigit(cp) && cp != '々'.code) break
        val length = match(text.substring(offset))
        if (length > longest && start + length > hit) {
            longest = length
            best = LiveWord(offset, start, start + length)
        }
    }
    return best
}

/** Project a box onto reading and line-advance axes. Vertical columns advance right to left. */
data class ReadingBounds(val start: Int, val end: Int, val top: Int, val bottom: Int) {
    fun nextDistance(other: ReadingBounds): Int? {
        val height = bottom - top
        val gap = other.top - bottom
        if (gap !in -height / 4..height || other.bottom - other.top !in height / 2..height * 3 / 2) return null
        if (kotlin.math.abs(other.start - start) > height) return null
        if (minOf(end, other.end) - maxOf(start, other.start) < height) return null
        return gap
    }
}
