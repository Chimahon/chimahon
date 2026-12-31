package chimahon.dictionary.ko.morph

/** How well a reading stands against what the first word says by itself. */
internal enum class Standing { FAVORED, NORMAL, DOUBTFUL }

/**
 * Weighs readings by the first word alone. 비가 오는 can be 비가다 + -아/어/여 오다, but 비가 is
 * already 비 + 가, so the reading that needs the next word is doubtful and ranks by the first word.
 */
internal class FirstWord(private val text: String, private val parses: List<KoreanParse>, private val facts: LexicalFacts) {
    private val end = text.indexOf(' ').let { if (it < 0) text.length else it }
    private val whole = parses.filter { it.end == end && it.penalty == 0 }
    private val isHeadword = whole.any { it.exact }
    private val nouns = whole.filter { it.isNounWithParticles }

    /** [parse] with its [KoreanParse.standing], and with [KoreanParse.span] cut to the first word if that word speaks against it. */
    fun weigh(parse: KoreanParse): KoreanParse = when {
        isListedNoun(parse) -> parse.copy(standing = Standing.FAVORED)
        isOtherSpellingOfReu(parse) -> parse.copy(standing = Standing.DOUBTFUL)
        isDoubtful(parse) -> parse.copy(standing = Standing.DOUBTFUL, span = minOf(parse.span, end))
        else -> parse
    }

    /** 그는, 때도: a word of `[words before particles]` with only particles after it. */
    private fun isListedNoun(parse: KoreanParse): Boolean {
        if (parse.lemma !in facts.beforeParticles || !parse.isNounWithParticles) return false
        if (parse.parts.any { it.line?.particleCat !in LISTED_NOUN_PARTICLES }) return false
        // 땐 is 때 + ㄴ, but 전부터 is not 저 + ㄴ + 부터.
        if (parse.penalty > 0 && parse.parts.singleOrNull()?.line?.shortFor == null) return false
        // 그들은 is 그들 + 은.
        if (nouns.any { it.end == parse.end && it.lemma.length > parse.lemma.length }) return false
        // 나 + 가 is written 내가, so 나가 is 나가다.
        val particle = parse.parts.first().label
        return facts.forms.none { it.lemma == parse.lemma && it.patterns.first() == particle && !text.startsWith(it.surface) }
    }

    /** 불르다 in 불렀다, where 부르다 reads the same; and 드르다 in 들러, where 들르다 is the standard verb. */
    private fun isOtherSpellingOfReu(parse: KoreanParse): Boolean {
        if (parse.root != RootType.PREDICATE) return false
        val single = singleReu(parse.lemma)
        val standard: (String) -> Boolean = when {
            single == null -> { lemma -> lemma in facts.doubledReu && singleReu(lemma) == parse.lemma }
            parse.lemma in facts.doubledReu -> return false
            else -> { lemma -> lemma == single }
        }
        return parses.any {
            it.root == RootType.PREDICATE && it.end == parse.end && it.penalty <= parse.penalty && standard(it.lemma)
        }
    }

    /** The 르 verb that a stem in ㄹ르, ㄹ라 or ㄹ러 respells: 부르다 for 불르다. */
    private fun singleReu(lemma: String): String? {
        val stem = lemma.dropLast(1)
        if (stem.length < 2 || stem.last() !in "르라러") return null
        val before = stem[stem.length - 2]
        if (!Hangul.isSyllable(before) || Hangul.final(before) != 'ㄹ') return null
        return stem.dropLast(2) + Hangul.withoutFinal(before) + "르다"
    }

