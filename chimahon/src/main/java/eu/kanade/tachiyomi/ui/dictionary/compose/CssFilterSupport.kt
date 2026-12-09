package eu.kanade.tachiyomi.ui.dictionary.compose

import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class CssFilterOp(val name: String, val value: Float)

internal object CssFilterSupport {
    private val filterRegex = Regex("""([a-zA-Z-]+)\(\s*([^)]+?)\s*\)""")

    internal fun parse(spec: String?): List<CssFilterOp> {
        if (spec.isNullOrBlank()) return emptyList()
        val ops = ArrayList<CssFilterOp>()
        for (match in filterRegex.findAll(spec)) {
            val name = match.groupValues[1].lowercase()
            val raw = match.groupValues[2].trim().lowercase()
            val value = when (name) {
                "hue-rotate" -> parseAngleDegrees(raw)
                "invert", "sepia", "saturate", "brightness", "contrast", "grayscale", "opacity" -> parseNumberOrPercent(raw)
                else -> null
            } ?: continue
            ops.add(CssFilterOp(name, value))
        }
        return ops
    }

    private fun parseNumberOrPercent(raw: String): Float? {
        return if (raw.endsWith("%")) {
            raw.dropLast(1).trim().toFloatOrNull()?.div(100f)
        } else {
            raw.toFloatOrNull()
        }
    }

    private fun parseAngleDegrees(raw: String): Float? {
        return when {
            raw.endsWith("deg") -> raw.dropLast(3).trim().toFloatOrNull()
            raw.endsWith("rad") -> raw.dropLast(3).trim().toFloatOrNull()?.let { (it * 180.0 / PI).toFloat() }
            raw.endsWith("grad") -> raw.dropLast(4).trim().toFloatOrNull()?.times(0.9f)
            raw.endsWith("turn") -> raw.dropLast(4).trim().toFloatOrNull()?.times(360f)
            else -> raw.toFloatOrNull()
        }
    }

