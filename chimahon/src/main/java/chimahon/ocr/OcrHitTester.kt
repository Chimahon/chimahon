package chimahon.ocr

/** Normalized OCR bounds used for shared, scale-aware block hit testing. */
data class OcrNormalizedBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class OcrCharacterHit(
    val offset: Int,
    val distance: Float,
)

data class OcrCharacterLine<T>(
    val value: T,
    val text: String,
    val textOffset: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val rotation: Float,
    val vertical: Boolean,
    val charSpans: List<Float>? = null,
)

data class OcrCharacterLineHit<T>(
    val value: T,
    val lineOffset: Int,
    val textOffset: Int,
    val distance: Float,
)

object OcrHitTester {
    /** Approximate relative advance width used when exact per-character spans are unavailable. */
    fun charWeight(ch: Char): Float = when {
        ch == ' ' || ch in "ijlItf1.,:;!'|`\\\"" -> 0.42f
        ch.code < 0x80 || ch.code in 0xFF61..0xFF9F -> 0.62f
        else -> 1.0f
    }

    /** Normalized [start, end] fraction within a line for character [index]. */
    fun charSpan(
        text: String,
        index: Int,
        vertical: Boolean,
        charSpans: List<Float>? = null,
    ): Pair<Float, Float> {
        if (text.isEmpty() || index !in text.indices) return 0f to 0f
        if (charSpans != null && charSpans.size == text.length * 2) {
            val start = charSpans[index * 2].coerceIn(0f, 1f)
            val end = charSpans[index * 2 + 1].coerceIn(start, 1f)
            return start to end
        }
        val n = text.length.coerceAtLeast(1)
        if (vertical) {
            return index.toFloat() / n to (index + 1f) / n
        }
        var total = 0f
        var prefix = 0f
        for (i in text.indices) {
            val w = charWeight(text[i])
            if (i < index) prefix += w
            total += w
        }
        if (total <= 0f) return index.toFloat() / n to (index + 1f) / n
        val w = charWeight(text[index])
        return (prefix / total).coerceIn(0f, 1f) to ((prefix + w) / total).coerceIn(0f, 1f)
    }

    /** Normalized [start, end] fraction within a line for the character range `[start, end)`. */
    fun rangeSpan(
        text: String,
        start: Int,
        end: Int,
        vertical: Boolean,
        charSpans: List<Float>? = null,
    ): Pair<Float, Float> {
        if (text.isEmpty()) return 0f to 0f
        val sIdx = start.coerceIn(0, text.lastIndex)
        val eIdx = (end - 1).coerceIn(sIdx, text.lastIndex)
        val (s0, _) = charSpan(text, sIdx, vertical, charSpans)
        val (_, e1) = charSpan(text, eIdx, vertical, charSpans)
        return s0 to e1.coerceAtLeast(s0)
    }
    /**
     * Finds the OCR block whose center is closest to a normalized source coordinate.
     * The scale factors expand around each block's center, matching OCR overlay
     * rendering and preventing selection from drifting at scaled box edges.
     */
    fun <T> findBlock(
        blocks: Iterable<T>,
        x: Float,
        y: Float,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        paddingX: Float = 0f,
        paddingY: Float = 0f,
        bounds: (T) -> OcrNormalizedBounds,
    ): T? = blocks
        .filter { block -> contains(bounds(block), x, y, scaleX, scaleY, paddingX, paddingY) }
        .minByOrNull { block ->
            val box = bounds(block)
            val dx = x - (box.left + box.right) / 2f
            val dy = y - (box.top + box.bottom) / 2f
            dx * dx + dy * dy
        }

    fun contains(
        box: OcrNormalizedBounds,
        x: Float,
        y: Float,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        paddingX: Float = 0f,
        paddingY: Float = 0f,
    ): Boolean {
        val centerX = (box.left + box.right) / 2f
        val centerY = (box.top + box.bottom) / 2f
        val halfWidth = (box.right - box.left) * scaleX / 2f
        val halfHeight = (box.bottom - box.top) * scaleY / 2f
        return x >= centerX - halfWidth - paddingX && x <= centerX + halfWidth + paddingX &&
            y >= centerY - halfHeight - paddingY && y <= centerY + halfHeight + paddingY
    }

