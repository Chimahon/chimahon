package eu.kanade.tachiyomi.ui.player.sync

import android.content.Context
import java.io.InputStream
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin 16 kHz Silero VAD v6.3 inference engine.
 *
 * Runs the 6-layer network (periodic Hann 256-point STFT -> 4x Conv1d+ReLU -> 128-unit LSTM ->
 * 1x1 Conv+Sigmoid) directly from the MIT-licensed float32 weight asset so Android and Desktop
 * share one zero-dependency implementation with exact parity to silero_vad.onnx v6.3.
 */
internal class SileroVad private constructor(private val weights: Weights) {

    fun score(pcm16: ShortArray, checkActive: () -> Unit = {}): FloatArray {
        val frames = pcm16.size / CHUNK_SAMPLES
        if (frames == 0) return FloatArray(0)
        val probabilities = FloatArray(frames)
        val padded = FloatArray(CONTEXT_SAMPLES + CHUNK_SAMPLES + REFLECT_PAD)
        val fftRe = FloatArray(FFT_SIZE)
        val fftIm = FloatArray(FFT_SIZE)
        val stft = FloatArray(STFT_BINS * STFT_FRAMES)
        val enc0 = FloatArray(128 * 4)
        val enc1 = FloatArray(64 * 2)
        val enc2 = FloatArray(64)
        val enc3 = FloatArray(128)
        val h = FloatArray(HIDDEN)
        val c = FloatArray(HIDDEN)
        val gates = FloatArray(HIDDEN * 4)

        for (frame in 0 until frames) {
            if ((frame and 63) == 0) checkActive()
            val srcOffset = frame * CHUNK_SAMPLES
            if (frame == 0) {
                padded.fill(0f, 0, CONTEXT_SAMPLES)
            } else {
                System.arraycopy(padded, CHUNK_SAMPLES, padded, 0, CONTEXT_SAMPLES)
            }
            for (i in 0 until CHUNK_SAMPLES) {
                padded[CONTEXT_SAMPLES + i] = pcm16[srcOffset + i] * PCM_SCALE
            }
            // ONNX reflect pad [0, 64] mirrors around the final sample without repeating it.
            val lastIdx = CONTEXT_SAMPLES + CHUNK_SAMPLES - 1
            for (i in 0 until REFLECT_PAD) {
                padded[lastIdx + 1 + i] = padded[lastIdx - 1 - i]
            }

            computeStft(padded, fftRe, fftIm, stft)
            conv1dRelu(stft, STFT_BINS, STFT_FRAMES, weights.enc0W, weights.enc0B, 128, 1, enc0)
            conv1dRelu(enc0, 128, 4, weights.enc1W, weights.enc1B, 64, 2, enc1)
            conv1dRelu(enc1, 64, 2, weights.enc2W, weights.enc2B, 64, 2, enc2)
            conv1dRelu(enc2, 64, 1, weights.enc3W, weights.enc3B, 128, 1, enc3)
            probabilities[frame] = lstmAndHead(enc3, h, c, gates)
        }
        return probabilities
    }

    private fun computeStft(padded: FloatArray, re: FloatArray, im: FloatArray, out: FloatArray) {
        for (f in 0 until STFT_FRAMES) {
            val base = f * STFT_HOP
            for (n in 0 until FFT_SIZE) {
                re[n] = padded[base + n] * hannWindow[n]
                im[n] = 0f
            }
            fft256(re, im)
            for (k in 0 until STFT_BINS) {
                val r = re[k]
                val i = im[k]
                out[k * STFT_FRAMES + f] = sqrt(r * r + i * i)
            }
        }
    }

    private fun lstmAndHead(x: FloatArray, h: FloatArray, c: FloatArray, gates: FloatArray): Float {
        val wIh = weights.lstmWih
        val wHh = weights.lstmWhh
        val bias = weights.lstmBias
        for (g in 0 until HIDDEN * 4) {
            var sum = bias[g]
            val row = g * HIDDEN
            for (j in 0 until HIDDEN) {
                sum += wIh[row + j] * x[j] + wHh[row + j] * h[j]
            }
            gates[g] = sum
        }
        val decW = weights.decW
        var logit = weights.decB
        for (j in 0 until HIDDEN) {
            val iGate = sigmoid(gates[j])
            val fGate = sigmoid(gates[HIDDEN + j])
            val gGate = tanh(gates[HIDDEN * 2 + j].toDouble()).toFloat()
            val oGate = sigmoid(gates[HIDDEN * 3 + j])
            val nextC = fGate * c[j] + iGate * gGate
            val nextH = oGate * tanh(nextC.toDouble()).toFloat()
            c[j] = nextC
            h[j] = nextH
            if (nextH > 0f) logit += nextH * decW[j]
        }
        return sigmoid(logit)
    }

    private class Weights(
        val enc0W: FloatArray,
        val enc0B: FloatArray,
        val enc1W: FloatArray,
        val enc1B: FloatArray,
        val enc2W: FloatArray,
        val enc2B: FloatArray,
        val enc3W: FloatArray,
        val enc3B: FloatArray,
        val lstmWih: FloatArray,
        val lstmWhh: FloatArray,
        val lstmBias: FloatArray,
        val decW: FloatArray,
        val decB: Float,
    )

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 512
        const val FRAME_MS = 32
        private const val CONTEXT_SAMPLES = 64
        private const val REFLECT_PAD = 64
        private const val FFT_SIZE = 256
        private const val STFT_HOP = 128
        private const val STFT_BINS = 129
        private const val STFT_FRAMES = 4
        private const val HIDDEN = 128
        private const val PCM_SCALE = 1f / 32768f
        private const val ASSET_PATH = "vad/silero_vad_16k.bin"
        private const val MAGIC = 0x44415653 // "SVAD" little-endian
        private const val VERSION = 1
        private const val TOTAL_FLOATS = 128 * 129 * 3 + 128 +
            64 * 128 * 3 + 64 +
            64 * 64 * 3 + 64 +
            128 * 64 * 3 + 128 +
            512 * 128 * 2 + 512 * 2 +
            128 + 1
        private const val EXPECTED_BYTES = 8 + TOTAL_FLOATS * 4

