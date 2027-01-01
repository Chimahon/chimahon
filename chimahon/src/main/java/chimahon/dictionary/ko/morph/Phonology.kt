package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE

/**
 * How a stem (or the morpheme that currently ends a word) joins with what follows.
 *
 * Irregular families are rules here; which lemma belongs to which family is data
 * ([StemClasses]). [PLAIN] is any ending or pre-final (they always take 어), [COPULA] is the
 * copula 이 after a noun, and [FUSED_HA] is a quotative whose 하 has fused into it (간다 + 해도 → 간대도).
 * [NO] is 놓다's colloquial stem 노- (논다, 노니).
 */
internal enum class StemClass {
    REGULAR, D, S, B_WU, B_O, REU, REO, H, H_AE, IREO, PU, NOH, NO, HA, DEFECTIVE, COPULA, PLAIN, NOUN, FUSED_HA,
}

/** Spelling registers; each costs a ranking penalty and is labelled in the breakdown. */
internal enum class Register(val penalty: Int, val label: String) {
    COLLOQUIAL(2, "colloquial"),
    NORTH(2, "North Korean / colloquial"),
    ARCHAIC(3, "archaic"),
    NONSTANDARD(4, "nonstandard spelling"),
}

/** What a piece of an ending begins with, which decides how it attaches. */
internal enum class Lead {
    /** Starts with a full syllable: 고, 지, 다가. */
    PLAIN,

    /** 아/어/여 (with an optional final, as in 았/었/였). */
    VOWEL,

    /** (으) before a syllable or a final: -(으)면, -(으)ㄹ까. */
    EPEN,

    /** (스) before ㅂ: -(스)ㅂ니다. */
    SEU,

    /** A bare final that attaches only under an open syllable: -ㅂ시오 after -시-. */
    CODA,
}

/**
 * One concrete, realizable piece of an ending. [body] is what follows the lead; for [Lead.EPEN],
 * [Lead.SEU] and [Lead.CODA] it may begin with a final jamo (ㄴ ㄹ ㅁ ㅂ) that attaches as 받침.
 * [jong] is the final carried by a [Lead.VOWEL] syllable (ㅆ in 았/었/였).
 */
internal data class Piece(val lead: Lead, val body: String, val jong: Char = NONE) {
    /** The unfused written form, used in fusion notes: 어요, 었, 으면. */
    val written: String = when (lead) {
        Lead.VOWEL -> Hangul.syllable('ㅇ', 'ㅓ', jong) + body
        else -> body
    }

    /** A syllable that appears verbatim near the join wherever the piece attaches; used to skip hopeless joins. */
    val anchor: Char? = run {
        val first = body.firstOrNull() ?: return@run null
        if (Hangul.isSyllable(first)) first else body.getOrNull(1)?.takeIf(Hangul::isSyllable)
    }
}

/** The surface after one join, with its register and an optional fusion note (시+어요 → 세요). */
internal data class Joined(
    val text: String,
    val register: Register? = null,
    val note: String? = null,
    val unwritten: Boolean = false,
    /** The stem's 하 contracted into the ending (생각지, 흔치): the index cannot see the stem. */
    val haContracted: Boolean = false,
)

/** The open end of a word: realized text so far and how its last morpheme joins. */
internal data class Host(
    val text: String,
    val cls: StemClass,
    /** Vowel-harmony override for ㅡ stems (손쓰- takes 어 from 쓰다). */
    val yang: Boolean? = null,
    /** The final 시 is honorific: the pre-final -(으)시- or a stem such as 계시-. */
    val honSi: Boolean = false,
    /** A ㅣ-final copula-like stem (이, 아니): 이+에요 → 예요, 아니+야 → 아냐. */
    val copLike: Boolean = false,
) {
    val last: Char get() = text.last()
}

/**
 * Forward sound changes. This is the only place that knows them; analysis proposes a chain and
 * keeps it only when [join] reproduces the input exactly.
 */
internal object Phonology {

    fun join(host: Host, piece: Piece): List<Joined> {
        if (host.text.isEmpty()) return standalone(piece).map(::Joined)
        val raw = when (host.cls) {
            StemClass.COPULA -> joinCopula(host, piece)
            StemClass.FUSED_HA -> joinFusedHa(host, piece)
            StemClass.NOUN -> joinNoun(host, piece)
            else -> joinStem(host, piece)
        }
        return raw.distinctBy { it.text }
    }

