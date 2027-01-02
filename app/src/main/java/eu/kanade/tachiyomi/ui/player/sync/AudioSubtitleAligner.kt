package eu.kanade.tachiyomi.ui.player.sync

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Aligns external subtitle cues against a voice-activity envelope from the video's audio track
 * using zero-mean Pearson correlation with Z-score and peak-margin gating.
 */
internal object AudioSubtitleAligner {
    private const val STEP_MS = SileroVad.FRAME_MS
    private const val MAX_OFFSET_MS = 180_000L
    private const val COARSE_STRIDE = 3 // 96 ms coarse scan, refined to 32 ms
    private const val FINE_RADIUS = 6
    private const val TOP_PEAKS = 5
    private const val PEAK_EXCLUSION_STEPS = 62 // ~2.0 s
    private const val MIN_CUES = 10
    private const val MIN_FRAMES = 300 // ~9.6 s
    private const val MIN_ACTIVE_FRACTION = 0.06
    private const val MAX_ACTIVE_FRACTION = 0.92
    private const val MIN_CORRELATION = 0.14
    private const val MIN_Z_SCORE = 4.5
    private const val MIN_PEAK_MARGIN = 1.25

    fun align(
        cues: List<CueTime>,
        vadProbs: FloatArray,
        windowStartMs: Long,
        checkActive: () -> Unit = {},
    ): SubtitleAlignment? {
        val dialogue = cues.filter { it.end - it.start in 200..20_000 }
        val n = vadProbs.size
        if (dialogue.size < MIN_CUES || n < MIN_FRAMES) return null

        var activeFrames = 0
        var vSum = 0.0
        for (p in vadProbs) {
            if (p >= 0.5f) activeFrames++
            vSum += p
        }
        val activeFraction = activeFrames.toDouble() / n
        if (activeFraction < MIN_ACTIVE_FRACTION || activeFraction > MAX_ACTIVE_FRACTION) return null

        val vMean = vSum / n
        val vCentered = FloatArray(n)
        var vEnergy = 0.0
        for (i in 0 until n) {
            val d = vadProbs[i] - vMean
            vCentered[i] = d.toFloat()
            vEnergy += d * d
        }
        val vNorm = sqrt(vEnergy)
        if (vNorm < 1e-6) return null

        val centerStart = (windowStartMs / STEP_MS).coerceIn(0L, Int.MAX_VALUE.toLong() / 2)
        val maxLagSteps = MAX_OFFSET_MS / STEP_MS
        val minSubStartL = max(-(n / 2).toLong(), centerStart - maxLagSteps)
        val maxCueEndStep = dialogue.maxOf { (it.end + STEP_MS - 1) / STEP_MS }
        val maxSubStartL = min(maxCueEndStep - (n / 2).toLong(), centerStart + maxLagSteps)
        if (minSubStartL > maxSubStartL) return null

        // Bound rasterization strictly to the searched subtitle range so a corrupt 999h cue cannot OOM.
        val gridOrigin = max(0L, minSubStartL)
        val gridEnd = max(gridOrigin + 1L, min(maxCueEndStep + 1L, maxSubStartL + n.toLong()))
        val gridLen = (gridEnd - gridOrigin).toInt()
        val subGrid = ByteArray(gridLen)
        for (cue in dialogue) {
            val fromL = cue.start / STEP_MS
            val toL = (cue.end + STEP_MS - 1) / STEP_MS
            if (toL <= gridOrigin || fromL >= gridEnd) continue
            val from = (fromL - gridOrigin).coerceIn(0L, (gridLen - 1).toLong()).toInt()
            val to = (toL - gridOrigin).coerceIn((from + 1).toLong(), gridLen.toLong()).toInt()
            for (i in from until to) subGrid[i] = 1
        }
        val prefix = IntArray(gridLen + 1)
        for (i in 0 until gridLen) prefix[i + 1] = prefix[i] + subGrid[i]

        fun correlate(subStart: Long): Double {
            val overlapFrom = max(gridOrigin, subStart)
            val overlapTo = min(gridEnd, subStart + n)
            if (overlapTo - overlapFrom < n / 2) return Double.NaN
            val localFrom = (overlapFrom - gridOrigin).toInt()
            val localTo = (overlapTo - gridOrigin).toInt()
            val ones = prefix[localTo] - prefix[localFrom]
            val subActive = ones.toDouble() / n
            if (subActive < 0.02 || subActive > 0.98) return Double.NaN
            val sVar = ones.toDouble() * (1.0 - subActive)
            if (sVar < 1e-6) return Double.NaN
            var dot = 0.0
            val vBase = (overlapFrom - subStart).toInt()
            for (i in 0 until (localTo - localFrom)) {
                if (subGrid[localFrom + i].toInt() != 0) dot += vCentered[vBase + i]
            }
            // Because vCentered has mean 0 over [0, n), dot(vCentered, sub - sMean) == dot(vCentered, sub).
            return dot / (vNorm * sqrt(sVar))
        }

        val coarseCount = ((maxSubStartL - minSubStartL) / COARSE_STRIDE + 1).toInt()
        val coarseStarts = LongArray(coarseCount)
        val coarseScores = DoubleArray(coarseCount)
        var validCount = 0
        var scoreSum = 0.0
        var scoreSqSum = 0.0

        var idx = 0
        var s = minSubStartL
        while (s <= maxSubStartL) {
            if ((idx and 63) == 0) checkActive()
            val c = correlate(s)
            coarseStarts[idx] = s
            coarseScores[idx] = c
            if (!c.isNaN()) {
                validCount++
                scoreSum += c
                scoreSqSum += c * c
            }
            idx++
            s += COARSE_STRIDE
        }
        if (validCount < 20) return null

        val mean = scoreSum / validCount
        val std = sqrt(max(0.0, scoreSqSum / validCount - mean * mean))
        if (std < 1e-6) return null

        // Refine around the strongest non-overlapping coarse peaks to 32 ms precision.
        val topIndices = (0 until idx)
            .filter { !coarseScores[it].isNaN() }
            .sortedByDescending { coarseScores[it] }
        val chosenPeaks = mutableListOf<Long>()
        for (i in topIndices) {
            val startStep = coarseStarts[i]
            if (chosenPeaks.none { abs(it - startStep) < PEAK_EXCLUSION_STEPS }) {
                chosenPeaks.add(startStep)
                if (chosenPeaks.size == TOP_PEAKS) break
            }
        }
        if (chosenPeaks.isEmpty()) return null

        val refinedPeaks = mutableListOf<Pair<Long, Double>>()
        for (peak in chosenPeaks) {
            checkActive()
            val from = max(minSubStartL, peak - FINE_RADIUS)
            val to = min(maxSubStartL, peak + FINE_RADIUS)
            var peakBestStart = peak
            var peakBestScore = Double.NEGATIVE_INFINITY
            var cand = from
            while (cand <= to) {
                val c = correlate(cand)
                if (!c.isNaN() && c > peakBestScore) {
                    peakBestScore = c
                    peakBestStart = cand
                }
                cand++
            }
            if (peakBestScore.isFinite()) refinedPeaks.add(peakBestStart to peakBestScore)
        }
        if (refinedPeaks.isEmpty()) return null

        val (bestStart, bestScore) = refinedPeaks.maxBy { it.second }

        // Compare winning peak against both refined runner-up peaks and coarse background outside +-2 s.
        var runnerUp = mean
        for ((peakStart, peakScore) in refinedPeaks) {
            if (abs(peakStart - bestStart) >= PEAK_EXCLUSION_STEPS && peakScore > runnerUp) {
                runnerUp = peakScore
            }
        }
        for (i in 0 until idx) {
            val c = coarseScores[i]
            if (!c.isNaN() && abs(coarseStarts[i] - bestStart) >= PEAK_EXCLUSION_STEPS && c > runnerUp) {
                runnerUp = c
            }
        }

        val zScore = (bestScore - mean) / std
        val peakMargin = if (runnerUp > mean) (bestScore - mean) / (runnerUp - mean) else Double.POSITIVE_INFINITY
        if (bestScore < MIN_CORRELATION || zScore < MIN_Z_SCORE || peakMargin < MIN_PEAK_MARGIN) {
            return null
        }

        val offsetMs = windowStartMs - bestStart * STEP_MS
        return SubtitleAlignment(listOf(SubtitleAlignment.Part(0L, 1.0, offsetMs.toDouble())))
    }
}
