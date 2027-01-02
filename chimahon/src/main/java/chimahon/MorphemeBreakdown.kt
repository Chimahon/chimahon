package chimahon

/**
 * How a morphological analyzer read a looked-up word: its dictionary form and the morphemes after
 * it, each in the analyzer's learner notation (Korean: `먹다 + -아/어/여 버리다 + -았/었/였- + -(스)ㅂ니다`).
 * Every text in it comes from the language's analyzer; the card only lays it out.
 */
data class MorphemeBreakdown(
    /** The dictionary form; empty when the text starts with an ending. */
    val lemma: String,
    val parts: List<MorphemePart>,
    /** Why this reading ranks lower (colloquial, derived, …); empty when standard. */
    val tags: List<MorphemeTag>,
    /** Other readings of the same text with the same lemma, best first. */
    val alternatives: List<MorphemeAlternative> = emptyList(),
    /** The text with its contractions undone (Korean 간대도 → 간다고 해도); null when nothing contracted. */
    val fullForm: String? = null,
) {
    /**
     * The parts of [alternative] written like a part of this reading that is something else (Korean
     * -게: "so that" or a command). The forms alone would show the two readings as the same line.
     */
    fun sameFormOtherPart(alternative: MorphemeAlternative): List<MorphemePart> = alternative.parts.filter { other ->
        val written = parts.filter { it.form == other.form }
        written.isNotEmpty() && written.none { it.kind == other.kind && it.pattern == other.pattern }
    }
}

/** Another reading of the same text. */
data class MorphemeAlternative(
    val parts: List<MorphemePart>,
    val tags: List<MorphemeTag>,
)

/**
 * A label on a reading, such as "colloquial". [category] is the dictionary tag category whose
 * colour it takes (`style`, `archaism`, `dialect`), or null for a plain tag.
 */
data class MorphemeTag(
    val label: String,
    val category: String? = null,
)

/** One morpheme or construction of a breakdown. */
data class MorphemePart(
    /** The pattern in the analyzer's notation: `-(으)시-`, `-아/어/여요`, `이/가`. */
    val pattern: String,
    /** The allomorph the word used, in the same notation: `-었-` for `-았/었/였-`, `가` for `이/가`. */
    val form: String = pattern,
    /** What it is: "pre-final ending", "particle", "construction", … */
    val kind: String,
    val gloss: String,
    /** More about the part, shown after its kind: a register, or why it has no letters in the word. */
    val notes: List<String> = emptyList(),
    /** The part has no letters in the word (Korean: the copula after a vowel); its form is shown muted. */
    val unwritten: Boolean = false,
    /** A headword in the installed dictionaries for this part, if any. */
    val lookup: String? = null,
    /** Morphemes written inside this one (Korean: a particle inside a construction, 잊어만 가다). */
    val inner: List<MorphemePart> = emptyList(),
)