    /**
     * Whether [host] as written ends in a consonant other than ㄹ, so that the verb-present marker
     * is 는 rather than ㄴ: 먹는다, 갖는다, 듣는다, but 간다, 안다 (알다).
     */
    fun takesNeun(host: Host): Boolean {
        val last = host.text.lastOrNull() ?: return false
        return Hangul.isSyllable(last) && Hangul.final(last) != NONE && Hangul.final(last) != 'ㄹ'
    }

    /**
     * The allomorph [piece] takes after [host], as a learner names it before any sound change:
     * 었 in 아름다웠다 (not 았), 여 in 해도, 으면 in 먹으면, 습니다 in 먹습니다, ㄴ데 in 하던데.
     * [register] picks the 여 spelling (되여) where the join chose it.
     */
    fun allomorph(host: Host, piece: Piece, register: Register? = null): String {
        val t = host.text
        val last = t.lastOrNull()
        val syllable = last != null && Hangul.isSyllable(last)
        val fin = if (syllable) Hangul.final(last) else NONE
        return when (piece.lead) {
            Lead.PLAIN, Lead.CODA -> piece.body
            Lead.SEU -> if (!syllable || fin == NONE || fin == 'ㄹ') piece.body else "습" + piece.body.drop(1)
            Lead.EPEN -> {
                // The stem as the dictionary spells it decides, before its irregular change:
                // 춥다 takes -으면 (추우면), 하얗다 -은 (하얀), 알다 -면 (알면).
                val consonant = syllable && fin != NONE && fin != 'ㄹ'
                if (!consonant) {
                    piece.body
                } else {
                    val first = piece.body.first()
                    if (Hangul.isJamo(first)) Hangul.syllable('ㅇ', 'ㅡ', first) + piece.body.drop(1) else "으" + piece.body
                }
            }
            Lead.VOWEL -> va(if (syllable) vowelOf(host, register) else 'ㅓ', piece.jong) + piece.body
        }
    }

    /** Which of 아/어/여 a vowel ending takes after [host] (the vowel before any merging). */
    private fun vowelOf(host: Host, register: Register?): Char {
        val last = host.last
        val head = host.text.dropLast(1)
        fun yangBefore(): Boolean = host.yang ?: head.lastOrNull()?.takeIf(Hangul::isSyllable)?.let { Hangul.isYang(Hangul.vowel(it)) } ?: false
        return when {
            register == Register.NORTH -> 'ㅕ'
            host.cls == StemClass.FUSED_HA -> 'ㅕ'
            host.cls == StemClass.HA && last == '하' -> 'ㅕ'
            host.honSi && last == '시' -> 'ㅓ'
            host.cls == StemClass.PLAIN || host.cls == StemClass.COPULA -> 'ㅓ'
            host.cls == StemClass.B_WU || host.cls == StemClass.REO -> 'ㅓ'
            host.cls == StemClass.REU -> if (yangBefore()) 'ㅏ' else 'ㅓ'
            Hangul.final(last) == NONE && Hangul.vowel(last) == 'ㅡ' -> if (yangBefore()) 'ㅏ' else 'ㅓ'
            else -> harmony(host)
        }
    }

    /** The ways a piece may be written with nothing before it (a query that starts with an ending). */
    private fun standalone(piece: Piece): List<String> {
        val jamo = piece.body.firstOrNull()?.takeIf(Hangul::isJamo)
        return when (piece.lead) {
            Lead.VOWEL -> "ㅓㅏㅕ".map { Hangul.syllable('ㅇ', it, piece.jong) + piece.body }
            // 으면 and 면, 을까. 은 and 을 alone are particles.
            Lead.EPEN -> when {
                jamo == null -> listOf(piece.body, "으" + piece.body)
                piece.body.length > 1 -> listOf(Hangul.syllable('ㅇ', 'ㅡ', jamo) + piece.body.drop(1))
                else -> emptyList()
            }
            Lead.SEU -> listOf("습" + piece.body.drop(1))
            else -> listOf(piece.body)
        }
    }

    // ---- nouns (particles attach) ---------------------------------------------------------------

