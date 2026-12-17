package desktop.extension

/**
 * Minimal Android binary-XML (AXML) manifest reader: extracts the package
 * name and `<meta-data>` name/value string pairs that the extension loaders
 * parse from the synthesized text manifest (see ApkConverter). Returns null
 * on any structural inconsistency (bounds-checked throughout).
 */
object BinaryManifestParser {

    data class Parsed(
        val pkg: String?,
        val metaData: Map<String, String>,
    )

    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val UTF8_FLAG = 0x00000100
    private const val NO_INDEX = -1

    fun parse(bytes: ByteArray): Parsed? = try {
        if (bytes.size < 8) null else parseInner(bytes)
    } catch (t: Throwable) {
        null
    }

    private fun parseInner(bytes: ByteArray): Parsed? {
        fun u16(off: Int): Int =
            (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)
        fun u32(off: Int): Int =
            (bytes[off].toInt() and 0xFF) or
                ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                ((bytes[off + 2].toInt() and 0xFF) shl 16) or
                ((bytes[off + 3].toInt() and 0xFF) shl 24)

        // File header: ResTable_header(type=0x00080003, headerSize=8, size).
        if (u32(0) != 0x00080003) return null
        val fileSize = u32(4).takeIf { it in 8..bytes.size } ?: bytes.size

        var strings: List<String> = emptyList()
        var pkg: String? = null
        val metaData = LinkedHashMap<String, String>()

        fun str(index: Int): String? = strings.getOrNull(index)

        var off = 8
        while (off + 8 <= fileSize) {
            val type = u16(off)
            val chunkSize = u32(off + 4)
            if (chunkSize < 8 || off + chunkSize > bytes.size) break
            when (type) {
                CHUNK_STRING_POOL -> strings = parseStringPool(off, chunkSize, bytes, ::u16, ::u32)
                CHUNK_START_ELEMENT -> {
                    // header(8) + lineNumber(4) + comment(4) + ns(4) + name(4)
                    val name = str(u32(off + 20)) ?: run { off += chunkSize; continue }
                    val attrStart = u16(off + 24)
                    val attrSize = u16(off + 26).takeIf { it > 0 } ?: 20
                    val attrCount = u16(off + 28)
                    val attrsBase = off + 16 + attrStart
                    val attrs = HashMap<String, String>()
                    for (i in 0 until attrCount) {
                        val a = attrsBase + i * attrSize
                        if (a + 20 > off + chunkSize) break
                        val attrName = str(u32(a + 4)) ?: continue
                        val rawValue = u32(a + 8)
                        val dataType = bytes[a + 15].toInt() and 0xFF
                        val data = u32(a + 16)
                        val value = when {
                            rawValue != NO_INDEX -> str(rawValue)
                            dataType == 0x03 -> str(data) // TYPE_STRING
                            else -> null
                        }
                        if (value != null) attrs[attrName] = value
                    }
                    when (name) {
                        "manifest" -> attrs["package"]?.let { pkg = it }
                        "meta-data" -> {
                            val key = attrs["name"]
                            val value = attrs["value"]
                            if (key != null && value != null) metaData[key] = value
                        }
                    }
                }
            }
            off += chunkSize
        }
        return Parsed(pkg, metaData)
    }

    private fun parseStringPool(
        chunkOff: Int,
        chunkSize: Int,
        bytes: ByteArray,
        u16: (Int) -> Int,
        u32: (Int) -> Int,
    ): List<String> {
        val count = u32(chunkOff + 8)
        if (count < 0 || count > 1_000_000) return emptyList()
        val flags = u32(chunkOff + 16)
        val stringsStart = u32(chunkOff + 20)
        val offsetsBase = chunkOff + 28
        val isUtf8 = flags and UTF8_FLAG != 0
        val result = ArrayList<String>(count)
        for (i in 0 until count) {
            val rel = u32(offsetsBase + i * 4)
            val at = chunkOff + stringsStart + rel
            if (at < 0 || at >= chunkOff + chunkSize) {
                result += ""
                continue
            }
            result += if (isUtf8) readUtf8String(bytes, at) else readUtf16String(bytes, at, u16)
        }
        return result
    }

    private fun readUtf8String(bytes: ByteArray, at: Int): String {
        fun len8(p: Int): Pair<Int, Int> {
            val b0 = bytes[p].toInt() and 0xFF
            return if (b0 and 0x80 != 0) {
                val b1 = bytes[p + 1].toInt() and 0xFF
                ((b0 and 0x7F) shl 8) or b1 to 2
            } else b0 to 1
        }
        var p = at
        p += len8(p).second // utf8 byte length (skip; char length follows)
        val (charLen, lenBytes) = len8(p)
        p += lenBytes
        if (p + charLen > bytes.size) return ""
        return String(bytes, p, charLen, Charsets.UTF_8)
    }

    private fun readUtf16String(bytes: ByteArray, at: Int, u16: (Int) -> Int): String {
        var len = u16(at)
        var p = at + 2
        if (len and 0x8000 != 0) {
            len = ((len and 0x7FFF) shl 16) or u16(p)
            p += 2
        }
        if (p + len * 2 > bytes.size) return ""
        val sb = StringBuilder(len)
        for (i in 0 until len) sb.append((u16(p + i * 2)).toChar())
        return sb.toString()
    }
}