        private val hannWindow = FloatArray(FFT_SIZE) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / FFT_SIZE))).toFloat()
        }

        private val bitReverse = IntArray(FFT_SIZE) { i ->
            Integer.reverse(i) ushr (32 - 8)
        }

        private val twiddleCos = FloatArray(FFT_SIZE / 2) { k ->
            cos(-2.0 * PI * k / FFT_SIZE).toFloat()
        }

        private val twiddleSin = FloatArray(FFT_SIZE / 2) { k ->
            sin(-2.0 * PI * k / FFT_SIZE).toFloat()
        }

        @Volatile
        private var cached: SoftReference<Weights>? = null

        fun load(context: Context): SileroVad {
            cached?.get()?.let { return SileroVad(it) }
            val loaded = synchronized(this) {
                cached?.get() ?: context.assets.open(ASSET_PATH).use(::readWeights).also {
                    cached = SoftReference(it)
                }
            }
            return SileroVad(loaded)
        }

        internal fun load(stream: InputStream): SileroVad = SileroVad(readWeights(stream))

        private fun readWeights(stream: InputStream): Weights {
            val bytes = stream.readBytes()
            require(bytes.size == EXPECTED_BYTES) {
                "Unexpected Silero VAD weight size: ${bytes.size} (expected $EXPECTED_BYTES)"
            }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(buffer.int == MAGIC && buffer.int == VERSION) { "Invalid Silero VAD weight header" }
            val floats = buffer.asFloatBuffer()
            fun next(count: Int): FloatArray = FloatArray(count).also { floats.get(it) }
            val enc0W = next(128 * 129 * 3)
            val enc0B = next(128)
            val enc1W = next(64 * 128 * 3)
            val enc1B = next(64)
            val enc2W = next(64 * 64 * 3)
            val enc2B = next(64)
            val enc3W = next(128 * 64 * 3)
            val enc3B = next(128)
            val lstmWih = next(512 * 128)
            val lstmWhh = next(512 * 128)
            val biasIh = next(512)
            val biasHh = next(512)
            val lstmBias = FloatArray(512) { biasIh[it] + biasHh[it] }
            val decW = next(128)
            val decB = next(1)[0]
            return Weights(
                enc0W = enc0W,
                enc0B = enc0B,
                enc1W = enc1W,
                enc1B = enc1B,
                enc2W = enc2W,
                enc2B = enc2B,
                enc3W = enc3W,
                enc3B = enc3B,
                lstmWih = lstmWih,
                lstmWhh = lstmWhh,
                lstmBias = lstmBias,
                decW = decW,
                decB = decB,
            )
        }

        private fun conv1dRelu(
            input: FloatArray,
            inCh: Int,
            inLen: Int,
            weight: FloatArray,
            bias: FloatArray,
            outCh: Int,
            stride: Int,
            out: FloatArray,
        ) {
            val outLen = (inLen - 1) / stride + 1
            for (oc in 0 until outCh) {
                val wOutBase = oc * inCh * 3
                val outBase = oc * outLen
                for (ot in 0 until outLen) {
                    val t1 = ot * stride
                    val t0 = t1 - 1
                    val t2 = t1 + 1
                    val has0 = t0 >= 0
                    val has2 = t2 < inLen
                    var sum = bias[oc]
                    var wIdx = wOutBase
                    var iIdx = 0
                    for (ic in 0 until inCh) {
                        if (has0) sum += input[iIdx + t0] * weight[wIdx]
                        sum += input[iIdx + t1] * weight[wIdx + 1]
                        if (has2) sum += input[iIdx + t2] * weight[wIdx + 2]
                        wIdx += 3
                        iIdx += inLen
                    }
                    out[outBase + ot] = if (sum > 0f) sum else 0f
                }
            }
        }

        // Precondition: im is zero-filled before calling fft256.
        private fun fft256(re: FloatArray, im: FloatArray) {
            for (i in 0 until FFT_SIZE) {
                val j = bitReverse[i]
                if (i < j) {
                    val tr = re[i]
                    re[i] = re[j]
                    re[j] = tr
                }
            }
            var size = 2
            while (size <= FFT_SIZE) {
                val half = size ushr 1
                val step = FFT_SIZE / size
                var i = 0
                while (i < FFT_SIZE) {
                    var k = 0
                    for (j in 0 until half) {
                        val wr = twiddleCos[k]
                        val wi = twiddleSin[k]
                        val uIdx = i + j
                        val vIdx = uIdx + half
                        val tr = wr * re[vIdx] - wi * im[vIdx]
                        val ti = wr * im[vIdx] + wi * re[vIdx]
                        re[vIdx] = re[uIdx] - tr
                        im[vIdx] = im[uIdx] - ti
                        re[uIdx] += tr
                        im[uIdx] += ti
                        k += step
                    }
                    i += size
                }
                size = size shl 1
            }
        }

        private fun sigmoid(x: Float): Float = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()
    }
}