    /** Particles never trigger stem rules: 서울 + 보다 stays 서울보다, and ㄹ takes 로 without 으. */
    private fun joinNoun(host: Host, piece: Piece): List<Joined> {
        val t = host.text
        val last = host.last
        val syllable = Hangul.isSyllable(last)
        val open = syllable && (Hangul.final(last) == NONE || Hangul.final(last) == 'ㄹ')
        return when (piece.lead) {
            Lead.PLAIN -> listOf(Joined(t + piece.body))
            Lead.EPEN -> when {
                Hangul.isJamo(piece.body.first()) -> emptyList()
                !syllable -> listOf(Joined(t + "으" + piece.body), Joined(t + piece.body))
                open -> listOf(Joined(t + piece.body))
                else -> listOf(Joined(t + "으" + piece.body))
            }
            Lead.CODA -> if (syllable && Hangul.final(last) == NONE) {
                listOfNotNull(Hangul.addFinal(last, piece.body.first())?.let { Joined(t.dropLast(1) + it + piece.body.drop(1)) })
            } else {
                emptyList()
            }
            else -> emptyList()
        }
    }

    // ---- stems and plain morphemes ------------------------------------------------------------

    private fun joinStem(host: Host, piece: Piece): List<Joined> {
        val last = host.last
        if (!Hangul.isSyllable(last)) {
            // A non-Hangul host (a number or a Latin word): only particles attach, as after a consonant.
            return when (piece.lead) {
                Lead.PLAIN -> listOf(Joined(host.text + piece.body))
                Lead.EPEN -> if (Hangul.isJamo(piece.body.first())) emptyList() else listOf(Joined(host.text + "으" + piece.body), Joined(host.text + piece.body))
                else -> emptyList()
            }
        }
        if (host.cls == StemClass.NO) return no(host, piece)
        return when (piece.lead) {
            Lead.PLAIN -> plain(host, piece.body)
            Lead.EPEN -> epenthetic(host, piece.body)
            Lead.SEU -> seu(host, piece.body)
            Lead.CODA -> coda(host, piece.body)
            Lead.VOWEL -> vowel(host, piece)
        }
    }

    /**
     * 놓다's colloquial stem 노-, where 놓 lost its ㅎ (놓는다 → 논다): only before ㄴ (논다, 노는,
     * 노네) and before a (으) ending written as a syllable (노니, 노라). Never 노고, 노자 or 놀.
     */
    private fun no(host: Host, piece: Piece): List<Joined> {
        val first = piece.body.firstOrNull() ?: return emptyList()
        val regular = host.copy(cls = StemClass.REGULAR)
        return when (piece.lead) {
            Lead.PLAIN -> if (Hangul.isSyllable(first) && Hangul.initial(first) == 'ㄴ') plain(regular, piece.body) else emptyList()
            Lead.EPEN -> if (Hangul.isSyllable(first)) epenthetic(regular, piece.body) else emptyList()
            Lead.CODA -> if (first == 'ㄴ') epenthetic(regular, piece.body) else emptyList()
            else -> emptyList()
        }
    }

