package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE

// The marks a pattern is written with. Everything else in it is read as it is written.
//
//   아/어/여, 았/었/였   vowel harmony, and 하 → 여: -아/어/여서
//   (으)                 으 after a consonant other than ㄹ: -(으)면
//   (스)                 스 after a consonant: -(스)ㅂ니다
//   ㄴ ㄹ ㅁ ㅂ          at the start: the final consonant of the syllable before: -(으)ㄹ까, -ㅂ시오
//   (ㄴ/는)              는 or ㄴ for a present verb (먹는다, 간다), else nothing (좋다): -(ㄴ/는)다
//   (는), (느)           는 or 느 for a present verb, else nothing: -(는)군
//   (느/으)              느 for a present verb, else (으): -(느/으)냐
//   (으)ㄴ/는            는 for a present verb, else (으)ㄴ: -(으)ㄴ/는데
//   (이)                 이 after a consonant: (이)나
//   X/Y                  a particle, X after a consonant and Y after a vowel: 이/가; vowelFirst swaps them: 와/과
//   a space              may be left out, and may hold particles: -(으)ㄹ 수 있다 is also 갈수있다 and 갈 수도 있다
//   ~                    such a space where the standard spelling has none: -는 척~하다 is shown as -는 척하다
//   …다                  at the end of a construction: it inflects like that word: -고 싶다
//   …(이)다              at the end of a construction: it inflects like 이다: -고 난리(이)다
//
// A present verb has no -었-, -겠-, -더- or -리- before the ending, but (으)ㄴ/는 and (느/으) take 는 and 느 after -었- and -겠-
// too (먹었는데). 있다 and 없다 count as verbs here, except for (ㄴ/는).

/** What stands first in a pattern and depends on the word before it. */
internal enum class Marker(
    /** The pre-finals after which the 는 / 느 form is used too: 먹었는데, 먹겠느냐. */
    val neunAfter: Set<String> = emptySet(),
) {
    NONE,
    NEUN_N,
    NEUN,
    NEU,
    NEU_EU(neunAfter = setOf(었, 겠)),
    EU_N_NEUN(neunAfter = setOf(었, 겠)),
    I,
    PAIR,
}

/** The first piece of a pattern: the ending that attaches to what comes before. */
internal data class Head(
    val marker: Marker,
    val piece: Piece,
    /** For [Marker.PAIR]: the form after a consonant and after a vowel. */
    val pair: Pair<String, String>? = null,
)

/** One step of a pattern after its head. */
internal sealed interface Segment {
    /** A space that may be dropped, with licensed particles before it, or `~`. */
    data object Junction : Segment

    /** A fixed word: the bound noun 수, 거, the second half of 말락. */
    data class Literal(val text: String) : Segment

    /** The predicate a construction ends in; the word inflects from here like that predicate. */
    data class Pred(val lemma: String) : Segment {
        val stem: String get() = lemma.dropLast(1)
    }

    /** A construction that ends in the copula: `-고 난리(이)다`. */
    data object Copula : Segment
}

/** One way to spell an ending. */
internal data class Variant(
    /** The pattern the breakdown shows: for a colloquial form or a misspelling, the ending's own. */
    val label: String,
    val register: Register?,
    val head: Head,
    val rest: List<Segment>,
    /** How this spelling differs from the label: `꺼 for 거`. */
    val spelling: String? = null,
) {
    /** The label as the breakdown shows it (`~` joins words). */
    val display: String = label.replace("~", "")

    /** The first syllable of each fixed word: with no 수 in the text there is no -(으)ㄹ 수 있다. */
    val fixedWords: List<Char> = rest.mapNotNull { (it as? Segment.Literal)?.text?.firstOrNull(Hangul::isSyllable) }.distinct()
}

internal class GrammarException(message: String) : RuntimeException(message)

/** Every spelling of an ending, [pattern] first. */
internal fun variants(
    kind: Kind,
    pattern: String,
    otherForms: Set<String> = emptySet(),
    colloquialForms: Set<String> = emptySet(),
    misspellings: Set<String> = emptySet(),
): List<Variant> {
    val forms = listOf(pattern) + otherForms + colloquialForms + misspellings
    forms.firstOrNull { form -> forms.count { it == form } > 1 }?.let { throw GrammarException("$pattern: $it is given twice") }
    fun noted(form: String, register: Register) =
        variant(kind, form).copy(label = pattern, register = register, spelling = difference(pattern, form))
    return (listOf(pattern) + otherForms).map { variant(kind, it) } +
        colloquialForms.map { noted(it, Register.COLLOQUIAL) } +
        misspellings.map { noted(it, Register.NONSTANDARD) }
}

