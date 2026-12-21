package desktop.epub

import android.content.Context
import android.util.Log
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Typeface
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Desktop host-font resolution for the native EPUB engine.
 *
 * Upstream `NativeReaderView.resolveFontPath()` only knows Android paths under
 * `/system/fonts/...` (and mishandles desktop `file:` URIs). The engine itself
 * needs a font FILE path it can hand to FreeType.
 *
 * Discovery uses the platform font manager through Skia (`FontMgr.default`:
 * DirectWrite on Windows, CoreText on macOS, fontconfig on Linux), so there are
 * no hardcoded OS font directories. The selected typeface's tables are
 * serialized into a standalone SFNT file (a valid single-face TTF/OTF) written
 * into the app cache; that file's path is what the engine receives.
 */
object HostFontProvider {
    private const val TAG = "HostFontProvider"

    private enum class Style { SERIF, SANS }

    private data class Choice(val style: Style, val cjk: Boolean) {
        val key: String get() = "${if (cjk) "cjk" else "latin"}-${style.name.lowercase()}"
    }

    private val lock = Any()
    private val resolved = HashMap<String, String>()

    /** Returns a font file path the native engine can open. */
    fun resolve(requestedPath: String): String {
        existingFilePath(requestedPath)?.let { return it }
        val choice = classify(requestedPath)
        synchronized(lock) {
            resolved[choice.key]?.let { cached ->
                if (File(cached).isFile) return cached
            }
            val typeface = runCatching { pickTypeface(FontMgr.default, choice) }.getOrNull()
                ?: return requestedPath
            val bytes = runCatching { buildSfnt(typeface) }.getOrNull()
            if (bytes == null || bytes.isEmpty()) return requestedPath
            val dir = File(cacheBaseDir(), "host-fonts").apply { mkdirs() }
            val safeFamily = typeface.familyName.replace(Regex("[^A-Za-z0-9]+"), "_")
            val out = File(dir, "host-${choice.key}-$safeFamily.ttf")
            val tmp = File(dir, out.name + ".tmp")
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Log.i(TAG, "resolved '${requestedPath}' -> ${choice.key} '${typeface.familyName}' (${bytes.size} B) at ${out.absolutePath}")
            resolved[choice.key] = out.absolutePath
            return out.absolutePath
        }
    }

    /**
     * Maps the upstream Android font path to a desktop style request.
     *
     * On desktop none of the `/system/fonts` candidates exist, so upstream
     * `resolveFontPath()` always returns the LAST entry of its candidate list:
     * "System Serif" -> the Roboto fallback, "System Sans-Serif" -> NotoSerifCJK.
     * Those two fallbacks are therefore treated as the user-facing choice they
     * stand for rather than the literal Android file name.
     */
    private fun classify(requestedPath: String): Choice {
        val name = requestedPath.replace('\\', '/').substringAfterLast('/').lowercase()
        // Default system serif/sans fallbacks must cover CJK + Latin so
        // Japanese/Chinese/Korean EPUBs do not render as tofu boxes.
        if (name == "roboto-regular.ttf") return Choice(Style.SERIF, cjk = true)
        if (name == "notoserifcjk-regular.ttc") return Choice(Style.SANS, cjk = true)
        val serif = name.contains("serif") && !name.contains("sans")
        return Choice(if (serif) Style.SERIF else Style.SANS, cjk = true)
    }

    private fun cacheBaseDir(): File {
        val context = runCatching { Injekt.get<Context>() }.getOrNull()
        if (context != null) {
            runCatching { return context.cacheDir }.onFailure { }
        }
        return File(System.getProperty("java.io.tmpdir"), "chimahon-host-fonts")
    }

