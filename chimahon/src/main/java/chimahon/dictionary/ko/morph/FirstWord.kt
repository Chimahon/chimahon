package chimahon.dictionary.ko.morph

/** How well a reading stands against what the first word says by itself. */
internal enum class Standing { PREFERRED, FAVORED, NORMAL, DOUBTFUL }

/**
 * Weighs readings by the first word alone. 비가 오는 can be 비가다 + -아/어/여 오다, but 비가 is
 * already 비 + 가, so the reading that needs the next word is doubtful and ranks by the first word.
 */
internal class FirstWord(
    private val text: String,
    private val query: String,
    private val parses: List<KoreanParse>,
    private val facts: LexicalFacts,
    /** Whether the dictionary marks its verbs as verbs, so that a word without the mark is likely none. */
    private val marksVerbs: Boolean,
) {
    private val end = text.indexOf(' ').let { if (it < 0) text.length else it }
    private val whole = parses.filter { it.end == end && it.penalty == 0 }
    private val isHeadword = whole.any { it.exact }
    private val marksNouns = parses.any { it.root == RootType.NOUN && it.posConfirmed }
    private val nouns = whole.filter { it.isNounWithParticles }

    /** [parse] with its [KoreanParse.standing], and with [KoreanParse.span] cut to the first word if that word speaks against it. */
    fun weigh(parse: KoreanParse): KoreanParse = weighed(
        parse.copy(
            endsSentence = endsSentence(parse.end),
            glued = parse.parts.any { it.line !is Quotative && !it.joinsFreely && isGlued(it) },
            // A phrase (어쩔 수 없다) is often listed without one.
            unmarked = marksVerbs && !parse.posConfirmed && ' ' !in parse.lemma && (parse.root == RootType.PREDICATE || isWithTheCopula(parse)),
            unmarkedNoun = marksNouns && !parse.posConfirmed && parse.root == RootType.NOUN,
            unasked = (parse.parts.lastOrNull()?.line as? Final)?.asks == true && query.getOrNull(parse.end) != '?',
        ),
    )

    private fun weighed(parse: KoreanParse): KoreanParse = when {
        isBesideTheCopula(parse) || isBesideTheHumble(parse) || isBesideTheVerb(parse) || isBesideTheNoun(parse) ->
            parse.copy(standing = Standing.DOUBTFUL)
        isListedNoun(parse) -> parse.copy(standing = Standing.FAVORED)
        isOtherSpellingOfReu(parse) -> parse.copy(standing = Standing.DOUBTFUL)
        isDoubtful(parse) -> parse.copy(standing = Standing.DOUBTFUL, span = minOf(parse.span, end))
        else -> parse
    }

    /** 그는, 때도, 나도요: a word of [LexicalFacts.beforeParticles] with only particles after it, not 요 alone. */
    private fun isListedNoun(parse: KoreanParse): Boolean {
        if (parse.lemma !in facts.beforeParticles || !parse.isNounWithParticles) return false
        val particles = parse.parts.dropLastWhile { it.line?.particleCat == ParticleCat.YO }
        if (particles.isEmpty() || particles.any { it.line?.particleCat !in LISTED_NOUN_PARTICLES }) return false
        // 땐 is 때 + ㄴ, and 나두 나 + 도, but 전부터 is not 저 + ㄴ + 부터.
        if (particles.dropLast(1).any { it.line?.shortFor != null }) return false
        // 그만둔 is 그만두다, 나서야 is 나서다.
        if ((parse.penalty > 0 || parse.parts.any { it.label == "서" }) && isStartOfVerb(parse)) return false
        // 그들은 is 그들 + 은.
        if (nouns.any { it.end == parse.end && it.lemma.length > parse.lemma.length }) return false
        // 나 + 가 is written 내가, so 나가 is 나가다.
        val particle = parse.parts.first().label
        val written = facts.forms.filter { it.lemma == parse.lemma && it.patterns.first() == particle }
        return written.isEmpty() || written.any { text.startsWith(it.surface) }
    }

    /** A verb with no penalty is written whole where [parse] has a noun and particles. */
    private fun isStartOfVerb(parse: KoreanParse): Boolean = parses.any {
        it.root == RootType.PREDICATE && it.end == parse.end && it.penalty == 0 && it.lemma.length > parse.lemma.length + 1 &&
            it.lemma.startsWith(parse.lemma) && text.startsWith(it.lemma.dropLast(1))
    }

    /** 거라 + 은/는 beside 거 + -이- + -라고 하다 + -는. */
    private fun isWithTheCopula(parse: KoreanParse): Boolean = parse.root == RootType.NOUN && parse.lemma.endsWith("라") && parses.any {
        it.end == parse.end && it.posConfirmed && it.lemma == parse.lemma.dropLast(1) &&
            it.parts.firstOrNull()?.isCopula == true && it.parts.getOrNull(1)?.label.orEmpty().startsWith("-라")
    }

    /** The text ends at [at], or a mark that ends a sentence follows. */
    private fun endsSentence(at: Int): Boolean =
        query.substring(at).trimStart('"', '\'', '”', '’', ')').let { it.isEmpty() || it[0] in ".?!…~" }

    /** 비밀이야. is -이- + -야; before more words it may be (이)야 "as for". */
    private fun isBesideTheCopula(parse: KoreanParse): Boolean =
        parse.endsSentence && parse.parts.lastOrNull()?.label == "(이)야" &&
            parse.parts.getOrNull(parse.parts.size - 2)?.line?.particleCat != ParticleCat.ADV &&
            parses.any { it.end == parse.end && it.root == RootType.NOUN && it.penalty == 0 && it.parts.size > 1 && it.parts[it.parts.size - 2].isCopula }

    /** 하오 + -이- + -(으)니 beside 하다 + -(으)오- + -(으)니. */
    private fun isBesideTheHumble(parse: KoreanParse): Boolean =
        parse.unwrittenCopula &&
            parses.any { it.end == parse.end && it.root == RootType.PREDICATE && it.parts.firstOrNull()?.label in KoreanAnalyzer.HUMBLE }

    /** 집어 + 서 beside 집다 + -아/어/여서, 모여 + 든 beside 모여들다 + -(으)ㄴ, 아니 + 란 beside 아니다 + -라고 하다 + -(으)ㄴ. */
    private fun isBesideTheVerb(parse: KoreanParse): Boolean {
        // 보기 + 만 해도 beside 보다 + -기만 하다 + -아/어/여도.
        if (parse.parts.any { it.label == "만 해도" }) {
            return parses.any { it.end == parse.end && it.parts.any { p -> p.label == "-기만 하다" } }
        }
        if (parse.root != RootType.NOUN) return false
        val particle = parse.parts.singleOrNull()?.label ?: return false
        return parses.any {
            it.root == RootType.PREDICATE && it.end == parse.end && it.penalty == 0 && when (particle) {
                "서" -> it.parts.lastOrNull()?.label == "-아/어/여서"
                "(이)든" -> it.lemma == parse.lemma + "들다"
                "(이)란" -> it.lemma == "아니다" || (it.lemma.endsWith("랗다") && it.parts.size == 1)
                else -> false
            }
        }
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

    /** 삐다 + -아/어/여라도 beside 뼈 + (이)라도; 가느다 + -(으)ㄴ beside 가다 + -는. */
    private fun isBesideTheNoun(parse: KoreanParse): Boolean {
        if (parse.root != RootType.PREDICATE) return false
        val first = parse.parts.firstOrNull() ?: return false
        if (first.label == "-아/어/여라도") {
            return nouns.any { it.end == parse.end && it.lemma.length == 1 && it.parts.singleOrNull()?.label == "(이)라도" }
        }
        return parse.lemma.length > 2 && parse.lemma.endsWith("느다") && parses.any {
            it.end == parse.end && it.penalty <= parse.penalty && it.lemma == parse.lemma.dropLast(2) + "다" &&
                it.parts.firstOrNull()?.realized.orEmpty().startsWith("는")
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
            // 절대 먹지: not 절다 + -다고 하다 + -아/어/여 먹다.
            isHeadword && before.any { it.line is Quotative } && !link.label.startsWith("-는") -> true
            // 그러다 한 번: not 그러다 + -(ㄴ/는)다고 하다 + -(으)ㄴ, which is 그런다고 한.
            isHeadword && Flag.CROSS_CATEGORY in parse.flags && (link.line is Quotative || !link.line?.usedWith.isNullOrEmpty()) -> true
            // 여기까지 하자: not 여다 + -기까지 하다. 하기야 한 번: not 하다 + -기야 하다.
            link.label.startsWith("-기") && (whole.any(::isListedNoun) || (isHeadword && link.label.startsWith("-기야"))) -> true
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

    /** An auxiliary after -아/어/여, which may be written onto its verb: 해주세요, 가보다. */
    private val KoreanMorpheme.joinsFreely: Boolean
        get() = line?.variants?.first()?.head?.piece?.lead == Lead.VOWEL

    private val KoreanMorpheme.needsCopula: Boolean
        get() = line?.onlyAfter?.contains(이다) == true

    private companion object {
        val LISTED_NOUN_PARTICLES = setOf(ParticleCat.CASE, ParticleCat.ADV, ParticleCat.AUX)
    }
}