    private fun plain(host: Host, body: String): List<Joined> {
        val t = host.text
        val last = host.last
        val fin = Hangul.final(last)
        val out = ArrayList<Joined>(3)
        val first = body.first()
        val firstInitial = if (Hangul.isSyllable(first)) Hangul.initial(first) else first

        if (fin == 'ㄹ' && (firstInitial == 'ㄴ' || firstInitial == 'ㅅ' || firstInitial == 'ㅂ' || first == '오')) {
            // ㄹ drops before ㄴ ㅅ ㅂ and 오: 알 + 니 → 아니, 알 + 네 → 아네.
            out += Joined(t.dropLast(1) + Hangul.withoutFinal(last) + body)
        } else {
            out += Joined(t + body)
        }

        if ((host.cls == StemClass.H || host.cls == StemClass.H_AE) && first == '네') {
            // ㅎ may also drop before -네: 빨갛네 / 빨가네.
            out += Joined(t.dropLast(1) + Hangul.withoutFinal(last) + body)
        }

        if (host.cls == StemClass.HA && t.length >= 2 && last == '하' && firstInitial in "ㄱㄷㅈ") {
            // 하 contraction (맞춤법 §40): after a voiceless final 하 drops (생각하건대 → 생각건대,
            // 깨끗하지 → 깨끗지); otherwise its ㅎ aspirates the ending (흔하지 → 흔치, 간편하게 → 간편케).
            val before = t[t.length - 2]
            if (Hangul.isSyllable(before)) {
                val beforeFinal = Hangul.finalTail(Hangul.final(before))
                val contracted = if (beforeFinal in "ㄱㄷㅂㅅ") {
                    t.dropLast(1) + body
                } else {
                    t.dropLast(1) + aspirate(first) + body.drop(1)
                }
                out += Joined(contracted, haContracted = true)
            }
        }

        if (host.copLike && Hangul.final(last) == NONE && Hangul.vowel(last) == 'ㅣ') {
            // 이+에요 → 예요, 아니+에요 → 아녜요, 이+야 → 야, 아니+야 → 아냐.
            val fused = when (first) {
                '에' -> 'ㅖ'
                '야' -> 'ㅑ'
                else -> null
            }
            if (fused != null) {
                out += Joined(t.dropLast(1) + Hangul.withVowel(last, fused) + body.drop(1), note = "${last}+${first} → ${Hangul.withVowel(last, fused)}")
            }
            // 아니예요, 학생이예요: 예요 written where 에요 belongs.
            if (first == '에') out += Joined(t + '예' + body.drop(1), Register.NONSTANDARD)
        }
        return out
    }

    private fun aspirate(c: Char): Char {
        if (!Hangul.isSyllable(c)) return c
        val aspirated = when (Hangul.initial(c)) {
            'ㄱ' -> 'ㅋ'
            'ㄷ' -> 'ㅌ'
            'ㅈ' -> 'ㅊ'
            else -> return c
        }
        return Hangul.syllable(aspirated, Hangul.vowel(c), Hangul.final(c))
    }

    /**
     * The stem as it stands before a (으) or vowel ending, after irregular changes:
     * returns the text and whether it now ends in a consonant that needs 으.
     */
    private data class Base(val text: String, val consonantFinal: Boolean, val dropsL: Boolean = false)

    private fun epentheticBase(host: Host): Base? {
        val t = host.text
        val last = host.last
        val head = t.dropLast(1)
        val fin = Hangul.final(last)
        return when (host.cls) {
            StemClass.D -> Base(head + Hangul.withFinal(last, 'ㄹ'), consonantFinal = true)
            StemClass.S -> Base(head + Hangul.withoutFinal(last), consonantFinal = true)
            StemClass.B_WU, StemClass.B_O -> {
                val kept = Hangul.dropFinalTail(fin)
                Base(head + Hangul.withFinal(last, kept) + "우", consonantFinal = false)
            }
            StemClass.H, StemClass.H_AE -> Base(head + Hangul.withoutFinal(last), consonantFinal = false)
            // 머물면, 서둘면: an ㄹ stem keeps its consonant endings; 갖으면 is no word.
            StemClass.DEFECTIVE -> if (fin == 'ㄹ') Base(t, false, dropsL = true) else null
            else -> when (fin) {
                NONE -> Base(t, consonantFinal = false)
                'ㄹ' -> Base(t, consonantFinal = false, dropsL = true)
                else -> Base(t, consonantFinal = true)
            }
        }
    }

    private fun epenthetic(host: Host, body: String): List<Joined> {
        val base = epentheticBase(host) ?: return emptyList()
        val t = base.text
        val first = body.first()
        val startsWithFinal = Hangul.isJamo(first)
        if (base.consonantFinal) {
            return listOf(
                Joined(
                    if (startsWithFinal) t + Hangul.syllable('ㅇ', 'ㅡ', first) + body.drop(1) else t + "으" + body,
                ),
            )
        }
        val last = t.last()
        if (base.dropsL) {
            if (startsWithFinal) {
                // 알 + ㄴ → 안, 알 + ㄹ까 → 알까, 알 + ㅂ시다 → 압시다, but 알 + ㅁ → 앎.
                val joined = if (first == 'ㅁ') Hangul.addFinal(last, 'ㅁ') else Hangul.withFinal(last, first)
                return listOfNotNull(joined?.let { Joined(t.dropLast(1) + it + body.drop(1)) })
            }
            val initial = Hangul.initial(first)
            val dropped = initial == 'ㄴ' || initial == 'ㅅ' || initial == 'ㅂ' || first == '오'
            return listOf(Joined(if (dropped) t.dropLast(1) + Hangul.withoutFinal(last) + body else t + body))
        }
        if (startsWithFinal) {
            val joined = Hangul.addFinal(last, first) ?: return emptyList()
            return listOf(Joined(t.dropLast(1) + joined + body.drop(1)))
        }
        return listOf(Joined(t + body))
    }

