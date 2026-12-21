package chimahon.ocr

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class LiveBox(val left: Int, val top: Int, val right: Int, val bottom: Int, val skew: Float = 0f) {
    val width get() = right - left
    val height get() = bottom - top
    val vertical get() = height > width * 1.3f
    val length get() = if (vertical) height else width
    val thickness get() = if (vertical) width else height
    val area get() = width.toLong() * height

    fun intersect(other: LiveBox): LiveBox? = LiveBox(
        max(left, other.left), max(top, other.top), min(right, other.right), min(bottom, other.bottom), skew,
    ).takeIf { it.width > 0 && it.height > 0 }

    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom

    fun overlaps(other: LiveBox): Boolean {
        val intersection = intersect(other)?.area ?: return false
        return intersection * 10 > (area + other.area - intersection) * 7
    }
}

data class LiveTarget(val box: LiveBox, val hit: LiveBox)

/** Filter and rank before applying the fallback window budget. */
fun liveTargets(boxes: List<LiveBox>, safe: LiveBox, slop: Int): List<LiveTarget> {
    val distinct = ArrayList<LiveBox>()
    val ranked = boxes.filter { it.intersect(safe) != null }.sortedBy { box ->
        val dx = (box.left + box.right - safe.left - safe.right).toFloat() / safe.width
        val dy = (box.top + box.bottom - safe.top - safe.bottom).toFloat() / safe.height
        // Both illegibly small fragments and giant page decorations rank after dialogue.
        val ideal = max(1, slop * 4)
        hypot(dx, dy) + abs(box.thickness - ideal) * 0.4f / ideal
    }
    for (box in ranked) if (distinct.none { it.overlaps(box) }) distinct += box
    return distinct.mapNotNull { box ->
        var l = box.left - slop
        var t = box.top - slop
        var r = box.right + slop
        var b = box.bottom + slop
        for (other in distinct) {
            if (other === box) continue
            if (other.left < box.right && other.right > box.left) {
                if (other.bottom <= box.top) t = max(t, (box.top + other.bottom) / 2)
                if (other.top >= box.bottom) b = min(b, (box.bottom + other.top) / 2)
            }
            if (other.top < box.bottom && other.bottom > box.top) {
                if (other.right <= box.left) l = max(l, (box.left + other.right) / 2)
                if (other.left >= box.right) r = min(r, (box.right + other.left) / 2)
            }
        }
        LiveBox(l, t, r, b).intersect(safe)?.let { LiveTarget(box, it) }
    }
}

data class DragPoint(val x: Float, val y: Float, val time: Long)

fun replayDuration(points: List<DragPoint>, speed: Float, minimum: Int): Long {
    val duration = (points.last().time - points.first().time).coerceIn(1, 5000)
    if (!speed.isFinite() || speed <= minimum || points.size < 2) return duration
    // Android dispatches one stroke at constant arc speed. Remove the initial
    // pause and preserve the release speed along the recorded path.
    var distance = 0f
    for (i in 1 until points.size) {
        distance += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
    }
    return (distance * 1000 / speed).roundToInt().coerceIn(16, 5000).toLong()
}

/** Callers keep gestures in physical pixels, OCR and cached boxes in capture pixels. */
class LiveViewport(val screenWidth: Int, val screenHeight: Int) {
    private val ratio = min(1f, 1080f / min(screenWidth, screenHeight))
    val width = (screenWidth * ratio).roundToInt()
    val height = (screenHeight * ratio).roundToInt()
    val scaleX = screenWidth.toFloat() / width
    val scaleY = screenHeight.toFloat() / height
    val full = LiveBox(0, 0, width, height)

    fun screen(box: LiveBox) = LiveBox(
        (box.left * scaleX).roundToInt(), (box.top * scaleY).roundToInt(),
        (box.right * scaleX).roundToInt(), (box.bottom * scaleY).roundToInt(), box.skew,
    )

    fun position(box: LiveBox, x: Float, y: Float) = (if (box.vertical) {
        (y / scaleY - box.top) / box.height
    } else {
        (x / scaleX - box.left) / box.width
    }).coerceIn(0f, 1f)

    fun dirtyRegion(mask: Int): LiveBox {
        if (mask == 0 || Integer.bitCount(mask) > 8) return full
        var left = 4
        var top = 8
        var right = 0
        var bottom = 0
        for (i in 0 until 32) {
            if (mask and (1 shl i) == 0) continue
            left = min(left, i % 4)
            top = min(top, i / 4)
            right = max(right, i % 4 + 1)
            bottom = max(bottom, i / 4 + 1)
        }
        val pad = max(24, min(width, height) / 24)
        return LiveBox(
            max(0, left * width / 4 - pad), max(0, top * height / 8 - pad),
            min(width, right * width / 4 + pad), min(height, bottom * height / 8 + pad),
        )
    }
}