/** What [form] changes in [pattern], for the breakdown's note: `께 for 게`, `땜에 for 때문에`. */
private fun difference(pattern: String, form: String): String {
    val (old, new) = pattern.split('-', ' ').zip(form.split('-', ' ')).firstOrNull { (a, b) -> a != b } ?: return "$form for $pattern"
    // A word that gets longer or shorter is shown whole (거들랑 for 거든), any other from where it differs.
    val whole = old.length != new.length && Hangul.allSyllables(old) && Hangul.allSyllables(new)
    val at = if (whole) 0 else minOf(old.commonPrefixWith(new).length, old.length - 1, new.length - 1)
    // An added ㄹ takes only its own syllable along: ㄹ려 for 려.
    if (Hangul.isJamo(new[at])) return "${new.drop(at).take(2)} for ${old[at]}"
    fun rest(word: String) = word.drop(at).takeWhile(Hangul::isSyllable)
    return "${rest(new)} for ${rest(old)}"
}

private fun variant(kind: Kind, pattern: String): Variant {
    fun fail(why: String): Nothing = throw GrammarException("$pattern: $why")
    val words = pattern.split(' ', '~')
    if (words.any { it.isEmpty() }) fail("two spaces in a row, or one at the end")

    fun checked(word: String) = word.also { if (!Hangul.allSyllables(it)) fail("`$it` is not a word") }
    val first = when (kind) {
        Kind.PARTICLE, Kind.QUOTE, Kind.PHRASE -> words.first()
        Kind.PREFINAL -> words.first().also {
            if (it.length < 3 || !it.startsWith("-") || !it.endsWith("-")) fail("a pre-final starts and ends with -")
        }.removeSurrounding("-")
        else -> words.first().also { if (!it.startsWith("-")) fail("an ending starts with -") }.removePrefix("-")
    }
    val rest = words.drop(1).flatMapIndexed { i, word ->
        val noun = word.removeSuffix("(이)다")
        listOf(Segment.Junction) + when {
            noun != word -> listOf(Segment.Literal(checked(noun)), Segment.Copula)
            kind == Kind.PHRASE && i == words.size - 2 && word.endsWith("다") -> listOf(Segment.Pred(checked(word)))
            kind == Kind.CONS && i == words.size - 2 -> {
                if (!word.endsWith("다")) fail("a construction ends in a predicate or (이)다")
                listOf(Segment.Pred(checked(word)))
            }
            else -> listOf(Segment.Literal(checked(word)))
        }
    }
    if (kind == Kind.PHRASE && rest.isEmpty()) fail("a particle phrase has a word after the particle: 에 대하다")
    if (kind == Kind.CONS && rest.isEmpty()) fail("a construction has a space or ~ before its predicate: -아/어/여~지다")
    val head = if (kind == Kind.DERIV) Head(Marker.NONE, Piece(Lead.PLAIN, checked(first))) else readHead(first, kind, ::fail)
    return Variant(pattern, null, head, rest)
}

private val MARKERS = listOf(
    "(으)ㄴ/는" to Marker.EU_N_NEUN,
    "(ㄴ/는)" to Marker.NEUN_N,
    "(느/으)" to Marker.NEU_EU,
    "(는)" to Marker.NEUN,
    "(느)" to Marker.NEU,
    "(이)" to Marker.I,
)

/** Reads the ending that attaches to what comes before. */
private fun readHead(text: String, kind: Kind, fail: (String) -> Nothing): Head {
    /** What follows [mark]: plain letters, and at least one of them unless [optional]. */
    fun after(mark: String, optional: Boolean = false): String {
        val body = text.removePrefix(mark)
        if (body.isEmpty() && !optional) fail(if (mark.isEmpty()) "there is no ending" else "nothing follows $mark")
        body.firstOrNull { !Hangul.isSyllable(it) && !Hangul.isJamo(it) }?.let { fail("`$it` does not belong in `$body`") }
        return body
    }
    fun plain(lead: Lead, body: String) = Head(Marker.NONE, Piece(lead, body))
    for ((mark, marker) in MARKERS) if (text.startsWith(mark)) return Head(marker, Piece(Lead.PLAIN, after(mark)))
    return when {
        text.startsWith("았었/었었/였었") -> Head(Marker.NONE, Piece(Lead.VOWEL, "었" + after("았었/었었/였었", optional = true), 'ㅆ'))
        text.startsWith("았/었/였") -> Head(Marker.NONE, Piece(Lead.VOWEL, after("았/었/였", optional = true), 'ㅆ'))
        text.startsWith("아/어/여") -> Head(Marker.NONE, Piece(Lead.VOWEL, after("아/어/여", optional = true), NONE))
        text.startsWith("(스)ㅂ") -> plain(Lead.SEU, after("(스)"))
        text.startsWith("(으)") -> plain(Lead.EPEN, after("(으)"))
        (kind == Kind.PARTICLE || kind == Kind.PHRASE) && text.count { it == '/' } == 1 -> {
            val (consonant, vowel) = text.split('/')
            if (!Hangul.allSyllables(consonant) || !Hangul.allSyllables(vowel)) fail("a pair is two words: 이/가")
            Head(Marker.PAIR, Piece(Lead.PLAIN, consonant), consonant to vowel)
        }
        else -> after("").let { plain(if (Hangul.isJamo(it[0])) Lead.CODA else Lead.PLAIN, it) }
    }
}