    /** W3C Filter Effects 1.0 4x5 Android ColorMatrix (translation column in 0..255). */
    internal fun matrixFor(op: CssFilterOp): FloatArray {
        return when (op.name) {
            "invert" -> {
                val p = op.value.coerceIn(0f, 1f)
                val s = 1f - 2f * p
                val t = 255f * p
                floatArrayOf(
                    s, 0f, 0f, 0f, t,
                    0f, s, 0f, 0f, t,
                    0f, 0f, s, 0f, t,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "sepia" -> {
                val p = op.value.coerceIn(0f, 1f)
                val a = 1f - p
                floatArrayOf(
                    0.393f + 0.607f * a, 0.769f - 0.769f * a, 0.189f - 0.189f * a, 0f, 0f,
                    0.349f - 0.349f * a, 0.686f + 0.314f * a, 0.168f - 0.168f * a, 0f, 0f,
                    0.272f - 0.272f * a, 0.534f - 0.534f * a, 0.131f + 0.869f * a, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "grayscale" -> {
                val p = op.value.coerceIn(0f, 1f)
                val a = 1f - p
                floatArrayOf(
                    0.2126f + 0.7874f * a, 0.7152f - 0.7152f * a, 0.0722f - 0.0722f * a, 0f, 0f,
                    0.2126f - 0.2126f * a, 0.7152f + 0.2848f * a, 0.0722f - 0.0722f * a, 0f, 0f,
                    0.2126f - 0.2126f * a, 0.7152f - 0.7152f * a, 0.0722f + 0.9278f * a, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "saturate" -> {
                val s = op.value.coerceAtLeast(0f)
                floatArrayOf(
                    0.213f + 0.787f * s, 0.715f - 0.715f * s, 0.072f - 0.072f * s, 0f, 0f,
                    0.213f - 0.213f * s, 0.715f + 0.285f * s, 0.072f - 0.072f * s, 0f, 0f,
                    0.213f - 0.213f * s, 0.715f - 0.715f * s, 0.072f + 0.928f * s, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "hue-rotate" -> {
                val rad = op.value * (PI / 180.0)
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                floatArrayOf(
                    0.213f + c * 0.787f - s * 0.213f, 0.715f - c * 0.715f - s * 0.715f, 0.072f - c * 0.072f + s * 0.928f, 0f, 0f,
                    0.213f - c * 0.213f + s * 0.143f, 0.715f + c * 0.285f + s * 0.140f, 0.072f - c * 0.072f - s * 0.283f, 0f, 0f,
                    0.213f - c * 0.213f - s * 0.787f, 0.715f - c * 0.715f + s * 0.715f, 0.072f + c * 0.928f + s * 0.072f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "brightness" -> {
                val b = op.value.coerceAtLeast(0f)
                floatArrayOf(
                    b, 0f, 0f, 0f, 0f,
                    0f, b, 0f, 0f, 0f,
                    0f, 0f, b, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "contrast" -> {
                val c = op.value.coerceAtLeast(0f)
                val t = 127.5f * (1f - c)
                floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
            "opacity" -> {
                val a = op.value.coerceIn(0f, 1f)
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, a, 0f,
                )
            }
            else -> identityMatrix()
        }
    }

    /** Evaluates an RGB triplet (each in 0..255) through the filter chain with per-step [0, 255] clamping. */
    internal fun evaluateClamped(ops: List<CssFilterOp>, r: Float, g: Float, b: Float, a: Float = 255f): FloatArray {
        var cr = r
        var cg = g
        var cb = b
        var ca = a
        for (op in ops) {
            val m = matrixFor(op)
            val nr = (m[0] * cr + m[1] * cg + m[2] * cb + m[3] * ca + m[4]).coerceIn(0f, 255f)
            val ng = (m[5] * cr + m[6] * cg + m[7] * cb + m[8] * ca + m[9]).coerceIn(0f, 255f)
            val nb = (m[10] * cr + m[11] * cg + m[12] * cb + m[13] * ca + m[14]).coerceIn(0f, 255f)
            val na = (m[15] * cr + m[16] * cg + m[17] * cb + m[18] * ca + m[19]).coerceIn(0f, 255f)
            cr = nr
            cg = ng
            cb = nb
            ca = na
        }
        return floatArrayOf(cr, cg, cb, ca)
    }

    /**
     * Fallback single ColorMatrix for API < 31 (where chained RenderEffect is unavailable).
     * For single-step filters this is exact; for multi-step monochrome recoloring chains
     * (e.g. invert+sepia+saturate), it maps black and white endpoints using exact per-step clamping.
     */
    internal fun fallbackMatrix(ops: List<CssFilterOp>): FloatArray {
        if (ops.isEmpty()) return identityMatrix()
        if (ops.size == 1) return matrixFor(ops[0])
        val hasHighGain = ops.any { (it.name == "saturate" || it.name == "contrast") && it.value > 1.5f }
        if (hasHighGain) {
            val black = evaluateClamped(ops, 0f, 0f, 0f, 255f)
            val white = evaluateClamped(ops, 255f, 255f, 255f, 255f)
            val sr = (white[0] - black[0]) / 255f
            val sg = (white[1] - black[1]) / 255f
            val sb = (white[2] - black[2]) / 255f
            val sa = black[3] / 255f
            return floatArrayOf(
                sr, 0f, 0f, 0f, black[0],
                0f, sg, 0f, 0f, black[1],
                0f, 0f, sb, 0f, black[2],
                0f, 0f, 0f, sa, 0f,
            )
        }
        var acc = identityMatrix()
        for (op in ops) acc = concatMatrix(matrixFor(op), acc)
        return acc
    }

    internal fun colorFilterForApiBelow31(spec: String?): ColorFilter? {
        val ops = parse(spec)
        if (ops.isEmpty()) return null
        return ColorFilter.colorMatrix(ColorMatrix(fallbackMatrix(ops)))
    }

    internal fun applyToModifier(modifier: Modifier, spec: String?): Modifier {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return modifier
        val ops = parse(spec)
        if (ops.isEmpty()) return modifier
        var chain: AndroidRenderEffect? = null
        for (op in ops) {
            val step = AndroidRenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrixFor(op)))
            chain = if (chain == null) step else AndroidRenderEffect.createChainEffect(step, chain)
        }
        val composeEffect = chain?.asComposeRenderEffect() ?: return modifier
        return modifier.graphicsLayer { renderEffect = composeEffect }
    }

    private fun identityMatrix(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    private fun concatMatrix(outer: FloatArray, inner: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (r in 0 until 4) {
            for (c in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) sum += outer[r * 5 + k] * inner[k * 5 + c]
                out[r * 5 + c] = sum
            }
            var t = outer[r * 5 + 4]
            for (k in 0 until 4) t += outer[r * 5 + k] * inner[k * 5 + 4]
            out[r * 5 + 4] = t
        }
        return out
    }
}