    private fun coda(host: Host, body: String): List<Joined> {
        val base = epentheticBase(host) ?: return emptyList()
        if (base.consonantFinal) return emptyList()
        return epenthetic(host, body)
    }

    private fun seu(host: Host, body: String): List<Joined> {
        val t = host.text
        val last = host.last
        val fin = Hangul.final(last)
        val rest = body.drop(1)
        return when {
            // An open syllable takes ㅂ as its final, and so does an ㄹ stem, dropping its ㄹ (압니다).
            fin == NONE || fin == 'ㄹ' -> listOf(Joined(t.dropLast(1) + Hangul.withFinal(last, 'ㅂ') + rest))
            else -> listOf(Joined(t + "습" + rest))
        }
    }

    // ---- vowel endings ------------------------------------------------------------------------

    private fun va(vowel: Char, jong: Char): Char = Hangul.syllable('ㅇ', vowel, jong)

    private fun vowel(host: Host, piece: Piece): List<Joined> {
        val t = host.text
        val last = host.last
        val head = t.dropLast(1)
        val jong = piece.jong
        val rest = piece.body
        val v = Hangul.vowel(last)
        val fin = Hangul.final(last)
        val out = ArrayList<Joined>(4)
        fun unfused(vowel: Char, register: Register? = null) {
            out += Joined(t + va(vowel, jong) + rest, register)
        }
        fun fused(syllable: Char, register: Register? = null) {
            out += Joined(head + syllable + rest, register)
        }

        // Honorific 시 (the pre-final -(으)시- or a stem such as 계시-): 셔, 셨, and 세요 before 요.
        // Checked before PLAIN because the pre-final is itself a PLAIN host.
        if (host.honSi && last == '시') {
            unfused('ㅓ')
            fused(Hangul.syllable('ㅅ', 'ㅕ', jong))
            if (jong == NONE && rest == "요") out += Joined(head + "세요", note = "시+어요 → 세요")
            unfused('ㅕ', Register.NORTH)
            return out
        }

        if (host.cls == StemClass.PLAIN) {
            // After an ending or pre-final the vowel ending is always 어: 갔어, 하겠어.
            if (fin != NONE) unfused('ㅓ') else openVowel(host, piece, out, yang = false)
            return out
        }

        when (host.cls) {
            StemClass.DEFECTIVE -> Unit
            StemClass.HA -> if (last == '하') {
                unfused('ㅕ')
                fused(Hangul.syllable('ㅎ', 'ㅐ', jong))
            } else {
                regularVowel(host, piece, out)
            }
            StemClass.D -> {
                val base = head + Hangul.withFinal(last, 'ㄹ')
                out += Joined(base + va(harmony(host), jong) + rest)
            }
            StemClass.S -> {
                // ㅅ drops but still blocks contraction: 나아, 지어, 부어.
                out += Joined(head + Hangul.withoutFinal(last) + va(harmony(host), jong) + rest)
            }
            StemClass.B_WU, StemClass.B_O -> {
                val kept = Hangul.dropFinalTail(fin)
                val joined = if (host.cls == StemClass.B_O) va('ㅘ', jong) else va('ㅝ', jong)
                out += Joined(head + Hangul.withFinal(last, kept) + joined + rest)
            }
            StemClass.H -> {
                // 빨개, 하얘, 누레, 허예; ㅐ and ㅔ (ㅒ and ㅖ) are often confused.
                val (changed, confused) = when (v) {
                    'ㅏ' -> 'ㅐ' to 'ㅔ'
                    'ㅑ' -> 'ㅒ' to 'ㅖ'
                    'ㅓ' -> 'ㅔ' to 'ㅐ'
                    'ㅕ' -> 'ㅖ' to 'ㅒ'
                    else -> return out
                }
                fused(Hangul.syllable(Hangul.initial(last), changed, jong))
                fused(Hangul.syllable(Hangul.initial(last), confused, jong), Register.NONSTANDARD)
            }
            StemClass.H_AE -> {
                fused(Hangul.syllable(Hangul.initial(last), 'ㅐ', jong))
                fused(Hangul.syllable(Hangul.initial(last), 'ㅔ', jong), Register.NONSTANDARD)
            }
            StemClass.IREO -> fused(Hangul.syllable(Hangul.initial(last), 'ㅐ', jong))
            StemClass.PU -> fused(Hangul.syllable(Hangul.initial(last), 'ㅓ', jong))
            StemClass.NOH -> {
                out += Joined(t + va('ㅏ', jong) + rest)
                fused(Hangul.syllable(Hangul.initial(last), 'ㅘ', jong))
            }
            StemClass.REU -> {
                if (head.isNotEmpty() && Hangul.isSyllable(head.last())) {
                    val prev = head.last()
                    val withL = Hangul.addFinal(prev, 'ㄹ')
                    if (withL != null) {
                        val yang = host.yang ?: Hangul.isYang(Hangul.vowel(prev))
                        out += Joined(head.dropLast(1) + withL + Hangul.syllable('ㄹ', if (yang) 'ㅏ' else 'ㅓ', jong) + rest)
                    }
                }
            }
            StemClass.REO -> out += Joined(t + Hangul.syllable('ㄹ', 'ㅓ', jong) + rest)
            else -> regularVowel(host, piece, out)
        }
        return out
    }

