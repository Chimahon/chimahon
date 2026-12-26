package eu.kanade.tachiyomi.ui.reader.viewer.pager

/**
 * Use one scale for both pages so that their relative sizes and OCR coordinates stay aligned.
 * Allow at most a quarter of the heap (capped at 96 MiB) for the two ARGB inputs and canvas.
 * The rest is needed by the reader, cached images, OCR, compressed streams and decoder scratch.
 */
internal fun spreadSampleSize(
    firstWidth: Int,
    firstHeight: Int,
    secondWidth: Int,
    secondHeight: Int,
    heapBytes: Long,
): Int {
    val maxPixels = minOf(heapBytes / 4, 96L * 1024 * 1024) / 4
    var sample = 1
    while (true) {
        fun scaled(size: Int) = (size.toLong() + sample - 1) / sample
        val w1 = scaled(firstWidth)
        val h1 = scaled(firstHeight)
        val w2 = scaled(secondWidth)
        val h2 = scaled(secondHeight)
        // Reserve the largest center margin. Check each product before adding to avoid overflow.
        val canvas = (w1 + w2 + 96) * maxOf(h1, h2).toDouble()
        if (canvas + w1 * h1 + w2 * h2 <= maxPixels) return sample
        check(sample < 1 shl 30) { "Image too large to combine" }
        sample *= 2
    }
}
