package chimahon.dictionary.ko.morph

/**
 * Hangul syllable arithmetic in terms of compatibility jamo (ㄱ, ㅏ, …), which is how the grammar
 * files and the phonology rules are written. A syllable is (initial, vowel, final); a missing final
 * is [NONE].
 */
internal object Hangul {
    const val NONE = '\u0000'

    private const val BASE = 0xAC00
    private const val LAST = 0xD7A3
    private const val INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    const val VOWELS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    const val FINALS = "\u0000ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"

    /** Final clusters and the two finals each is made of. */
    private val CLUSTERS: Map<Char, Pair<Char, Char>> = mapOf(
        'ㄳ' to ('ㄱ' to 'ㅅ'), 'ㄵ' to ('ㄴ' to 'ㅈ'), 'ㄶ' to ('ㄴ' to 'ㅎ'),
        'ㄺ' to ('ㄹ' to 'ㄱ'), 'ㄻ' to ('ㄹ' to 'ㅁ'), 'ㄼ' to ('ㄹ' to 'ㅂ'),
        'ㄽ' to ('ㄹ' to 'ㅅ'), 'ㄾ' to ('ㄹ' to 'ㅌ'), 'ㄿ' to ('ㄹ' to 'ㅍ'),
        'ㅀ' to ('ㄹ' to 'ㅎ'), 'ㅄ' to ('ㅂ' to 'ㅅ'),
    )
    private val CLUSTER_OF: Map<Pair<Char, Char>, Char> = CLUSTERS.entries.associate { (k, v) -> v to k }

    fun isSyllable(c: Char): Boolean = c.code in BASE..LAST
    fun isJamo(c: Char): Boolean = c.code in 0x3131..0x3163
    fun isVowelJamo(c: Char): Boolean = c in VOWELS
    fun isHangul(c: Char): Boolean = isSyllable(c) || isJamo(c)

    fun initial(c: Char): Char = INITIALS[(c.code - BASE) / (21 * 28)]
    fun vowel(c: Char): Char = VOWELS[(c.code - BASE) % (21 * 28) / 28]
    fun final(c: Char): Char = FINALS[(c.code - BASE) % 28]

    fun syllable(initial: Char, vowel: Char, final: Char = NONE): Char {
        val i = INITIALS.indexOf(initial)
        val v = VOWELS.indexOf(vowel)
        val f = FINALS.indexOf(final)
        require(i >= 0 && v >= 0 && f >= 0) { "not a syllable: $initial $vowel ${final.code}" }
        return (BASE + (i * 21 + v) * 28 + f).toChar()
    }

    fun hasFinal(c: Char): Boolean = isSyllable(c) && final(c) != NONE

    fun withFinal(c: Char, final: Char): Char = syllable(initial(c), vowel(c), final)
    fun withVowel(c: Char, vowel: Char): Char = syllable(initial(c), vowel, final(c))
    fun withoutFinal(c: Char): Char = syllable(initial(c), vowel(c), NONE)

    /**
     * Adds [coda] under [c]: onto an open syllable, or into a cluster (ㄹ + ㅁ → ㄻ as in 앎).
     * Returns null when the result is not a writable syllable.
     */
    fun addFinal(c: Char, coda: Char): Char? {
        val current = final(c)
        if (current == NONE) return if (coda in FINALS) withFinal(c, coda) else null
        val cluster = CLUSTER_OF[current to coda] ?: return null
        return withFinal(c, cluster)
    }

    /** The last component of a final: ㄼ → ㅂ, ㄹ → ㄹ. */
    fun finalTail(final: Char): Char = CLUSTERS[final]?.second ?: final

    /** Removes the last component of a final: ㄼ → ㄹ, ㅂ → none. */
    fun dropFinalTail(final: Char): Char = CLUSTERS[final]?.first ?: NONE

    fun endsWithVowel(text: String): Boolean {
        val c = text.lastOrNull() ?: return false
        return isSyllable(c) && final(c) == NONE
    }

    fun endsWithFinal(text: String, final: Char): Boolean {
        val c = text.lastOrNull() ?: return false
        return isSyllable(c) && final(c) == final
    }

    /** Yang vowels select 아 in vowel harmony. */
    fun isYang(vowel: Char): Boolean = vowel == 'ㅏ' || vowel == 'ㅗ' || vowel == 'ㅑ' || vowel == 'ㅘ' || vowel == 'ㅛ'

    /** True when every character of [text] is a precomposed Hangul syllable. */
    fun allSyllables(text: String): Boolean = text.isNotEmpty() && text.all(::isSyllable)

    /**
     * Composes conjoining jamo (U+1100 block) and stray compatibility jamo after a syllable into
     * precomposed syllables. Returns the composed text and, for every output char, the index of
     * the input char it started at, so matches can be mapped back.
     */
    fun compose(text: String): Pair<String, IntArray> {
        val out = StringBuilder()
        val map = ArrayList<Int>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val l = c.code - 0x1100
            if (l in 0 until 19 && i + 1 < text.length && (text[i + 1].code - 0x1161) in 0 until 21) {
                val v = text[i + 1].code - 0x1161
                var t = 0
                var consumed = 2
                if (i + 2 < text.length && (text[i + 2].code - 0x11A7) in 1 until 28) {
                    t = text[i + 2].code - 0x11A7
                    consumed = 3
                }
                out.append((BASE + (l * 21 + v) * 28 + t).toChar())
                map.add(i)
                i += consumed
                continue
            }
            // A compatibility final written after an open syllable (가ㄴ → 간): only when it cannot
            // start a new syllable, i.e. it is not followed by a vowel jamo.
            if (isJamo(c) && !isVowelJamo(c) && out.isNotEmpty() && isSyllable(out.last()) &&
                (i + 1 >= text.length || !isVowelJamo(text[i + 1]))
            ) {
                val joined = addFinal(out.last(), c)
                if (joined != null) {
                    out.setCharAt(out.length - 1, joined)
                    i++
                    continue
                }
            }
            out.append(c)
            map.add(i)
            i++
        }
        map.add(text.length)
        return out.toString() to map.toIntArray()
    }
}