    private fun harmony(host: Host): Char = if (host.yang ?: Hangul.isYang(Hangul.vowel(host.last))) 'ㅏ' else 'ㅓ'

    private fun regularVowel(host: Host, piece: Piece, out: MutableList<Joined>) {
        if (Hangul.final(host.last) != NONE) {
            out += Joined(host.text + va(harmony(host), piece.jong) + piece.body)
        } else {
            openVowel(host, piece, out, yang = null)
        }
    }

    /** A vowel ending after an open syllable: merging, contraction, ㅡ deletion and the 여 spelling. */
    private fun openVowel(host: Host, piece: Piece, out: MutableList<Joined>, yang: Boolean?) {
        val t = host.text
        val last = host.last
        val head = t.dropLast(1)
        val jong = piece.jong
        val rest = piece.body
        val initial = Hangul.initial(last)
        val v = Hangul.vowel(last)
        fun unfused(vowel: Char, register: Register? = null) {
            out += Joined(t + va(vowel, jong) + rest, register)
        }
        fun fused(vowel: Char, register: Register? = null) {
            out += Joined(head + Hangul.syllable(initial, vowel, jong) + rest, register)
        }
        when (v) {
            // Two identical vowels always merge: 가 + 아 → 가, 서 + 어 → 서, 켜 + 어 → 켜.
            'ㅏ', 'ㅓ', 'ㅕ' -> fused(v)
            'ㅐ', 'ㅔ' -> {
                unfused('ㅓ')
                fused(v)
                unfused('ㅕ', Register.NORTH)
            }
            'ㅗ' -> {
                // 오 + 아 must contract (와, never 오아); 보 + 아 may (보아 / 봐).
                if (last != '오') unfused('ㅏ')
                fused('ㅘ')
            }
            'ㅜ' -> {
                unfused('ㅓ')
                fused('ㅝ')
            }
            'ㅚ' -> {
                unfused('ㅓ')
                fused('ㅙ')
                unfused('ㅕ', Register.NORTH)
                // 되요, 됬다: ㅚ written for ㅙ.
                fused('ㅚ', Register.NONSTANDARD)
            }
            'ㅣ' -> {
                unfused('ㅓ')
                fused('ㅕ')
                unfused('ㅕ', Register.NORTH)
            }
            'ㅞ' -> {
                // 꿰어 / 꿰 (꿰서), like 메어 / 메.
                unfused('ㅓ')
                fused('ㅞ')
                unfused('ㅕ', Register.NORTH)
            }
            'ㅟ' -> {
                unfused('ㅓ')
                unfused('ㅕ', Register.NORTH)
            }
            'ㅡ' -> {
                // ㅡ deletes; harmony comes from the syllable before (or from the head of a compound).
                val y = yang ?: host.yang ?: head.lastOrNull()?.takeIf(Hangul::isSyllable)?.let { Hangul.isYang(Hangul.vowel(it)) } ?: false
                fused(if (y) 'ㅏ' else 'ㅓ')
            }
            else -> unfused(if (yang ?: Hangul.isYang(v)) 'ㅏ' else 'ㅓ')
        }
    }

