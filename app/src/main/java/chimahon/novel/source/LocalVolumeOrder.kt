package chimahon.novel.source

/**
 * Structured natural ordering for local EPUB volume filenames.
 *
 * Uses a typed [Comparable] key instead of delimiter-joined strings so
 * numeric prefixes, multi-number ranges, unnumbered prologues, and Japanese
 * part markers (`上/中/下`, `前編/後編`) sort deterministically without ASCII
 * delimiter collisions or substring misfires (e.g. `中国`, `地下`, `Extraordinary`).
 */
object LocalVolumeOrder {

    private val EPUB_EXT_REGEX = Regex("""\.epub$""", RegexOption.IGNORE_CASE)
    private val NUMBER_REGEX = Regex("""\d+(?:\.\d+)?""")

    // Boundary-anchored so ordinary words like "Extraordinary" never match.
    private val PROLOGUE_REGEX = Regex(
        """(?<![a-z])(prologue|prelude)(?![a-z])|プロローグ|序章|序巻""",
        RegexOption.IGNORE_CASE,
    )
    private val EXTRA_REGEX = Regex(
        """(?<![a-z])(extra|extras|bonus|special|side[\s._-]*story|afterword|ex|ss)(?![a-z])|番外|特典|外伝|短編集|あとがき""",
        RegexOption.IGNORE_CASE,
    )

    // Anchored to word/punctuation/digit boundaries so words like "中国" or "地下" do not match.
    private val KANJI_PART_REGEX = Regex(
        """(?:^|[\s._\-\[\(（【・第\d])(上|中|下)(?:巻|編)?(?:$|[\s._\-\]\)）】・])""",
    )
    private val HEN_PART_REGEX = Regex("""(前編|中編|後編)""")

    data class VolumeSortKey(
        val bucket: Int,
        val hasNumbers: Boolean,
        val numbers: List<Double>,
        val kanjiPart: Int,
        val normalizedName: String,
    ) : Comparable<VolumeSortKey> {
        override fun compareTo(other: VolumeSortKey): Int {
            if (bucket != other.bucket) return bucket.compareTo(other.bucket)
            // Within the main bucket, numbered volumes sort before unnumbered ones.
            if (hasNumbers != other.hasNumbers) return if (hasNumbers) -1 else 1

            val commonLen = minOf(numbers.size, other.numbers.size)
            for (i in 0 until commonLen) {
                val cmp = numbers[i].compareTo(other.numbers[i])
                if (cmp != 0) return cmp
            }
            // Shorter numeric prefix sorts first ("Volume 1" before "Volume 1 - 2").
            if (numbers.size != other.numbers.size) {
                return numbers.size.compareTo(other.numbers.size)
            }
            if (kanjiPart != other.kanjiPart) return kanjiPart.compareTo(other.kanjiPart)
            return normalizedName.compareTo(other.normalizedName)
        }
    }

    fun stripEpubExtension(filename: String): String {
        return filename.replace(EPUB_EXT_REGEX, "")
    }

    fun sortKey(filename: String): VolumeSortKey {
        val base = stripEpubExtension(filename).trim()
        val lower = base.lowercase()
        val parsedNumbers = NUMBER_REGEX.findAll(base)
            .mapNotNull { it.value.toDoubleOrNull() }
            .toList()

        val isExtra = EXTRA_REGEX.containsMatchIn(base)
        val isPrologue = !isExtra && parsedNumbers.isEmpty() && PROLOGUE_REGEX.containsMatchIn(base)
        val bucket = when {
            isPrologue -> 0
            isExtra -> 2
            else -> 1
        }

        val kanjiPart = HEN_PART_REGEX.find(base)?.groupValues?.getOrNull(1)?.let { part ->
            when (part) {
                "前編" -> 1
                "中編" -> 2
                "後編" -> 3
                else -> 0
            }
        } ?: KANJI_PART_REGEX.find(base)?.groupValues?.getOrNull(1)?.let { part ->
            when (part) {
                "上" -> 1
                "中" -> 2
                "下" -> 3
                else -> 0
            }
        } ?: 0

        return VolumeSortKey(
            bucket = bucket,
            hasNumbers = parsedNumbers.isNotEmpty(),
            numbers = parsedNumbers,
            kanjiPart = kanjiPart,
            normalizedName = lower,
        )
    }

    val comparator: Comparator<String> = compareBy(::sortKey)
}