    /**
     * Maps a point to the character cell drawn inside a possibly rotated OCR line.
     * Coordinates may be in any space as long as the point and bounds use the same one.
     */
    fun hitCharacter(
        text: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        x: Float,
        y: Float,
        rotation: Float,
        vertical: Boolean,
        charSpans: List<Float>? = null,
    ): OcrCharacterHit? {
        if (text.isEmpty()) return null

        val width = right - left
        val height = bottom - top
        if (width <= 0f || height <= 0f) return null
        val centerX = left + width / 2f
        val centerY = top + height / 2f
        val radians = Math.toRadians(-rotation.toDouble())
        val dx = (x - centerX).toDouble()
        val dy = (y - centerY).toDouble()
        val localX = (dx * Math.cos(radians) - dy * Math.sin(radians)).toFloat() + width / 2f
        val localY = (dx * Math.sin(radians) + dy * Math.cos(radians)).toFloat() + height / 2f

        if (localX < 0f || localX > width || localY < 0f || localY > height) return null

        val posFrac = if (vertical) (localY / height).coerceIn(0f, 1f) else (localX / width).coerceIn(0f, 1f)
        val perpDist = if (vertical) kotlin.math.abs(localX - width / 2f) else kotlin.math.abs(localY - height / 2f)
        val offset = resolveOffsetAtFraction(text, posFrac, vertical, charSpans)
        return OcrCharacterHit(offset = offset, distance = perpDist)
    }

    private fun resolveOffsetAtFraction(
        text: String,
        posFrac: Float,
        vertical: Boolean,
        charSpans: List<Float>?,
    ): Int {
        if (charSpans != null && charSpans.size == text.length * 2) {
            var bestContaining = -1
            var bestContainingDist = Float.MAX_VALUE
            var bestNearest = 0
            var bestNearestDist = Float.MAX_VALUE
            for (i in text.indices) {
                val s = charSpans[i * 2].coerceIn(0f, 1f)
                val e = charSpans[i * 2 + 1].coerceIn(s, 1f)
                val centerDist = kotlin.math.abs(posFrac - (s + e) * 0.5f)
                if (posFrac in s..e && centerDist < bestContainingDist) {
                    bestContainingDist = centerDist
                    bestContaining = i
                }
                val edgeDist = when {
                    posFrac < s -> s - posFrac
                    posFrac > e -> posFrac - e
                    else -> 0f
                }
                if (edgeDist < bestNearestDist || (edgeDist == bestNearestDist && centerDist < kotlin.math.abs(posFrac - (charSpans[bestNearest * 2] + charSpans[bestNearest * 2 + 1]) * 0.5f))) {
                    bestNearestDist = edgeDist
                    bestNearest = i
                }
            }
            return if (bestContaining >= 0) bestContaining else bestNearest
        }
        if (vertical) {
            return (posFrac * text.length).toInt().coerceIn(0, text.length - 1)
        }
        var total = 0f
        for (i in text.indices) total += charWeight(text[i])
        if (total <= 0f) return (posFrac * text.length).toInt().coerceIn(0, text.length - 1)
        val target = posFrac * total
        var acc = 0f
        for (i in text.indices) {
            acc += charWeight(text[i])
            if (target <= acc) return i
        }
        return text.length - 1
    }

    /** Selects the nearest rendered OCR line and maps the point to its character. */
    fun <T> hitLines(
        lines: Iterable<OcrCharacterLine<T>>,
        x: Float,
        y: Float,
    ): OcrCharacterLineHit<T>? = lines.mapNotNull { line ->
        hitCharacter(
            text = line.text,
            left = line.left,
            top = line.top,
            right = line.right,
            bottom = line.bottom,
            x = x,
            y = y,
            rotation = line.rotation,
            vertical = line.vertical,
            charSpans = line.charSpans,
        )?.let { hit ->
            OcrCharacterLineHit(
                value = line.value,
                lineOffset = hit.offset,
                textOffset = line.textOffset + hit.offset,
                distance = hit.distance,
            )
        }
    }.minByOrNull { it.distance }

    /** Uses manga's OCR line-orientation heuristic. */
    fun isLineVertical(
        blockVertical: Boolean,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): Boolean {
        val width = right - left
        if (width <= 0f) return blockVertical
        return blockVertical || (bottom - top) / width > 1.2f
    }
}