    // ---- the copula ---------------------------------------------------------------------------

    /**
     * The copula 이 after a noun: always written after a consonant; after a vowel it may fuse
     * (의사여서, 의사였다, 의사예요) or be left unwritten (의사다, 의사라서; colloquially 의산데).
     */
    private fun joinCopula(host: Host, piece: Piece): List<Joined> {
        val noun = host.text.dropLast(1)
        val inner = joinStem(Host("이", StemClass.REGULAR, copLike = true), piece)
        val nounLast = noun.lastOrNull()
        val afterVowel = nounLast != null && Hangul.isSyllable(nounLast) && !Hangul.hasFinal(nounLast)
        val out = ArrayList<Joined>()
        for (r in inner) {
            val first = r.text[0]
            val unfused = Hangul.isSyllable(first) && Hangul.initial(first) == 'ㅇ' && Hangul.vowel(first) == 'ㅣ'
            if (!afterVowel) {
                if (unfused) out += Joined(noun + r.text, r.register)
                continue
            }
            if (!unfused) {
                out += Joined(noun + r.text, r.register, note = "이+${piece.written} → ${r.text.take(piece.written.length)}")
                continue
            }
            val second = r.text.getOrNull(1)
            val full = when (second) {
                '에', '야' -> Register.NONSTANDARD
                else -> r.register
            }
            out += Joined(noun + r.text, full)
            if (Hangul.final(first) == NONE) {
                if (second != null && Hangul.isSyllable(second) && (Hangul.initial(second) != 'ㅇ' || second == '야' || second == '요')) {
                    out += Joined(noun + r.text.substring(1), r.register, unwritten = true)
                } else if (second == '에' && r.register == null) {
                    // 사과에요 for 사과예요.
                    out += Joined(noun + r.text.substring(1), Register.NONSTANDARD, unwritten = true)
                }
            } else {
                val joined = Hangul.addFinal(nounLast, Hangul.final(first))
                if (joined != null) {
                    out += Joined(noun.dropLast(1) + joined + r.text.substring(1), Register.COLLOQUIAL, unwritten = true)
                }
            }
        }
        return out
    }

    // ---- fused quotative 하 -------------------------------------------------------------------

    /**
     * A quotative whose 고 dropped and whose 하 fuses into the syllable before it:
     * before a vowel ending 해 fronts that vowel (다→대, 냐→냬, 라→래, 자→재, 려 unchanged);
     * otherwise the 하 syllable disappears and its final moves left (간다 + 한다 → 간단다).
     */
    private fun joinFusedHa(host: Host, piece: Piece): List<Joined> {
        val t = host.text
        val last = host.last
        if (!Hangul.isSyllable(last) || Hangul.final(last) != NONE) return emptyList()
        if (piece.lead == Lead.VOWEL) {
            val fronted = when (val v = Hangul.vowel(last)) {
                'ㅏ' -> 'ㅐ'
                'ㅑ' -> 'ㅒ'
                'ㅕ' -> 'ㅕ'
                else -> v
            }
            return listOf(Joined(t.dropLast(1) + Hangul.syllable(Hangul.initial(last), fronted, piece.jong) + piece.body))
        }
        val inner = joinStem(Host("하", StemClass.HA), piece)
        return inner.mapNotNull { r ->
            val ha = r.text.firstOrNull() ?: return@mapNotNull null
            if (Hangul.initial(ha) != 'ㅎ' || Hangul.vowel(ha) != 'ㅏ') return@mapNotNull null
            val moved = Hangul.final(ha)
            val joined = if (moved == NONE) last else Hangul.addFinal(last, moved) ?: return@mapNotNull null
            Joined(t.dropLast(1) + joined + r.text.substring(1), r.register)
        }
    }
}