    private fun isDoubtful(parse: KoreanParse): Boolean {
        if (parse.exact || parse.end < end || ' ' in parse.lemma) return false
        val crossing = parse.parts.indexOfFirst { it.end > end }
        if (crossing < 0) return parse.parts.lastOrNull()?.let { isSilent(it) && isSubject(parse, it) } == true
        val link = parse.parts[crossing]
        val before = parse.parts.subList(0, crossing)
        return when {
            link.isBareVowel && (isListedAlone() || whole.any(::isListedNoun)) -> true
            isSilent(link) && isSubject(parse, link) -> true
            // 때도 있고: 때 + 도, not 때다. 떠도는 대기: 떠돌다 + -는, not 뜨다 + -아/어/여도는 대다.
            link.isBareVowel && link.inner.isNotEmpty() && (nouns.isNotEmpty() || isLongerVerb(parse)) -> true
            // 나는 한 번도: the topic, not -는 한.
            link.kind == Kind.CONN && whole.any { isListedNoun(it) && it.endsIn(ParticleCat.AUX) } -> true
            // 막걸리가 없다: a bound noun (-(으)ㄹ 리가 없다) is a word of its own.
            isGlued(link) && nouns.isNotEmpty() -> true
            // 얘기 시작해: not 얘 + -이- + -기 시작하다. An ending only the copula takes proves it (뭐라고 하다).
            before.any { it.isCopula && it.unwritten } && !link.needsCopula -> isHeadword || nouns.isNotEmpty()
            else -> isNonstandardFirstWord(parse, before)
        }
    }

    private fun isLongerVerb(parse: KoreanParse): Boolean =
        whole.any { it.root == RootType.PREDICATE && it.lemma.length > parse.lemma.length }

    private fun isListedAlone(): Boolean = isHeadword && text.substring(0, end) in facts.standAlone

    /** 보러 왔다: 보르다 reads 보러 only in a nonstandard form, 보다 + -(으)러 in the standard one. */
    private fun isNonstandardFirstWord(parse: KoreanParse, before: List<KoreanMorpheme>): Boolean {
        val own = parses.filter { it.end == end && it.lemma == parse.lemma && it.root == parse.root }
        val nonstandard = before.any { it.register != null } ||
            (own.isNotEmpty() && own.all { Flag.NONSTANDARD in it.flags })
        return nonstandard && whole.any { !it.exact && it.lemma != parse.lemma }
    }

    /**
     * [link] is an -아/어/여 with no letter of its own, on a word that is also noun + 이/가 or 을/를
     * (비가). A verb on another verb's -아/어/여 form (올라가다, 나가다) is no such accident.
     */
    private fun isSubject(parse: KoreanParse, link: KoreanMorpheme): Boolean =
        nouns.any { it.endsIn(ParticleCat.CASE) } && !(parse.parts.first() === link && isCompoundVerb())

    private fun isCompoundVerb(): Boolean = parses.any { p ->
        p.end == end - 1 && p.root == RootType.PREDICATE && p.parts.singleOrNull()?.isBareVowel == true
    }

    private fun isSilent(part: KoreanMorpheme): Boolean = part.isBareVowel && part.realized.substringBefore(' ').isEmpty()

    private fun isGlued(part: KoreanMorpheme): Boolean =
        (part.form ?: part.label).count { it == ' ' } > part.realized.count { it == ' ' }

    private fun KoreanParse.endsIn(category: ParticleCat): Boolean = parts.last().line?.particleCat == category

    private val KoreanParse.isNounWithParticles: Boolean
        get() = root == RootType.NOUN && parts.isNotEmpty() && parts.all { it.kind == Kind.PARTICLE }

    private val KoreanMorpheme.isBareVowel: Boolean
        get() {
            val piece = line?.variants?.first()?.head?.piece ?: return false
            return piece.lead == Lead.VOWEL && piece.body.isEmpty() && piece.jong == Hangul.NONE
        }

    private val KoreanMorpheme.needsCopula: Boolean
        get() = line != null && (line.copulaOnly || line.after?.contains("이다") == true)

    private companion object {
        val LISTED_NOUN_PARTICLES = setOf(ParticleCat.CASE, ParticleCat.AUX)
    }
}
