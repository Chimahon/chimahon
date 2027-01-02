package eu.kanade.tachiyomi.ui.player.sync

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class CueTime(val start: Long, val end: Long)

/** Milliseconds on the external file's clock, mapped onto the video's clock. */
internal class SubtitleAlignment(private val parts: List<Part>) {
    internal data class Part(val from: Long, val rate: Double, val offset: Double)

    fun apply(cue: CueTime): CueTime {
        // A line straddling a cut must not stretch across an entire commercial break.
        val part = parts.last { it.from <= cue.start }
        fun map(t: Long) = (t * part.rate + part.offset).roundToLong().coerceAtLeast(0)
        return CueTime(map(cue.start), map(cue.end))
    }
}

/**
 * Align dialogue onsets, independent of text, line wrapping, and language. End times are
 * less consistent across translations (reading time, padding), so preserve cue durations.
 */
internal object SubtitleAligner {
    private const val STEP = 250
    private const val CENTER = 300_000 / STEP
    private const val BINS = 2 * CENTER + 1
    private const val MIN_CUES = 20
    private const val MAX_SAMPLES = 1800

    private fun starts(cues: List<CueTime>): List<Long> {
        val result = mutableListOf<Long>()
        for (time in cues.filter { it.end - it.start in 300..15_000 }.map { it.start }.sorted()) {
            // Overlapping ASS layers and simultaneous speakers are one timing observation.
            if (result.isEmpty() || time - result.last() >= 300) result.add(time)
        }
        return result
    }

    fun align(
        external: List<CueTime>,
        reference: List<CueTime>,
        checkActive: () -> Unit = {},
    ): SubtitleAlignment? {
        val source = starts(external)
        val target = starts(reference)
        val smaller = minOf(source.size, target.size)
        if (smaller < MIN_CUES || max(source.size, target.size) > 3 * smaller) {
            return null
        }
        // Bound the backtrace to 8.3 MiB, even for feature films. Keep the full reference.
        val samples = if (source.size <= MAX_SAMPLES) {
            source
        } else {
            List(MAX_SAMPLES) { source[it * source.size / MAX_SAMPLES] }
        }
        val rate = estimateRate(samples, target, checkActive)
        val path = findOffsets(samples, target, rate, checkActive)
        val parts = mutableListOf<SubtitleAlignment.Part>()
        var start = 0
        for (i in 1..samples.size) {
            if (i < samples.size && abs(path[i] - path[i - 1]) <= 4) continue
            val anchors = (start until i).mapNotNull { j ->
                val predicted = samples[j] * rate + path[j] * STEP
                val nearest = nearest(target, predicted)
                if (abs(nearest - predicted) <= 400) samples[j] to (nearest - samples[j] * rate) else null
            }
            if (anchors.size < 6) return null
            val part = fit(anchors, rate)
            val from = if (start == 0) {
                0L
            } else {
                // A removed break may be several seconds long. When its edge is ambiguous
                // (e.g. a translated line was omitted), place the cut in a nearby silence.
                val old = parts.last()
                val boundary = (max(1, start - 3)..minOf(i - 1, start + 3))
                    .sortedBy { abs(it - start) }
                    .firstOrNull { k ->
                        samples[k - 1] * old.rate + old.offset <= samples[k] * part.rate + part.offset
                    } ?: return null
                (samples[boundary - 1] + samples[boundary]) / 2
            }
            parts.add(part.copy(from = from))
            start = i
        }

        val alignment = SubtitleAlignment(parts)
        // Check the fitted map against *all* lines, counting each reference at most once.
        // A shared opening/ending or a sparse signs track must not justify replacing a file.
        val thirds = IntArray(3)
        var matched = 0
        var lastMatch = -1L
        var previous = -1L
        for ((index, time) in source.withIndex()) {
            val mapped = alignment.apply(CueTime(time, time)).start
            if (mapped < previous) return null
            previous = mapped
            val closest = nearest(target, mapped.toDouble())
            if (closest > lastMatch && abs(closest - mapped) <= 300) {
                thirds[index * 3 / source.size]++
                matched++
                lastMatch = closest
            }
        }
        // An in-progress mpv read can have many correct hits but only in the first few minutes.
        if (thirds.any { it < max(2, source.size / 20) }) return null
        if (matched < 14 || matched * 2.0 / (source.size + target.size) < 0.46) return null
        return alignment
    }

