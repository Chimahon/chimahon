package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE

/**
 * Proposes the stems a surface word may start with. It is built by running [Phonology.join]
 * forward over every stem-final syllable shape, class and kind of ending, and recording what the
 * stem's last syllable became: 나 (나아, ㅅ) → 낫, 누 (누워, ㅂ) → 눕, 라 (몰라, 르) → 르 with ㄹ
 * taken back from the syllable before, 세 (계세요, honorific 시) → 시. Nothing here is written by
 * hand, so a new sound rule in [Phonology] is found automatically.
 *
 * Proposals over-generate; the analyzer keeps a stem only if the dictionary has its lemma and a
 * full forward realization reproduces the input.
 */
internal object InverseIndex {

    /** The stem's last syllable, given the surface syllable at the same position. */
    data class Inverse(
        val vowel: Char,
        val final: Char,
        /** A final the syllable before gained in the surface (모르 + 아 → 몰라). */
        val penultGained: Char = NONE,
    )

    private val probePieces = listOf(
        Piece(Lead.VOWEL, ""),
        Piece(Lead.VOWEL, "", 'ㅆ'),
        Piece(Lead.VOWEL, "요"),
        Piece(Lead.EPEN, "면"),
        Piece(Lead.EPEN, "ㄴ"),
        Piece(Lead.EPEN, "ㄹ"),
        Piece(Lead.EPEN, "ㅁ"),
        Piece(Lead.EPEN, "ㅂ니다"),
        Piece(Lead.EPEN, "니"),
        Piece(Lead.EPEN, "시"),
        Piece(Lead.EPEN, "오"),
        Piece(Lead.SEU, "ㅂ니다"),
        Piece(Lead.CODA, "ㄴ"),
        Piece(Lead.PLAIN, "고"),
        Piece(Lead.PLAIN, "는"),
        Piece(Lead.PLAIN, "네"),
        Piece(Lead.PLAIN, "니"),
        Piece(Lead.PLAIN, "세"),
        Piece(Lead.PLAIN, "에요"),
        Piece(Lead.PLAIN, "야"),
    )

    /** Keyed by surface (vowel, final). */
    private val index: Map<Int, Set<Inverse>> by lazy { build() }

    private fun key(vowel: Char, final: Char): Int = vowel.code * 65536 + final.code

    private fun build(): Map<Int, Set<Inverse>> {
        val out = HashMap<Int, MutableSet<Inverse>>()
        val probes = ArrayList<Host>()
        for (vowel in Hangul.VOWELS) {
            for (final in Hangul.FINALS) {
                for (prev in listOf("가", "거")) {
                    val stem = prev + Hangul.syllable('ㄱ', vowel, final)
                    for (option in StemClasses.candidates(stem)) probes += Host(stem, option.cls, option.yang)
                }
            }
        }
        // Classes that depend on the exact syllable.
        for (prev in listOf("가", "거")) {
            for (last in listOf("르", "하", "푸", "오", "놓")) {
                val stem = prev + last
                for (option in StemClasses.candidates(stem)) probes += Host(stem, option.cls, option.yang)
            }
            probes += Host(prev + "시", StemClass.REGULAR, honSi = true)
            probes += Host(prev + "르", StemClass.REO)
            probes += Host(prev + "러", StemClass.IREO)
        }
        probes += Host("이", StemClass.REGULAR, copLike = true)
        probes += Host("아니", StemClass.REGULAR, copLike = true)
        for (host in probes) {
            val i = host.text.length - 1
            val stemLast = host.text[i]
            for (piece in probePieces) {
                for (joined in Phonology.join(host, piece)) {
                    if (joined.note == Phonology.HA_CONTRACTED) continue
                    val surface = joined.text.getOrNull(i) ?: continue
                    if (!Hangul.isSyllable(surface) || Hangul.initial(surface) != Hangul.initial(stemLast)) continue
                    val gained = if (i > 0 && joined.text[i - 1] != host.text[i - 1]) Hangul.final(joined.text[i - 1]) else NONE
                    out.getOrPut(key(Hangul.vowel(surface), Hangul.final(surface))) { HashSet() } +=
                        Inverse(Hangul.vowel(stemLast), Hangul.final(stemLast), gained)
                }
            }
        }
        return out
    }

    /**
     * Candidate stems whose last syllable is realized at [q][end] - 1, longest context first.
     * Each is the stem text (without 다).
     */
    fun stemsEndingAt(q: String, end: Int): List<String> {
        val surface = q.getOrNull(end - 1) ?: return emptyList()
        if (!Hangul.isSyllable(surface)) return emptyList()
        val inverses = index[key(Hangul.vowel(surface), Hangul.final(surface))] ?: return emptyList()
        val out = LinkedHashSet<String>()
        val prefix = q.substring(0, end - 1)
        for (inv in inverses) {
            val head = if (inv.penultGained != NONE) {
                val prev = prefix.lastOrNull() ?: continue
                if (!Hangul.isSyllable(prev) || Hangul.final(prev) != inv.penultGained) continue
                prefix.dropLast(1) + Hangul.withoutFinal(prev)
            } else {
                prefix
            }
            out += head + Hangul.syllable(Hangul.initial(surface), inv.vowel, inv.final)
        }
        return out.toList()
    }
}