    private fun existingFilePath(path: String): String? {
        val raw = path.trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("file:", ignoreCase = true)) {
            val fromUri = runCatching { File(URI(raw)) }.getOrNull()
            if (fromUri != null && fromUri.isFile) return fromUri.absolutePath
            // Tolerate malformed desktop forms such as file://C:/x or file:/C:/x.
            var p = raw.substringAfter("file:", "").removePrefix("//").removePrefix("/")
            if (p.length >= 2 && p[1] == ':') p = p.replace('/', File.separatorChar)
            val fromStrip = File(p)
            return if (fromStrip.isFile) fromStrip.absolutePath else null
        }
        val file = File(raw)
        return if (file.isFile) file.absolutePath else null
    }

    private fun pickTypeface(fm: FontMgr, choice: Choice): Typeface? {
        val normal = FontStyle.NORMAL
        if (choice.cjk) return pickCjkTypeface(fm, choice.style, normal)
        val candidates = when (choice.style) {
            Style.SERIF -> listOf(
                "Noto Serif", "Times New Roman", "Georgia", "Cambria",
                "Liberation Serif", "DejaVu Serif", "Source Serif Pro",
            )
            Style.SANS -> listOf(
                "Noto Sans", "Segoe UI", "Arial", "Calibri", "Roboto",
                "Liberation Sans", "DejaVu Sans", "Helvetica Neue",
            )
        }
        for (name in candidates) {
            val tf = runCatching { fm.matchFamilyStyle(name, normal) }.getOrNull() ?: continue
            if (covers(tf, 'A'.code)) return tf
        }
        return runCatching { fm.matchFamilyStyleCharacter(null, normal, null, 'A'.code) }.getOrNull()
    }

    private fun pickCjkTypeface(fm: FontMgr, style: Style, normal: FontStyle): Typeface? {
        val preferred = when (style) {
            Style.SERIF -> listOf(
                "Noto Serif CJK SC", "Noto Serif CJK TC", "Noto Serif CJK JP", "Noto Serif CJK KR",
                "Noto Serif CJK", "Source Han Serif SC", "Songti SC", "SimSun", "NSimSun",
                "Yu Mincho", "MS Mincho", "Batang",
            )
            Style.SANS -> listOf(
                "Noto Sans CJK SC", "Noto Sans CJK TC", "Noto Sans CJK JP", "Noto Sans CJK KR",
                "Noto Sans CJK", "Source Han Sans SC", "Malgun Gothic", "Microsoft YaHei",
                "Yu Gothic UI", "Meiryo", "MS Gothic", "SimHei", "DengXian", "Gulim",
            )
        }
        // Also pick up locale-specific CJK family names installed on this host
        // (e.g. "Noto Sans CJK KR", "Source Han Sans CN").
        val extra = ArrayList<String>()
        val count = runCatching { fm.familiesCount }.getOrDefault(0)
        for (i in 0 until count) {
            val name = runCatching { fm.getFamilyName(i) }.getOrNull() ?: continue
            if (name.contains("CJK", ignoreCase = true) || name.contains("Source Han", ignoreCase = true)) {
                extra.add(name)
            }
        }
        val names = LinkedHashSet<String>().apply {
            addAll(preferred)
            addAll(extra)
        }
        var best: Typeface? = null
        var bestScore = 0
        for (name in names) {
            val tf = runCatching { fm.matchFamilyStyle(name, normal) }.getOrNull() ?: continue
            val score = cjkScore(tf)
            if (score > bestScore) {
                bestScore = score
                best = tf
            }
        }
        if (best != null) return best
        return runCatching { fm.matchFamilyStyleCharacter(null, normal, null, 0x6F22) }.getOrNull()
    }

    private fun covers(tf: Typeface, codePoint: Int): Boolean =
        runCatching { tf.getUTF32Glyphs(intArrayOf(codePoint))[0].toInt() != 0 }.getOrDefault(false)

    /** Prefer a face that can render Han, Kana, Hangul and Latin. */
    private fun cjkScore(tf: Typeface): Int =
        runCatching {
            val glyphs = tf.getUTF32Glyphs(intArrayOf('A'.code, 0x6F22, 0x3042, 0xD55C))
            var score = 0
            if (glyphs[0].toInt() != 0) score += 1
            if (glyphs[1].toInt() != 0) score += 2
            if (glyphs[2].toInt() != 0) score += 2
            if (glyphs[3].toInt() != 0) score += 2
            score
        }.getOrDefault(0)

    // ---- SFNT reconstruction -------------------------------------------------

    private class Table(val tag: String, val tagValue: Long, val data: ByteArray)

    private fun tagValue(tag: String): Long {
        var v = 0L
        for (i in 0 until 4) {
            val c = if (i < tag.length) tag[i].code else ' '.code
            v = (v shl 8) or (c and 0xFF).toLong()
        }
        return v
    }

    private fun containsTag(tags: List<String>, tag: String) = tags.any { it == tag }

    private fun buildSfnt(tf: Typeface): ByteArray {
        val allTags = tf.tableTags
        val tables = ArrayList<Table>()
        for (tag in allTags) {
            if (tag.length != 4) continue
            val size = tf.getTableSize(tag)
            if (size <= 0) continue
            val d: Data = tf.getTableData(tag) ?: continue
            val bytes = d.bytes
            if (bytes.isEmpty()) continue
            tables.add(Table(tag, tagValue(tag), bytes))
        }
        if (tables.isEmpty()) return ByteArray(0)
        tables.sortBy { it.tagValue }
        val n = tables.size
        val headIdx = tables.indexOfFirst { it.tag == "head" }
        if (headIdx >= 0 && tables[headIdx].data.size >= 12) {
            // checkSumAdjustment must be zero while table checksums are computed.
            tables[headIdx].data[8] = 0
            tables[headIdx].data[9] = 0
            tables[headIdx].data[10] = 0
            tables[headIdx].data[11] = 0
        }
        val headerSize = 12 + 16 * n
        var offset = (headerSize + 3) and 3.inv()
        val offsets = IntArray(n)
        var total = offset
        for (i in 0 until n) {
            offsets[i] = total
            total += (tables[i].data.size + 3) and 3.inv()
        }
        val out = ByteArray(total)
        val version = when {
            containsTag(allTags.toList(), "glyf") || containsTag(allTags.toList(), "loca") -> 0x00010000L
            containsTag(allTags.toList(), "CFF ") || containsTag(allTags.toList(), "CFF2") -> 0x4F54544FL
            else -> 0x00010000L
        }
        putU32(out, 0, version)
        putU16(out, 4, n)
        var es = 0
        while ((1 shl (es + 1)) <= n) es++
        val sr = (1 shl es) * 16
        putU16(out, 6, sr)
        putU16(out, 8, es)
        putU16(out, 10, n * 16 - sr)
        for (i in 0 until n) {
            val t = tables[i]
            val rec = 12 + 16 * i
            putU32(out, rec, t.tagValue)
            putU32(out, rec + 4, tableChecksum(t.data))
            putU32(out, rec + 8, offsets[i].toLong())
            putU32(out, rec + 12, t.data.size.toLong())
            System.arraycopy(t.data, 0, out, offsets[i], t.data.size)
        }
        if (headIdx >= 0 && tables[headIdx].data.size >= 12) {
            val sum = checksum(out, 0, out.size)
            val adj = (0xB1B0AFBAL - sum) and 0xFFFFFFFFL
            putU32(out, offsets[headIdx] + 8, adj)
        }
        return out
    }

    private fun tableChecksum(data: ByteArray): Long = checksum(data, 0, data.size)

    private fun checksum(data: ByteArray, off: Int, len: Int): Long {
        var sum = 0L
        var i = off
        val end = off + len
        while (i < end) {
            var word = 0L
            for (k in 0 until 4) {
                word = (word shl 8) or if (i + k < end) (data[i + k].toInt() and 0xFF).toLong() else 0L
            }
            sum = (sum + word) and 0xFFFFFFFFL
            i += 4
        }
        return sum
    }

    private fun putU16(b: ByteArray, o: Int, v: Int) {
        b[o] = (v ushr 8).toByte()
        b[o + 1] = v.toByte()
    }

    private fun putU32(b: ByteArray, o: Int, v: Long) {
        b[o] = (v ushr 24).toByte()
        b[o + 1] = (v ushr 16).toByte()
        b[o + 2] = (v ushr 8).toByte()
        b[o + 3] = v.toByte()
    }
}