    private fun nearest(times: List<Long>, time: Double): Long {
        val index = times.binarySearch(time.roundToLong())
        if (index >= 0) return times[index]
        val right = -index - 1
        return when {
            right == 0 -> times.first()
            right == times.size -> times.last()
            time - times[right - 1] <= times[right] - time -> times[right - 1]
            else -> times[right]
        }
    }

    // A frame-rate conversion produces a narrow peak in the offset histogram at its true rate.
    private fun estimateRate(source: List<Long>, target: List<Long>, checkActive: () -> Unit): Double {
        val rates = listOf(1.0, 1.001, 1 / 1.001, 25.0 / 24, 24.0 / 25, 25.025 / 24, 24 / 25.025) +
            (-10..10).map { 1.0 + it * 0.005 }
        return rates.maxBy { rate ->
            checkActive()
            val votes = IntArray(BINS)
            var first = 0
            for (i in source.indices step max(1, source.size / 400)) {
                val at = source[i] * rate
                while (first < target.size && target[first] < at - CENTER * STEP) first++
                for (j in first until target.size) {
                    val delta = target[j] - at
                    if (delta > CENTER * STEP) break
                    votes[CENTER + (delta / STEP).roundToInt()]++
                }
            }
            (1 until votes.lastIndex).maxOf { votes[it - 1] + 2 * votes[it] + votes[it + 1] }
        }
    }

    /**
     * Viterbi over possible offsets. A shift costs 1.25 matches per step, capped at 5
     * for a hard cut. Two linear passes compute the best predecessor for every bin.
     * This prevents mismatched individual lines from pulling the whole track around.
     */
    private fun findOffsets(
        source: List<Long>,
        target: List<Long>,
        rate: Double,
        checkActive: () -> Unit,
    ): IntArray {
        val back = Array(source.size) { ShortArray(BINS) }
        val scores = FloatArray(BINS)
        val weights = FloatArray(BINS)
        var best = CENTER
        var first = 0
        for ((i, time) in source.withIndex()) {
            checkActive()
            val previous = back[i]
            val floor = scores[best] - 5f
            for (bin in scores.indices) {
                if (scores[bin] < floor) {
                    scores[bin] = floor
                    previous[bin] = best.toShort()
                } else {
                    previous[bin] = bin.toShort()
                }
                if (bin > 0 && scores[bin - 1] - 1.25f > scores[bin]) {
                    scores[bin] = scores[bin - 1] - 1.25f
                    previous[bin] = previous[bin - 1]
                }
            }
            for (bin in scores.lastIndex - 1 downTo 0) {
                if (scores[bin + 1] - 1.25f > scores[bin]) {
                    scores[bin] = scores[bin + 1] - 1.25f
                    previous[bin] = previous[bin + 1]
                }
            }

            weights.fill(0f)
            val at = time * rate
            while (first < target.size && target[first] < at - CENTER * STEP) first++
            for (j in first until target.size) {
                val delta = target[j] - at
                if (delta > CENTER * STEP) break
                val center = CENTER + (delta / STEP).roundToInt()
                for (bin in max(0, center - 1)..minOf(BINS - 1, center + 1)) {
                    val weight = 1f - abs(delta - (bin - CENTER) * STEP).toFloat() / 400f
                    weights[bin] = max(weights[bin], weight)
                }
            }
            for (bin in scores.indices) scores[bin] += weights[bin]
            for (bin in scores.indices) if (scores[bin] > scores[best]) best = bin
        }
        val path = IntArray(source.size)
        for (i in path.indices.reversed()) {
            path[i] = best - CENTER
            best = back[i][best].toInt()
        }
        return path
    }

    private fun fit(anchors: List<Pair<Long, Double>>, rate: Double): SubtitleAlignment.Part {
        // Estimate residual drift from the outer thirds, robust to isolated spurious matches.
        val count = anchors.size / 3
        fun median(values: List<Double>) = values.sorted()[values.size / 2]
        val left = anchors.take(count)
        val right = anchors.takeLast(count)
        val shift = median(right.map { it.second }) - median(left.map { it.second })
        val span = right[count / 2].first - left[count / 2].first
        val drift = if (abs(shift) > 160 && span > 0) (shift / span).coerceIn(-0.02, 0.02) else 0.0
        val offset = median(anchors.map { (time, delta) -> delta - drift * time })
        return SubtitleAlignment.Part(0, rate + drift, offset)
    }
}
