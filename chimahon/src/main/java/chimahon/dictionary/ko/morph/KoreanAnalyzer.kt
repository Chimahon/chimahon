package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Lexicon
import chimahon.dictionary.morph.Pos

/** Why a parse ranks lower. Each is shown in the breakdown and adds its penalty. */
internal enum class Flag(val label: String, val penalty: Int) {
    CROSS_CATEGORY("cross-category", 1),
    VOCATIVE("vocative", 1),
    COLLOQUIAL(Register.COLLOQUIAL),
    NORTH(Register.NORTH),
    DERIVED("derived", 2),
    /** A derivation whose base lacks the form its line prefers (X시키다 with no X하다). */
    UNATTESTED("unattested", 2),
    ARCHAIC(Register.ARCHAIC),
    NONSTANDARD(Register.NONSTANDARD),
    ;

    constructor(register: Register) : this(register.label, register.penalty)

    companion object {
        fun of(register: Register): Flag = when (register) {
            Register.COLLOQUIAL -> COLLOQUIAL
            Register.NORTH -> NORTH
            Register.ARCHAIC -> ARCHAIC
            Register.NONSTANDARD -> NONSTANDARD
        }
    }
}

/** One morpheme (or construction) of a parse, as the breakdown shows it. */
internal data class KoreanMorpheme(
    /** The learner pattern: `-아/어/여 버리다`, `-(으)시-`, `이/가`, `-이-`. */
    val label: String,
    /** Null for the copula -이-. */
    val kind: Kind?,
    val line: GrammarLine?,
    /** The text this part added to the word (may be empty where it merged). */
    val realized: String,
    /** A sound change or contraction at this part: `시+어요 → 세요`, `다고 해도 → 대도`. */
    val note: String? = null,
    val register: Register? = null,
    /** The copula's 이 is not written (친군데, 의사다). */
    val unwritten: Boolean = false,
    /** Particles written inside a construction's junction (잊어만 가다). */
    val inner: List<KoreanMorpheme> = emptyList(),
    /** Headwords to link to, best first (a construction's predicate or noun). */
    val lookup: List<String> = emptyList(),
    /** Where its realization ends in the analyzed text. */
    val end: Int = 0,
    /**
     * The allomorph the word used, in the same notation: `-었-` for `-았/었/였-`, `-ㄴ데` for
     * `-(으)ㄴ/는데`, `가` for `이/가`, `(이)` for an unwritten copula. Null where none applies.
     */
    val form: String? = null,
    /** The piece that was joined, so the word can be spelled again without a contraction. */
    val piece: Piece? = null,
    /** How to undo a quotative contraction at this part (간다 하지, 간대도). */
    val restore: Restore? = null,
    /** What the breakdown always says about this part: `special contraction of 것이`. */
    val remark: String? = null,
) {
    val isCopula: Boolean get() = kind == null
}

/** A quotative contraction to undo when spelling the full form. */
internal sealed interface Restore {
    /** 고 was dropped at [at] (간다 하지 = 간다고 하지). */
    data class Insert(val at: Int, val text: String) : Restore

    /** 하 fused into the ending (간대도): the full form is [prefix] then 하 and the later parts joined again. */
    data class Fused(val prefix: String) : Restore
}

internal enum class RootType { PREDICATE, NOUN, HEADWORD, NONE }

/** One reading of the start of the query: a lemma and the morphemes that follow it. */
internal data class KoreanParse(
    /** The dictionary form; empty for a query that starts with an ending. */
    val lemma: String,
    val root: RootType,
    val parts: List<KoreanMorpheme>,
    /** Length of the analyzed text this parse covers. */
    val end: Int,
    val penalty: Int,
    val flags: Set<Flag>,
    val posConfirmed: Boolean,
    /**
     * How much of the lemma is written at the start of the text (들어서다 in 들어서: 4). A stem written
     * whole, or but for a ㄹ that had to drop, counts one more for its 다, so 없다 ties with a noun 없어 in 없어서.
     */
    val written: Int = lemma.length,
    /** How much of the stem a sound change of the stem itself rewrote (가늘다 in 가는: 1; 듣다 in 들어: 1). */
    val altered: Int = 0,
    /** The text with its contractions undone (간대도 → 간다고 해도); null when nothing contracted. */
    val full: String? = null,
    val standing: Standing = Standing.NORMAL,
    /** Whether the sentence ends where the parse does (가? 가.): then it is a final, else a connective. */
    val endsSentence: Boolean = false,
    /** A space of a construction is not written: 떠난지 as -(으)ㄴ 지. */
    val glued: Boolean = false,
    /** A verb or adjective that the dictionary, which marks others, does not mark as one: 거다 in 거라니까. */
    val unmarked: Boolean = false,
    /** A noun that the dictionary, which marks others, does not mark as one: 안에 in 안에서. */
    val unmarkedNoun: Boolean = false,
    /** A final that asks, with no question mark after it. */
    val unasked: Boolean = false,
    /** The length the parse ranks by: [end], or the first word when that word speaks against it. */
    val span: Int = end,
) {
    val exact: Boolean get() = root == RootType.HEADWORD
    val unwrittenCopula: Boolean get() = parts.any { it.isCopula && it.unwritten }
    val labels: List<String> get() = parts.map { it.label }
    val summary: String get() = (listOf(lemma) + labels).filter { it.isNotEmpty() }.joinToString(" + ")
}

/** The best parse of one lemma and up to three other ways to read the same span. */
internal data class LemmaGroup(val lemma: String, val best: KoreanParse, val alternatives: List<KoreanParse>)

/**
 * The learner-oriented Korean morpheme analyzer.
 *
 * Analysis is generate-and-verify: stems are proposed from the end of a surface syllable
 * ([InverseIndex]) and kept if the dictionary has the lemma; then the bundled grammar is walked
 * forward, every step realized with [Phonology.join], and a parse survives only while its
 * realization is exactly the input. The dictionary only says which words exist (and, optionally,
 * their parts of speech); the segmentation is the grammar's.
 */
internal class KoreanAnalyzer(private val grammar: Grammar = Grammar.default) {

    /**
     * Every parse of a prefix of [query] (already normalized), best first. Headwords are looked up
     * in all of it; inflected words are parsed in its first [MAX_WORDS] words.
     */
    fun analyze(query: String, lexicon: Lexicon): List<KoreanParse> {
        if (query.isEmpty()) return emptyList()
        val text = parsedPart(query)
        val plain = headwords(query, lexicon)
        val respelled = ArrayList<KoreanParse>()
        val covered = plain.any { it.end >= text.wordEnd() }
        for ((i, expansion) in expansions(text).withIndex()) {
            val search = Search(grammar, expansion.text, if (expansion.hasGeo) GeoLexicon(lexicon) else lexicon, headless = i == 0 && !covered)
            search.run()
            for (p in search.out) {
                val mapped = expansion.mapBack(p, lexicon) ?: continue
                if (expansion.lastResort) respelled += mapped else plain += mapped
            }
        }
        // A respelling is a last resort: 가구 is the noun, never 가다 + -고 spelled 구.
        val reach = plain.maxOfOrNull { it.end } ?: 0
        // An added final is one only on a word that has no reading as written: 문장 is not 문자 + ㅇ.
        val added = expressiveFinal(text)?.takeIf { f -> plain.any { it.end == f.at + 1 } }
        val parses = dedupe(plain + respelled.filter { p -> p.end > reach && (added == null || p.parts.none { added.note in it.note.orEmpty() }) })
        // So is a particle written short after an ending: 가면 is -(으)면, never -(으)며 + 는 (먹곤, 먹어선 stay).
        val standard = parses.filter { it.flags.isEmpty() }.mapTo(HashSet()) { it.end }
        // An archaic ending does not follow a copula that is not written.
        val sound = parses.filterNot { p ->
            (p.end in standard && p.shortAfterEnding()) || (p.unwrittenCopula && p.parts.any { it.register == Register.ARCHAIC })
        }
        // A colloquial or archaic reading that stops inside a word is an accident. So is an ending or particle at the
        // start of the text: 여기 is no -여.
        val whole = sound.filterNot { it.root == RootType.NONE && splitsWord(query, it.end) }
        val kept = whole.filterNot { it.penalty > 1 && splitsWord(query, it.end) }.ifEmpty { whole }
        val marksVerbs = Pos.VERB in lexicon.pos("하다")
        val firstWord = FirstWord(text, query, kept, grammar.facts, marksVerbs)
        return byFrequency(kept.map(firstWord::weigh).sortedWith(RANK), lexicon)
    }

    private fun splitsWord(query: String, at: Int): Boolean =
        at < query.length && query[at - 1] != ' ' && Hangul.isSyllable(query[at])

    private fun parsedPart(query: String): String {
        var words = 0
        val end = query.indices.firstOrNull { it == MAX_TEXT || (query[it] == ' ' && ++words == MAX_WORDS) } ?: query.length
        return query.substring(0, end).trimEnd()
    }

    private fun headwords(query: String, lexicon: Lexicon): MutableList<KoreanParse> =
        (1..minOf(query.length, MAX_HEADWORD))
            .filter { query[it - 1] != ' ' && lexicon.has(query.substring(0, it)) }
            .mapTo(ArrayList()) { KoreanParse(query.substring(0, it), RootType.HEADWORD, emptyList(), it, 0, emptySet(), true) }

    private fun KoreanParse.shortAfterEnding(): Boolean =
        parts.zipWithNext().any { (a, b) -> b.line?.shortFor != null && (a.kind == Kind.CONN || a.kind == Kind.FINAL) }

    /**
     * [text], and [text] with contractions (지요 → 죠), respellings (가려구 for 가려고) and an added
     * final (했습니당) undone. They cross morphemes, so the search cannot meet them one at a time.
     */
    private fun expansions(text: String): List<Expansion> {
        val identity = Expansion(text, IntArray(text.length + 1) { it }, emptyList())
        val found = ArrayList<Rewrite>()
        for (c in grammar.facts.contractions) {
            for (i in occurrences(text, c.short)) found += Rewrite(i, c.short, c.full, "${c.full} → ${c.short}", contraction = c)
        }
        for (c in grammar.facts.spellings) {
            for (i in occurrences(text, c.written)) {
                // An ending is written onto its word: 나두, not 두 개.
                if (i == 0 || !Hangul.isSyllable(text[i - 1])) continue
                found += Rewrite(i, c.written, c.standard, "${c.written} for ${c.standard}", c.register, wholeSyllable = true)
            }
        }
        expressiveFinal(text)?.let(found::add)
        // Each one alone, so that none hides a later one (연구하게 되죠), then two together (먹는 게 좋겠죠).
        val singles = found.sortedBy { it.at }.map(::listOf)
        val pairs = singles.flatMap { (a) -> singles.filter { (b) -> b.at >= a.at + a.short.length }.map { (b) -> listOf(a, b) } }
        val out = arrayListOf(identity)
        for (chosen in singles + pairs.take(MAX_PAIRS)) {
            val sb = StringBuilder()
            val map = ArrayList<Int>()
            val regions = ArrayList<Region>()
            var i = 0
            while (i < text.length) {
                val c = chosen.firstOrNull { it.at == i }
                if (c != null) {
                    val start = sb.length
                    sb.append(c.full)
                    repeat(c.full.length) { map += i }
                    regions += Region(start, sb.length, c.note, c.register, c.contraction, c.wholeSyllable)
                    i += c.short.length
                } else {
                    sb.append(text[i])
                    map += i
                    i++
                }
            }
            map += text.length
            out += Expansion(sb.toString(), map.toIntArray(), regions)
        }
        return out
    }

    /** The first syllable that ends a word with an added ㅇ, ㅋ or ㅎ under an open syllable (당 for 다). */
    private fun expressiveFinal(text: String): Rewrite? {
        for (i in text.indices) {
            val c = text[i]
            if (!Hangul.isSyllable(c) || Hangul.final(c) !in EXPRESSIVE_FINALS) continue
            if (text.getOrNull(i + 1)?.let(Hangul::isSyllable) == true) continue
            val open = Hangul.withoutFinal(c).toString()
            return Rewrite(i, c.toString(), open, "$open → $c (added ${Hangul.final(c)})", Register.COLLOQUIAL)
        }
        return null
    }

    private fun occurrences(text: String, part: String): List<Int> {
        val out = ArrayList<Int>()
        var i = text.indexOf(part)
        while (i >= 0) {
            out += i
            i = text.indexOf(part, i + 1)
        }
        return out
    }

    /**
     * [short] at [at] in the query is read as [full]. With a [register] it is a respelling: it
     * must fall in an ending or particle, and its parses are a last resort.
     */
    private data class Rewrite(
        val at: Int,
        val short: String,
        val full: String,
        val note: String,
        val register: Register? = null,
        val contraction: Contraction? = null,
        /** The syllable belongs to the ending alone (구); an added final may close the stem's (봥 for 봐). */
        val wholeSyllable: Boolean = false,
    )

    private data class Region(
        val start: Int,
        val end: Int,
        val note: String,
        val register: Register?,
        val contraction: Contraction?,
        val wholeSyllable: Boolean,
    )

    /**
     * [words] while 게 is read as 것이: 이게 is a form of 이거, so the word needs no 이것 beside it. Only the words of
     * [LexicalFacts.beforeParticles], so 제게 is not 제거.
     */
    private inner class GeoLexicon(private val words: Lexicon) : Lexicon {
        override fun has(term: String): Boolean = words.has(term) || short(term)?.let(words::has) == true
        override fun pos(term: String): Set<Pos> = words.pos(if (words.has(term)) term else short(term) ?: term)
        private fun short(term: String): String? =
            if (term.endsWith("것")) (term.dropLast(1) + "거").takeIf { it in grammar.facts.beforeParticles } else null
    }

    private class Expansion(val text: String, val map: IntArray, val regions: List<Region>) {
        val lastResort: Boolean = regions.any { it.register != null }

        /** 게 is undone to 것이 here. */
        val hasGeo: Boolean = regions.any { it.contraction?.noun != null }

        fun mapBack(p: KoreanParse, lexicon: Lexicon): KoreanParse? {
            if (regions.isEmpty()) return p
            if (regions.any { p.end > it.start && p.end < it.end }) return null
            val covered = regions.filter { it.end <= p.end }
            // Parses that never reach an expansion are found in the identity text too.
            if (covered.size < regions.size) return null
            // 구입 is no 고입, and 구운 no 고운: only an ending or particle is respelled (먹구, 나두).
            val stem = if (p.root == RootType.PREDICATE) p.lemma.length - 1 else p.lemma.length
            if (covered.any { it.wholeSyllable && it.start < stem }) return null
            var parts = p.parts
            for (r in covered) {
                // Noted on the part the contraction starts in: 지요 → 죠 on -지, not on 요.
                val i = parts.indexOfFirst { it.end > r.start }
                // A respelling is in an ending or particle (했습니당, 가려구), never a stem or noun (강 → 가).
                if (r.register != null && (i < 0 || parts[i].line == null || parts[i].realized.isEmpty())) return null
                if (i >= 0) {
                    val part = parts[i]
                    val noted = part.copy(
                        note = listOfNotNull(part.note, r.note).joinToString("; "),
                        register = worst(part.register, r.register),
                        remark = r.contraction?.remark ?: part.remark,
                    )
                    parts = parts.toMutableList().also { it[i] = r.contraction?.let(noted::contracted) ?: noted }
                }
            }
            fun remap(part: KoreanMorpheme): KoreanMorpheme = part.copy(end = map[part.end.coerceIn(0, map.size - 1)], inner = part.inner.map(::remap))
            // 걸로 has a form of 로, nothing to undo.
            val full = p.full ?: text.substring(0, p.end).takeIf { covered.any { it.contraction?.form == null } }
            // The contraction that starts in the noun's last syllable: 것이 in 이것 + 이.
            val atNoun = covered.firstOrNull { p.root == RootType.NOUN && p.lemma.length == it.start + 1 }?.contraction
            // 게 is no 것 + -이 (유진이).
            if (atNoun?.noun != null && p.parts.firstOrNull()?.kind == Kind.DERIV) return null
            val lemma = atNoun?.noun?.let { p.lemma.dropLast(1) + it }?.takeIf(lexicon::has) ?: p.lemma
            if (p.root == RootType.NOUN && !lexicon.has(lemma)) return null
            // 겁니다 is 거 + 이다, never 거이다. 건지다 is the verb before 거 + 인지 + 이다.
            val isNounWithCopula = p.parts.firstOrNull()?.let { it.isCopula && !it.unwritten } == true
            val preferred = covered.any { it.contraction?.preferred == true && it.start == 0 }
            if (preferred && !isNounWithCopula) return null
            val standing = when {
                preferred && p.parts.count { it.isCopula } == 1 -> Standing.PREFERRED
                // 뭘로 is 뭐 + ㄹ로 before 뭘 + (으)로.
                atNoun?.form != null -> Standing.FAVORED
                else -> p.standing
            }
            var mapped = p.copy(
                lemma = lemma,
                end = map[p.end],
                span = map[p.end],
                written = lemma.length.takeIf { p.root == RootType.NOUN } ?: p.written,
                parts = parts.map(::remap),
                full = full,
                standing = standing,
            )
            for (register in covered.mapNotNull { it.register }.distinct()) {
                val flag = Flag.of(register)
                if (flag !in mapped.flags) mapped = mapped.copy(flags = mapped.flags + flag, penalty = mapped.penalty + flag.penalty)
            }
            return mapped
        }
    }

    companion object {
        const val MAX_PARTS = 12
        const val MAX_CONS = 3
        const val MAX_JUNCTIONS = 3
        const val MAX_COPULAS = 3
        const val MAX_QUOTES = 2
        const val MAX_STEM = 10
        const val MAX_NOUN = 12
        const val MAX_HEADWORD = 40
        const val MAX_TEXT = 24
        const val MAX_WORDS = 5
        const val MAX_STEPS = 60_000
        private const val MAX_PAIRS = 6

        /** The pre-finals of humble speech, which read much like 오다. */
        val HUMBLE = setOf("-(으)오-", "-사오-", "-(으)옵-", "-사옵-", "-(으)옵시-")

        /** How well a reading explains the text, best first; `KOREAN_GRAMMAR.md` explains the order. */
        private val FIT: Comparator<KoreanParse> = compareBy(
            { -it.span },
            { if (it.exact || it.standing == Standing.PREFERRED) 0 else 1 },
            { it.standing },
            // A noun and its particles before 요 (가세 + 요, 말이 + 에 + 요) is a cut-off answer, rarer than a sentence,
            // even one misspelled: 할께요 is 할게요 before 할 + 께 + 요.
            { if (isNounWithYo(it)) 1 else 0 },
            { it.penalty },
            // With no part of speech to go by, 있다는 is -다고 하는 before a noun 있다 + 는.
            { if (it.root == RootType.NOUN && !it.posConfirmed && looksLikePredicate(it.lemma)) 1 else 0 },
            // A plain reading before a humble one.
            { it.parts.count { p -> p.label in HUMBLE } },
            // 개 + -이- + -(으)ㄴ/는지 before 개이다 + -(으)ㄴ 지 in 개인지.
            { if (it.glued) 1 else 0 },
            // 거 before 거다 in 거라고.
            { if (it.unmarked) 1 else 0 },
            // 높아지다 before 높다 + -아/어/여지다.
            { it.parts.size },
        )

        /**
         * Which of the readings that explain it equally well comes first, where no frequency list tells. The last
         * four keys only break ties, so the order never depends on the search.
         */
        val RANK: Comparator<KoreanParse> = FIT.thenComparing(compareBy(
            // 안 + 에서 before 안에 + 서.
            { if (it.unmarkedNoun) 1 else 0 },
            // 테니 is -(으)니 before the question -니.
            { if (it.unasked) 1 else 0 },
            // 들어서다 before 들다 in 들어서, then 가다 before 가늘다 in 가는.
            { -it.written },
            // 알다 before the noun 아 in 아는, but 발 before 받다 in 발을.
            { if (it.root == RootType.NOUN) 1 else 0 },
            { it.altered },
            // 하게체 and 하오체 are rare today: 먹게 is the connective before the 하게체 final.
            { it.parts.count { p -> p.line?.level == Level.HAGE || p.line?.level == Level.HAO } },
            { if (isOutOfPlace(it)) 1 else 0 },
            { it.lemma },
            // -다니 before -(ㄴ/는)다니 where both are written 다니.
            { it.parts.count { p -> p.form != null && p.form != p.label && "(는)" !in p.label && "(느/으)" !in p.label } },
            { it.summary },
            { it.parts.joinToString(",") { p -> (p.kind?.ordinal ?: Kind.entries.size).toString() } },
        ))

        /**
         * [ranked], with the more common word first where two verbs, or two nouns, explain the text equally well. A
         * noun and a verb are never compared: a list that counts words as written has 해 and hardly 하다.
         */
        fun byFrequency(ranked: List<KoreanParse>, lexicon: Lexicon): List<KoreanParse> {
            val out = ranked.toMutableList()
            var start = 0
            while (start < ranked.size) {
                var end = start + 1
                while (end < ranked.size && FIT.compare(ranked[start], ranked[end]) == 0) end++
                for (type in listOf(RootType.PREDICATE, RootType.NOUN)) {
                    val places = (start until end).filter { ranked[it].root == type }
                    val frequency = places.map { ranked[it].lemma }.distinct().takeIf { it.size > 1 }?.associateWith(lexicon::frequency) ?: continue
                    val sorted = places.map(ranked::get).sortedWith { a, b -> compare(frequency.getValue(a.lemma), frequency.getValue(b.lemma)) }
                    places.forEachIndexed { i, place -> out[place] = sorted[i] }
                }
                start = end
            }
            return out
        }

        /** By the first list that tells them apart. */
        private fun compare(a: List<Int>, b: List<Int>): Int = a.indices.firstNotNullOfOrNull { i -> a[i].compareTo(b[i]).takeIf { it != 0 } } ?: 0

        /** A final before more words, or a connective at the end of the sentence. An indirect question (할지) may end one. */
        private fun isOutOfPlace(parse: KoreanParse): Boolean {
            val last = parse.parts.lastOrNull() ?: return false
            return if (parse.endsSentence) last.kind == Kind.CONN && last.line?.actsAsNoun != true else last.kind == Kind.FINAL
        }

        /** 가세 + 요, 마음 + 대로 + 요, and as much a noun: 맛다 + -(으)ㅁ + 대로 + 요. */
        private fun isNounWithYo(parse: KoreanParse): Boolean {
            if (parse.parts.lastOrNull()?.line?.particleCat != ParticleCat.YO) return false
            val before = parse.parts.lastOrNull { it.kind != Kind.PARTICLE } ?: return parse.root == RootType.NOUN
            return before.kind == Kind.NOM
        }

        /** 있다, 좋다, 아프다, 착하다, but not 바다, 소다: nouns in 다 mostly have an open syllable before it. */
        fun looksLikePredicate(word: String): Boolean {
            if (word.length < 2 || !word.endsWith("다")) return false
            val c = word[word.length - 2]
            return Hangul.isSyllable(c) && (Hangul.hasFinal(c) || c == '하' || Hangul.vowel(c) == 'ㅡ')
        }

        /**
         * One parse per reading: two lines that realize the same form (-(느/으)냐 and -냐 in 크냐)
         * are one reading, the better ranked. The vocative 야 and the copula's -야 stay two.
         */
        fun dedupe(parses: List<KoreanParse>): List<KoreanParse> =
            parses.groupBy { p -> listOf(p.lemma, p.root, p.end, p.parts.map(::written)) }
                .values.map { same -> same.minWith(RANK) }

        private fun written(p: KoreanMorpheme) = Triple(p.kind, p.form ?: p.label, p.line?.particleCat == ParticleCat.VOC)

        /** What tells two readings apart: -게 the connective and -게 the 하게체 command are two. */
        private fun reading(p: KoreanParse) = p.parts.map { it.kind to it.label }

        /** One group per lemma, in rank order; alternatives cover the same span as the best parse. */
        fun group(ranked: List<KoreanParse>): List<LemmaGroup> {
            val byLemma = LinkedHashMap<String, MutableList<KoreanParse>>()
            for (p in ranked) byLemma.getOrPut(p.lemma) { ArrayList() } += p
            return byLemma.map { (lemma, parses) ->
                val best = parses.first()
                val alternatives = if (best.exact) {
                    emptyList()
                } else {
                    // Readings much longer than the best one are noise (나에겐 as 나 + 에 + -이- + -게 + ㄴ).
                    parses.asSequence().drop(1)
                        .filter { !it.exact && it.end == best.end && reading(it) != reading(best) && it.parts.size <= best.parts.size + 1 }
                        .distinctBy(::reading)
                        .take(3)
                        .toList()
                }
                LemmaGroup(lemma, best, alternatives)
            }
        }
    }
}

// ---- search -------------------------------------------------------------------------------------

private fun String.wordEnd(): Int = indexOf(' ').let { if (it < 0) length else it }

/** Finals added to the last syllable of a word for effect (했습니당, 좋앜, 들어가랗). */
private val EXPRESSIVE_FINALS = setOf('ㅇ', 'ㅋ', 'ㅎ')

/** Codas a following particle or ending may add to a noun's last syllable (친군데, 난, 날, 의삽니다, 친굼). */
private val HIDING_CODAS = setOf('ㄴ', 'ㄹ', 'ㅁ', 'ㅂ')

/** Single-piece endings a later join may rewrite: pre-finals (가세요), connectives and nominalizers (먹진, 먹긴). */
private val REWRITABLE = setOf(Kind.PREFINAL, Kind.CONN, Kind.NOM)

/** This part as [contraction] is written: -는 게 아니다 for -는 것이 아니다, ㄹ로 for 로. */
private fun KoreanMorpheme.contracted(contraction: Contraction): KoreanMorpheme {
    if (kind == Kind.CONS && contraction.noun != null) {
        fun written(pattern: String) =
            pattern.replace(contraction.full, contraction.short).replace("것(이)", contraction.noun + "(이)")
        return copy(label = written(label), form = form?.let(::written))
    }
    if (contraction.form == null || form?.startsWith(contraction.full.last()) != true) return this
    return copy(form = contraction.form + form.drop(1))
}

/** The register furthest from the standard, null when all are standard. */
private fun worst(vararg registers: Register?): Register? = registers.filterNotNull().maxByOrNull { it.penalty }

/** A part's note with the spelling its variant stands for: `께 for 게`. */
private fun Variant.noted(note: String?): String? = listOfNotNull(spelling, note).joinToString("; ").ifEmpty { null }

/** The predicate the next ending attaches to, with the evidence soft conditions use. */
private data class PredCtx(
    val lemma: String,
    val verb: Boolean,
    val adj: Boolean,
    val exist: Boolean,
    val copula: Boolean,
) {
    /** Parts of speech decide nothing when there are none, or both. */
    val posKnown: Boolean get() = verb != adj

    /** This predicate as much a verb or an adjective as the one [before] it ([Construction.sameCategory]). */
    fun like(before: PredCtx?): PredCtx = when {
        before == null || before.exist -> copy(verb = false, adj = false)
        before.copula -> copy(verb = false, adj = true)
        else -> copy(verb = before.verb, adj = before.adj)
    }
}

private val COPULA_CTX = PredCtx("이다", verb = false, adj = false, exist = false, copula = true)

/** Where the walk is: what may come next. */
private enum class Phase { PRED, FINAL, CONN, ADN, NOM, NOUN, PART, YO, QUOTE, ADV }

/** The particles allowed: all, or 보조사 only (and those whose `afterConnectives` names the connective: 먹지를 않다). */
private enum class Scope { ALL, AUX }

private data class Root(val lemma: String, val type: RootType, val posConfirmed: Boolean)

/** A quotative whose 하 fused into it: the next join records the contraction on its part. */
private data class Fusion(val at: Int, val syllable: Char)

private data class SearchState(
    val root: Root,
    /** Next unread index of the text. */
    val pos: Int,
    /** Where the current word segment starts; [host]'s text is realized from here. */
    val segStart: Int,
    val host: Host,
    val phase: Phase,
    val pred: PredCtx?,
    /** What came right before: [STEM], a pre-final's name, or null. */
    val prev: String?,
    /** Highest pre-final order used so far. */
    val order: Int = 0,
    val parts: List<KoreanMorpheme> = emptyList(),
    val penalty: Int = 0,
    val flags: Set<Flag> = emptySet(),
    val cons: Int = 0,
    val junctions: Int = 0,
    val copulas: Int = 0,
    val quotes: Int = 0,
    val stack: List<ParticleCat> = emptyList(),
    val scope: Scope = Scope.ALL,
    val usedParticles: Set<GrammarLine> = emptySet(),
    /** The copula -이- was entered; its part is added with the next join (which shows if it is written). */
    val pendingCopula: Boolean = false,
    /** After an ending (했어서일까요) the copula is written: 먹고다 is not 먹고 + -이- + -다. */
    val copulaWritten: Boolean = false,
    /** The copula hides in a particle, which only a clause used as a noun allows: 어디론가, 언제부턴가. */
    val copulaHidden: Boolean = false,
    /** The clause a silent 이 follows whole: 좋아서다, but never 는지 + ㄹ → 는질. */
    val copulaWhole: String? = null,
    val fusion: Fusion? = null,
    /** The last ending, for 요 licensing. */
    val lastLine: GrammarLine? = null,
    /**
     * [host]'s last syllable still differs from the input: the next join must change it
     * (친구 in 친군데, 에게 in 나에겐, 시 in 가세요). Nothing is accepted while open.
     */
    val open: Boolean = false,
    /** Where the last construction's predicate starts (나 in 먹고 나). */
    val predStart: Int = -1,
    /** Where the last fixed word of a construction ends (한 in -는 한, the stem of an auxiliary). */
    val fixedEnd: Int = 0,
) {
    fun flagged(flag: Flag): SearchState = copy(penalty = penalty + flag.penalty, flags = flags + flag)

    /** A new predicate starts here: [pred]'s endings follow, and nothing of the last word's endings or particles carries over. */
    fun enter(pred: PredCtx, host: Host = this.host): SearchState = copy(
        host = host, phase = Phase.PRED, pred = pred, prev = STEM, order = 0,
        stack = emptyList(), scope = Scope.ALL, usedParticles = emptySet(), lastLine = null,
    )

    /** The predicate [stem] conjugated as [reading]. */
    fun reading(stem: String, reading: StemReading): SearchState {
        val next = copy(host = reading.host(stem))
        return if (reading.register == null) next else next.flagged(Flag.of(reading.register))
    }
}

/** One way a piece realizes at the current position. */
private data class Realization(
    val start: Int,
    val end: Int,
    /** The whole joined text from the segment start: the next host. */
    val text: String,
    val realized: String,
    val note: String?,
    val register: Register?,
    val unwritten: Boolean,
    val piece: Piece,
    /** The last syllable differs from the input and must be rewritten by the next join (가시 → 가세요). */
    val tentative: Boolean = false,
)

/** A multi-word line (construction or connective) being matched segment by segment. */
private data class ConstructionMatch(
    val line: GrammarLine,
    val variant: Variant,
    val start: Int,
    val register: Register?,
    val note: String?,
    /** 고 dropped from a quotative: its junction takes no particles. */
    val dropped: Boolean,
    /** Particles written in a junction, by junction ordinal. */
    val inserted: Map<Int, String> = emptyMap(),
    /** A particle written as the coda of the syllable before a junction (순 in 갈 순 없다), by ordinal. */
    val codas: Map<Int, Char> = emptyMap(),
    val inner: List<KoreanMorpheme> = emptyList(),
    /** The allomorph of the head the word used: ㄹ in 갈 수 있다, 어 in 먹어 버리다. */
    val head: String? = null,
    val restore: Restore? = null,
) {
    /**
     * The label with any particles written into its junctions: `-(으)ㄹ 수도 있다`, `-(으)ㄹ 순 없다`;
     * with [head], the head's allomorph replaces its pattern (`-ㄹ 수도 있다`).
     */
    fun label(head: String? = null): String {
        val dash = if (variant.label.startsWith("-")) "-" else ""
        val source = if (head == null) variant.label else dash + head + variant.label.substring(headLength())
        val sb = StringBuilder()
        var j = 0
        for (c in source) {
            if (c == ' ' || c == '~') {
                codas[j]?.let { if (sb.isNotEmpty()) sb.setCharAt(sb.length - 1, it) }
                val particle = inserted[j]
                if (particle != null) sb.append(particle)
                if (c == ' ' || particle != null) sb.append(' ')
                j++
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    fun ordinal(idx: Int): Int = variant.rest.subList(0, idx).count { it is Segment.Junction }

    /** The junction at [idx] is written `~`: the standard spelling joins the words (-아/어/여~지다). */
    fun tight(idx: Int): Boolean = variant.label.filter { it == ' ' || it == '~' }.getOrNull(ordinal(idx)) == '~'

    /** How much of the label is the head: up to the first junction. */
    private fun headLength(): Int = variant.label.indexOfFirst { it == ' ' || it == '~' }.let { if (it < 0) variant.label.length else it }

    fun part(realized: String, end: Int, lookup: List<String>): KoreanMorpheme =
        KoreanMorpheme(label(), line.kind, line, realized, note, register, inner = inner, lookup = lookup, end = end, form = head?.let(::label), restore = restore)
}

private class Search(
    private val grammar: Grammar,
    private val q: String,
    private val lexicon: Lexicon,
    /** Also try the text as endings and particles with no stem before them. */
    private val headless: Boolean,
) {
    val out = ArrayList<KoreanParse>()
    private val facts = grammar.facts
    private var steps = 0
    private val ctxCache = HashMap<String, PredCtx>()

    fun run() {
        val wordEnd = q.wordEnd()
        val seen = HashSet<String>()
        // A stem may end in a later word: 정신을 차리다 in 정신을 차린.
        for (e in (1..minOf(wordEnd, KoreanAnalyzer.MAX_STEM)) + (wordEnd + 2..q.length)) {
            if (q[e - 1] == ' ') continue
            // 생각지 = 생각하 + 지, 흔치 = 흔하 + 지: the contracted 하 leaves no syllable for the index to see.
            val proposals = InverseIndex.stemsEndingAt(q, e) + (q.substring(0, e) + "하")
            for (stem in proposals) {
                if (!Hangul.allSyllables(stem.replace(" ", "")) || !seen.add(stem)) continue
                val lemma = stem + "다"
                if (lexicon.has(lemma)) startPredicate(lemma)
            }
        }
        for (form in facts.forms) {
            if (q.startsWith(form.surface) && lexicon.has(form.lemma)) startForm(form)
        }
        for (e in 1..minOf(wordEnd, KoreanAnalyzer.MAX_NOUN)) {
            val noun = q.substring(0, e)
            if (lexicon.has(noun)) startNoun(noun)
            // A noun whose last syllable took a coda ending: 친군데 (친구 + -이- + -ㄴ데), 난 (나 + ㄴ).
            val last = q[e - 1]
            if (Hangul.hasFinal(last) && Hangul.final(last) in HIDING_CODAS) {
                val bare = q.substring(0, e - 1) + Hangul.withoutFinal(last)
                if (lexicon.has(bare)) startNoun(bare, hidden = true)
            }
        }
        // 었습니다, 까지만: only when no stem or noun reading reaches the end of the word.
        if (headless && out.none { it.end >= wordEnd }) startHeadless()
    }

    // ---- roots ------------------------------------------------------------------------------

    private fun ctx(lemma: String): PredCtx = ctxCache.getOrPut(lemma) {
        if (lemma.substringAfterLast(' ') in facts.copula) {
            PredCtx(lemma, verb = false, adj = false, exist = false, copula = true)
        } else {
            val pos = lexicon.pos(lemma)
            PredCtx(
                lemma,
                verb = Pos.VERB in pos,
                adj = Pos.ADJ in pos,
                exist = facts.exist.any { lemma == it || lemma.endsWith(it) },
                copula = false,
            )
        }
    }

    private fun startPredicate(lemma: String) {
        val pos = lexicon.pos(lemma)
        // Its rules say it is something else only (a noun 아다).
        if (pos.isNotEmpty() && Pos.VERB !in pos && Pos.ADJ !in pos) return
        val readings = grammar.stemClasses.readings(lemma, lexicon)
        if (readings.isEmpty()) return
        val confirmed = Pos.VERB in pos || Pos.ADJ in pos
        val ctx = ctx(lemma)
        val stem = lemma.dropLast(1)
        val root = Root(lemma, RootType.PREDICATE, confirmed)
        val start = SearchState(
            root,
            pos = 0,
            segStart = 0,
            host = Host(stem, StemClass.REGULAR),
            phase = Phase.PRED,
            pred = ctx,
            prev = STEM,
            fixedEnd = if (' ' in stem) stem.length else 0,
        )
        for (r in readings) visit(start.reading(stem, r))
    }

    private fun startNoun(noun: String, hidden: Boolean = false) {
        val pos = lexicon.pos(noun)
        val isNoun = Pos.NOUN in pos
        // Only a predicate by its rules (있다 + 는 is never 있다는).
        if (pos.isNotEmpty() && !isNoun) return
        val root = Root(noun, RootType.NOUN, isNoun)
        visit(SearchState(root, pos = noun.length, segStart = 0, host = Host(noun, StemClass.NOUN), phase = Phase.NOUN, pred = null, prev = null, open = hidden))
    }

    private fun startForm(form: FormFact) {
        val lines = form.patterns.map { grammar.line(it) ?: return }
        val noun = lines.first().kind == Kind.PARTICLE
        val pos = lexicon.pos(form.lemma)
        val root = Root(
            form.lemma,
            if (noun) RootType.NOUN else RootType.PREDICATE,
            if (noun) Pos.NOUN in pos else Pos.VERB in pos || Pos.ADJ in pos,
        )
        val base = SearchState(
            root,
            pos = 0,
            segStart = 0,
            host = Host(form.lemma, StemClass.NOUN),
            phase = if (noun) Phase.NOUN else Phase.PRED,
            pred = if (noun) null else ctx(form.lemma),
            prev = if (noun) null else STEM,
        )
        applyForm(base, form, lines, 0)
    }

    /** A `form` fact: the surface stands for the lemma and these morphemes (마 = 말다 + -아/어/여). */
    private fun applyForm(base: SearchState, form: FormFact, lines: List<GrammarLine>, start: Int) {
        val end = start + form.surface.length
        val stemText = if (form.lemma.endsWith("다")) form.lemma.dropLast(1) else form.lemma
        val note = "$stemText + ${form.patterns.joinToString(" + ")} → ${form.surface}"
        // The allomorph the regular join would have used: 가 in 내가 (나 + 이/가), -아요 in 마요.
        val host = Host(stemText, if (form.lemma.endsWith("다")) StemClass.REGULAR else StemClass.NOUN)
        fun formOf(line: GrammarLine): String? {
            val head = line.variants.first().head
            val piece = when {
                line.kind == Kind.PARTICLE -> particlePieces(head, line, host).singleOrNull()
                head.marker == Marker.NONE -> head.piece
                else -> null
            } ?: return null
            val allomorph = Phonology.allomorph(host, piece)
            return when (line.kind) {
                Kind.PARTICLE, Kind.QUOTE -> allomorph
                Kind.PREFINAL -> "-$allomorph-"
                else -> "-$allomorph"
            }
        }
        val parts = lines.mapIndexed { i, line ->
            KoreanMorpheme(
                line.variants.first().display,
                line.kind,
                line,
                if (i == 0) form.surface else "",
                if (i == 0) note else null,
                end = end,
                form = if (i == 0) formOf(line) else null,
            )
        }
        val last = lines.last()
        val phase = when (last.kind) {
            Kind.PARTICLE -> if (last.particleCat == ParticleCat.YO) Phase.YO else Phase.PART
            Kind.FINAL -> Phase.FINAL
            Kind.CONN -> Phase.CONN
            Kind.ADN -> Phase.ADN
            Kind.NOM -> Phase.NOM
            else -> return
        }
        visit(
            base.copy(
                pos = end, segStart = start, host = Host(q.substring(start, end), StemClass.PLAIN), phase = phase,
                parts = base.parts + parts, prev = null, stack = lines.mapNotNull { it.particleCat },
                usedParticles = lines.filter { it.kind == Kind.PARTICLE }.toSet(), lastLine = last,
            ),
        )
    }

    /** A query that starts with an ending or particle (었습니다, 에서도). */
    private fun startHeadless() {
        val root = Root("", RootType.NONE, false)
        visit(SearchState(root, pos = 0, segStart = 0, host = Host("", StemClass.PLAIN), phase = Phase.PRED, pred = null, prev = null))
        visit(SearchState(root, pos = 0, segStart = 0, host = Host("", StemClass.NOUN), phase = Phase.PART, pred = null, prev = null))
    }

    // ---- the walk ---------------------------------------------------------------------------

    private fun visit(s: SearchState) {
        if (++steps > KoreanAnalyzer.MAX_STEPS || s.parts.size > KoreanAnalyzer.MAX_PARTS) return
        when (s.phase) {
            Phase.PRED -> predSteps(s)
            Phase.FINAL -> {
                accept(s)
                if (s.lastLine?.takesYo == true) yoStep(s)
                // 만 after a sentence ender (했다만, 합니다만); after a 해 / 해요 form it would be -지만.
                val level = s.lastLine?.level
                if (level != null) particleSteps(s, Scope.AUX, allowYo = false, ender = true)
                quoteSteps(s)
            }
            Phase.CONN -> {
                accept(s)
                if (s.lastLine?.takesYo == true) yoStep(s)
                if (s.lastLine?.takesParticles != false) particleSteps(s, Scope.AUX, allowYo = false)
                copulaStep(s)
            }
            Phase.NOM -> {
                accept(s)
                particleSteps(s, Scope.ALL)
                phraseSteps(s)
                copulaStep(s)
            }
            Phase.NOUN -> {
                if (s.parts.isNotEmpty()) accept(s)
                particleSteps(s, s.scope)
                if (s.scope == Scope.ALL) {
                    copulaStep(s)
                    quoteSteps(s)
                    phraseSteps(s)
                }
                if (s.root.type == RootType.NOUN && s.parts.isEmpty()) derivSteps(s)
            }
            Phase.PART -> {
                accept(s)
                particleSteps(s, s.scope)
                val last = s.stack.lastOrNull()
                if (s.scope == Scope.ALL) phraseSteps(s)
                if (s.scope == Scope.ALL && (last == ParticleCat.ADV || last == ParticleCat.AUX)) copulaStep(s)
            }
            Phase.QUOTE -> {
                accept(s)
                yoStep(s)
            }
            Phase.ADN, Phase.YO, Phase.ADV -> accept(s)
        }
    }

    private fun accept(s: SearchState) {
        if (s.pos <= 0 || s.pendingCopula || s.fusion != null || s.open) return
        if (s.parts.size > KoreanAnalyzer.MAX_PARTS || s.copulas > KoreanAnalyzer.MAX_COPULAS) return
        // Across a space, a reading ends inside a word only before a noun written onto its adnominal
        // ending (먹고 싶은것), and never inside a construction's own word (먹는 한약 is not -는 한).
        val cut = s.pos < q.length && Hangul.isSyllable(q[s.pos]) && q.lastIndexOf(' ', s.pos - 1) >= 0
        if (cut && (s.phase != Phase.ADN || s.pos <= s.fixedEnd)) return
        val lemma = s.root.lemma
        val predicate = s.root.type == RootType.PREDICATE
        val stemLength = if (predicate) lemma.length - 1 else lemma.length
        var written = 0
        var dropsRieul = false
        while (written < lemma.length && written < q.length) {
            val a = lemma[written]
            val b = q[written]
            // 모르 + 아 → 몰라: the ㄹ is the stem's own.
            val doubled = predicate && written == stemLength - 2 && lemma[written + 1] == '르' && Hangul.addFinal(a, 'ㄹ') == b
            if (a != b && !doubled) {
                // Only the ending may have changed the stem's last syllable: a vowel fused in
                // (보+아 → 봐, 하+여 → 해) or a consonant added (가+ㄹ → 갈). A stem that loses or
                // changes its own final consonant (알 → 아, 듣 → 들) is altered.
                if (!predicate || written != stemLength - 1) break
                // Every stem in ㄹ loses it before ㄴ, ㅂ, 시 and 오: 아는 has all of 알다, if the dictionary says it is a verb.
                dropsRieul = s.root.posConfirmed && Hangul.isSyllable(b) && Hangul.final(a) == 'ㄹ' && Hangul.withoutFinal(a) == Hangul.withoutFinal(b)
                if (endingOnly(a, b)) written++
                break
            }
            written++
        }
        val stemWritten = minOf(written, stemLength)
        val altered = stemLength - stemWritten
        val score = if (!predicate) written else stemWritten + if (altered == 0 || dropsRieul) 1 else 0
        out += KoreanParse(lemma, s.root.type, s.parts, s.pos, s.penalty, s.flags, s.root.posConfirmed, score, altered, fullForm(s))
    }

    /**
     * The text up to [s] with a quotative contraction undone: 간대도 → 간다고 해도, 간다 하지 → 간다고 하지.
     * Null when nothing contracted, and when two did: one word rarely has two, and half undone would mislead.
     */
    private fun fullForm(s: SearchState): String? {
        val i = s.parts.indexOfFirst { it.restore != null }
        if (i < 0 || s.parts.count { it.restore != null } > 1) return null
        return when (val restore = s.parts[i].restore!!) {
            is Restore.Insert -> q.substring(0, restore.at) + restore.text + q.substring(restore.at, s.pos)
            is Restore.Fused -> {
                // Spell 하 and every later morpheme again, the standard way (하+여도 → 해도, 하+더+ㄴ데 → 하던데).
                var host = Host("하", StemClass.HA)
                for (p in s.parts.subList(i + 1, s.parts.size)) {
                    val piece = p.piece ?: return null
                    val joined = Phonology.join(host, piece).filter { it.register == null }.minByOrNull { it.text.length } ?: return null
                    host = when (p.kind) {
                        Kind.PREFINAL -> Host(joined.text, StemClass.PLAIN, honSi = (p.line as? Prefinal)?.name == 시)
                        Kind.PARTICLE, Kind.QUOTE -> Host(joined.text, StemClass.NOUN)
                        else -> Host(joined.text, StemClass.PLAIN)
                    }
                }
                restore.prefix + host.text
            }
        }
    }

    /** [written] is [stem] with only an ending's vowel or consonant merged into it. */
    private fun endingOnly(stem: Char, written: Char): Boolean =
        Hangul.isSyllable(stem) && Hangul.isSyllable(written) && !Hangul.hasFinal(stem) &&
            Hangul.initial(stem) == Hangul.initial(written)

    // ---- endings ------------------------------------------------------------------------------

    private fun predSteps(s: SearchState) {
        for (line in grammar.predLines) {
            var allowed: Boolean? = null
            var soft = false
            for (variant in line.variants) {
                // The copula fuses with the ending's first syllable (의사 + -에요 → 의사예요), and a
                // contracted 하 may aspirate it (흔하 + 지 → 흔치).
                val own = variant.head.piece.anchor
                val fuses = when {
                    own == null || line.kind == Kind.PREFINAL || line is Quotative -> true
                    s.host.cls == StemClass.COPULA || s.host.copLike -> Hangul.initial(own) == 'ㅇ'
                    else -> s.host.cls == StemClass.HA && line.contractsHa
                }
                val anchor = if (fuses) null else own
                if (anchor != null && !anchored(anchor, s.segStart)) continue
                if (!variant.fixedWords.all { anchored(it, s.segStart) }) continue
                if (allowed == null) {
                    allowed = allowed(line, s) && !(s.pendingCopula && s.copulaHidden && !line.actsAsNoun)
                    soft = allowed && softMismatch(line, s)
                }
                if (!allowed) break
                for ((piece, markerCross) in headPieces(variant.head, line, s)) {
                    val cross = soft || markerCross
                    attach(s, line, variant, piece, cross, dropped = false)
                    if (line is Quotative && piece.body.length > 1 && piece.body.endsWith("고")) {
                        // A quotative's 고 may drop (간다 하지), and 하 may then fuse (간대도, 가련다).
                        val short = piece.copy(body = piece.body.dropLast(1))
                        attach(s, line, variant, short, cross, dropped = true)
                        fuse(s, line, variant, short, cross)
                    }
                }
            }
        }
    }

    /**
     * A quick filter: the piece's first full syllable occurs in the text, or does with a coda a
     * contracted particle added (지 in 먹진, 서 in 먹어선).
     */
    private fun anchored(anchor: Char, from: Int): Boolean {
        return (lastAt[anchor] ?: -1) >= from
    }

    /** Where each syllable last occurs in the text, with its coda and without. */
    private val lastAt: Map<Char, Int> = HashMap<Char, Int>().apply {
        q.forEachIndexed { i, c ->
            put(c, i)
            if (Hangul.isSyllable(c) && Hangul.hasFinal(c)) put(Hangul.withoutFinal(c), i)
        }
    }

    /** Hard conditions: `onlyAfter` / `notAfter`, a consonant before, pre-final order. */
    private fun allowed(line: GrammarLine, s: SearchState): Boolean {
        val ctx = s.pred
        if (ctx == null && line.kind == Kind.CONS) return false
        if (!spoken(line, s)) {
            line.onlyAfter?.let { after -> if (after.none { matches(it, s) }) return false }
            if (line.notAfter.any { matches(it, s) }) return false
        }
        if (line.onlyAfterConsonant && s.host.text.lastOrNull()?.let(Hangul::hasFinal) != true) return false
        // 해 달라, 해 다오, but not 해 달고.
        val takesOnly = (s.parts.lastOrNull()?.line as? Construction)?.takesOnly.orEmpty()
        if (takesOnly.isNotEmpty() && takesOnly.none(line.variants.first().head.piece.body::startsWith)) return false
        if (line is Prefinal && line.order <= s.order) return false
        // 나오니 is 나오다, not 나다 + -(으)오-.
        if (line is Prefinal && line.name == 오 && s.prev == STEM && lexicon.has(s.host.text.substringAfterLast(' ') + "오다")) return false
        if (line.kind == Kind.CONS && s.cons >= KoreanAnalyzer.MAX_CONS) return false
        return true
    }

    /** `colloquialAfter` lets [line] stand here. */
    private fun spoken(line: GrammarLine, s: SearchState): Boolean = line.colloquialAfter.any { matches(it, s) }

    /** Whether [token] came right before: [STEM], a pre-final's name, or a lemma (`이다` is the copula). */
    private fun matches(token: String, s: SearchState): Boolean {
        if (token == STEM) return s.prev == STEM
        if (token == 시 && s.prev == STEM && s.host.honSi) return true
        if (token.length >= 2 && token.endsWith("다") && Hangul.allSyllables(token)) {
            val ctx = s.pred ?: return false
            // 선생님이시라서: -(으)시- does not hide the copula.
            if (s.prev != STEM && !(s.prev == 시 && token in COPULA)) return false
            return if (token == "이다") ctx.copula && ctx.lemma == "이다" else ctx.lemma == token || ctx.lemma.endsWith(token)
        }
        return s.prev != null && (s.prev == token || grammar.countsAs[s.prev] == token)
    }

    /** A verb / adj / exist condition the predicate's part-of-speech evidence contradicts. */
    private fun softMismatch(line: GrammarLine, s: SearchState): Boolean {
        if (line.usedWith.isEmpty()) return false
        val ctx = s.pred ?: return false
        if (ctx.copula) return true
        val ok = (Cat.VERB in line.usedWith && ctx.verb) ||
            (Cat.ADJ in line.usedWith && ctx.adj) ||
            (Cat.EXIST in line.usedWith && ctx.exist)
        return !ok && ctx.posKnown
    }

    /**
     * The pieces a head may take here, each with whether it contradicts the predicate's category.
     * The verb-present markers pick 는 / 느 / ㄴ forms for a present verb and the plain form
     * otherwise; with no evidence both are tried.
     */
    private fun headPieces(head: Head, line: GrammarLine, s: SearchState): List<Pair<Piece, Boolean>> {
        val body = head.piece.body
        val verbal: Piece
        val plain: Piece
        when (head.marker) {
            Marker.NEUN_N -> {
                verbal = if (Phonology.takesNeun(s.host)) Piece(Lead.PLAIN, "는$body") else Piece(Lead.CODA, "ㄴ$body")
                plain = Piece(Lead.PLAIN, body)
            }
            Marker.NEUN -> {
                verbal = Piece(Lead.PLAIN, "는$body")
                plain = Piece(Lead.PLAIN, body)
            }
            Marker.NEU -> {
                verbal = Piece(Lead.PLAIN, "느$body")
                plain = Piece(Lead.PLAIN, body)
            }
            Marker.NEU_EU -> {
                verbal = Piece(Lead.PLAIN, "느$body")
                plain = Piece(Lead.EPEN, body)
            }
            Marker.EU_N_NEUN -> {
                verbal = Piece(Lead.PLAIN, "는$body")
                plain = Piece(Lead.EPEN, "ㄴ$body")
            }
            else -> return listOf(head.piece to false)
        }
        val prev = s.prev
        if (head.marker.neunAfter.any { matches(it, s) }) return listOf(verbal to false)
        if (prev != null && prev in grammar.tense) return listOf(plain to false)
        val ctx = s.pred ?: return listOf(verbal to false, plain to false)
        return when {
            ctx.copula -> listOf(plain to false)
            // 있다 / 없다 take 는 forms (있는데, 있느냐, 있는군 or 있군), but 있다 rather than 있는다.
            ctx.exist -> when (head.marker) {
                Marker.NEUN_N -> listOf(plain to false, verbal to true)
                Marker.NEUN -> listOf(verbal to false, plain to false)
                else -> listOf(verbal to false, plain to true)
            }
            ctx.verb && !ctx.adj -> listOf(verbal to false, plain to true)
            ctx.adj && !ctx.verb -> listOf(plain to false, verbal to true)
            else -> listOf(verbal to false, plain to false)
        }
    }

    private fun attach(s: SearchState, line: GrammarLine, variant: Variant, piece: Piece, cross: Boolean, dropped: Boolean) {
        // Endings a later join may rewrite: 시 in 가세요, and those a contracted particle follows
        // (먹진 = 먹지 + ㄴ, 먹어선, 먹긴, 먹길; 먹진 않다 before a junction).
        val tentative = if (variant.rest.isEmpty()) line.kind in REWRITABLE else variant.rest.first() is Segment.Junction
        // A dropped 고 is still part of the construction's name: 간다 하지 shows -ㄴ다고 하다.
        val named = if (dropped) piece.copy(body = piece.body + "고") else piece
        val spoken = if (spoken(line, s)) Register.COLLOQUIAL else null
        for (r in realize(s, piece, tentative, line.contractsHa)) {
            val register = worst(r.register, variant.register, line.register, spoken)
            val base = commit(s, r, cross, listOfNotNull(r.register, variant.register, line.register, spoken))
            val allomorph = Phonology.allomorph(s.host, named, r.register)
            if (variant.rest.isEmpty()) {
                val note = variant.noted(if (s.fusion != null) null else r.note)
                val form = if (line.kind == Kind.PREFINAL) "-$allomorph-" else "-$allomorph"
                val part = KoreanMorpheme(variant.display, line.kind, line, r.realized, note, register, end = r.end, form = form, piece = piece)
                finish(base.copy(parts = base.parts + part), line, r.text)
            } else {
                val note = variant.noted(if (dropped) "고 omitted" else r.note)
                val restore = if (dropped) Restore.Insert(r.end, "고") else null
                segments(base.copy(host = Host(r.text, StemClass.PLAIN)), ConstructionMatch(line, variant, r.start, register, note, dropped, head = allomorph, restore = restore), 0)
            }
        }
    }

    /** A quotative with 고 dropped whose 하 fuses into the next ending: 간다 + 해도 → 간대도. */
    private fun fuse(s: SearchState, line: Quotative, variant: Variant, piece: Piece, cross: Boolean) {
        if (s.cons >= KoreanAnalyzer.MAX_CONS) return
        for (r in realize(s, piece, tentative = true)) {
            val last = r.text.last()
            if (!Hangul.isSyllable(last) || Hangul.hasFinal(last)) continue
            val base = commit(s, r, cross, listOfNotNull(r.register, variant.register, line.register))
            val head = Phonology.allomorph(s.host, piece.copy(body = piece.body + "고"), r.register)
            val form = ConstructionMatch(line, variant, r.start, null, null, dropped = true, head = head).label(head)
            val restore = Restore.Fused(q.substring(0, s.segStart) + r.text + "고 ")
            val part = KoreanMorpheme(
                variant.display, line.kind, line, r.realized, variant.spelling, worst(r.register, variant.register, line.register),
                lookup = listOf("하다"), end = r.end, form = form, restore = restore,
            )
            val fused = base.copy(parts = base.parts + part, cons = s.cons + 1, fusion = Fusion(r.end - 1, last))
            visit(fused.enter(ctx("하다"), Host(r.text, StemClass.FUSED_HA)))
        }
    }

    /** After a one-piece line: where the word may go next. */
    private fun finish(s: SearchState, line: GrammarLine, text: String) {
        val host = Host(text, StemClass.PLAIN)
        when (line) {
            is Prefinal -> visit(s.copy(host = host.copy(honSi = line.name == 시), phase = Phase.PRED, prev = line.name, order = line.order))
            is Final -> visit(s.copy(host = host, phase = Phase.FINAL, prev = null, lastLine = line))
            is Connective -> visit(s.copy(host = host, phase = Phase.CONN, prev = null, lastLine = line))
            is Adnominal -> visit(s.copy(host = host, phase = Phase.ADN, prev = null))
            is Nominalizer -> visit(s.copy(host = host, phase = Phase.NOM, prev = null, stack = emptyList(), scope = Scope.ALL, usedParticles = emptySet()))
            else -> Unit
        }
        if (line.actsAsNoun) asNoun(s.copy(prev = null, lastLine = line), text, grammar.notAfterClause)
    }

    /** A clause or a noun that ends an ending goes on as a noun, with any particle but [blocked] and the copula. */
    private fun asNoun(s: SearchState, text: String, blocked: Set<GrammarLine>) {
        visit(s.copy(host = Host(text, StemClass.NOUN), phase = Phase.NOUN, stack = emptyList(), scope = Scope.ALL, usedParticles = blocked))
    }

    // ---- multi-word lines -------------------------------------------------------------------

    private fun segments(s: SearchState, b: ConstructionMatch, idx: Int) {
        val rest = b.variant.rest
        if (idx == rest.size) {
            // A multi-word connective ends on a word: 먹기 때문에.
            if (b.line.kind != Kind.CONN && b.line.kind != Kind.PHRASE) return
            val word = if (s.open) s.host.text else q.substring(s.segStart, s.pos)
            val part = b.part(q.substring(b.start, s.pos), s.pos, emptyList())
            val done = s.copy(prev = null, parts = s.parts + part, lastLine = b.line)
            visit(done.copy(host = Host(word, StemClass.PLAIN), phase = Phase.CONN))
            // The clause as a noun: 먹기 위해서였다.
            if (b.line.actsAsNoun) asNoun(done, word, grammar.notAfterClause)
            // One that ends in a noun goes on as the noun: 갈 때다, 갈 때야, 먹은 후에도.
            nounEnd(b)?.let { asNoun(done, word, it) }
            return
        }
        when (val seg = rest[idx]) {
            is Segment.Junction -> junction(s, b, idx)
            is Segment.Literal -> literal(s, b, idx, seg.text)
            is Segment.Pred -> predSegment(s, b, seg)
            Segment.Copula -> copulaSegment(s, b)
        }
    }

    /**
     * For a line that `endsInNoun`, spelled with its noun last (`-(으)ㄹ 때`, `-기 전` beside `-기 전에`),
     * the particles the line's other spellings already write (에 of -기 전에), which may not
     * follow the noun again; null when the noun does not end this spelling.
     */
    private fun nounEnd(b: ConstructionMatch): Set<GrammarLine>? {
        if (!b.line.endsInNoun) return null
        val ends = b.line.variants.mapNotNull { (it.rest.lastOrNull() as? Segment.Literal)?.text }
        val noun = ends.minByOrNull { it.length } ?: return null
        if ((b.variant.rest.lastOrNull() as? Segment.Literal)?.text != noun) return null
        val written = ends.filter { it.length > noun.length && it.startsWith(noun) }.map { it.substring(noun.length) }.toSet()
        return grammar.particles.filter { line -> line.variants.any { v -> v.head.piece.body in written || v.head.pair?.toList().orEmpty().any { it in written } } }.toSet()
    }

    /**
     * A fixed word of a construction (수, 거). Before a junction, or at the end of a connective, it
     * may hide a contracted particle in its last syllable (갈 순 없다 = 수 + ㄴ, 먹기 전엔 = 전에 + ㄴ),
     * which the particles there must then supply.
     */
    private fun literal(s: SearchState, b: ConstructionMatch, idx: Int, text: String) {
        val end = s.pos + text.length
        if (end > q.length) return
        if (q.startsWith(text, s.pos)) {
            segments(s.copy(pos = end, fixedEnd = end, host = Host(q.substring(s.segStart, end), StemClass.NOUN)), b, idx + 1)
            return
        }
        val bare = text.last()
        val seen = q[end - 1]
        val endsLine = idx == b.variant.rest.lastIndex && b.line.kind == Kind.CONN
        val hidden = (endsLine || b.variant.rest.getOrNull(idx + 1) is Segment.Junction) &&
            q.regionMatches(s.pos, text, 0, text.length - 1) && Hangul.isSyllable(bare) && !Hangul.hasFinal(bare) &&
            Hangul.hasFinal(seen) && Hangul.withoutFinal(seen) == bare && Hangul.final(seen) in HIDING_CODAS
        if (hidden) segments(s.copy(pos = end, fixedEnd = end, host = Host(q.substring(s.segStart, s.pos) + text, StemClass.NOUN), open = true), b, idx + 1)
    }

    private fun junction(s: SearchState, b: ConstructionMatch, idx: Int) {
        if (s.junctions >= KoreanAnalyzer.MAX_JUNCTIONS) return
        crossJunction(s, b, idx)
        // Nothing stands between an ending and a predicate written onto it: 먹어도 지다 is no -아/어/여지다.
        val scope = if (b.dropped || (idx == 0 && b.tight(idx))) null else junctionScope(b, idx)
        if (scope != null) junctionParticles(s, b, idx, scope, depth = 0)
    }

    /**
     * Which particles a junction takes, from what is to its left: after a noun (수 after -(으)ㄹ,
     * -기) any; after a connective (-아/어/여, -고) only 보조사 and the particles whose
     * `afterConnectives` names it (먹지를 않다, 먹지가 않다); after an adnominal (-(으)ㄴ, -는) or a word that is no noun (안 in -(으)면 안 되다) none.
     */
    private fun junctionScope(b: ConstructionMatch, idx: Int): Scope? {
        // 와는 달리, 로만 인해: 보조사 after the particle, nothing after a later word.
        if (b.line.kind == Kind.PHRASE) return if (idx == 0) Scope.AUX else null
        val piece = b.variant.head.piece
        val body = piece.body
        val adnominal = piece.lead != Lead.VOWEL && (body == "는" || body == "던" || body == "ㄴ" || body == "ㄹ")
        val nominal = piece.lead != Lead.VOWEL && (body.endsWith("기") || body == "ㅁ")
        if (idx > 0 && b.variant.rest[idx - 1] is Segment.Literal) return if (adnominal || nominal) Scope.ALL else null
        return when {
            piece.lead == Lead.VOWEL -> Scope.AUX
            // 싸다는 말 is a quotation, not -다 말다.
            adnominal || body.endsWith("다") -> null
            nominal -> Scope.ALL
            else -> Scope.AUX
        }
    }

    private fun junctionParticles(s: SearchState, b: ConstructionMatch, idx: Int, scope: Scope, depth: Int) {
        if (depth >= 2) return
        val host = Host(s.host.text, StemClass.NOUN)
        val probe = s.copy(host = host)
        // -아/어/여 alone may have fused into the stem (가+아 → 가): no particle is written into that syllable.
        val head = b.variant.head.piece
        val fusedHead = idx == 0 && head.lead == Lead.VOWEL && head.body.isEmpty() && head.jong == Hangul.NONE
        for (line in grammar.particles) {
            val cat = line.particleCat
            if (cat == ParticleCat.YO || cat == ParticleCat.VOC || cat == ParticleCat.GEN || line.onlyAfterSentence) continue
            if (!particleAllowed(line, cat, s, scope, host.text, b.variant.head.piece.written)) continue
            for (variant in line.variants) {
                for (piece in particlePieces(variant.head, line, host)) {
                    for (r in realize(probe, piece, tentative = true)) {
                        if (r.end < s.pos || r.text == host.text || (r.end == s.pos && fusedHead)) continue
                        val next = commit(s, r, false, listOfNotNull(r.register, variant.register, line.register))
                        val ordinal = b.ordinal(idx)
                        val register = worst(r.register, variant.register, line.register)
                        val built = if (r.end == s.pos) {
                            // A particle written as a coda (순 = 수 + ㄴ, 진 = 지 + ㄴ): it rewrites the last syllable.
                            val syllable = r.text.last()
                            val written = b.inserted[ordinal]
                            val inner = KoreanMorpheme(variant.display, Kind.PARTICLE, line, syllable.toString(), variant.noted(r.note), register, end = r.end, form = Phonology.allomorph(host, piece), piece = piece)
                            if (written.isNullOrEmpty()) {
                                b.copy(codas = b.codas + (ordinal to syllable), inner = b.inner + inner)
                            } else {
                                b.copy(inserted = b.inserted + (ordinal to written.dropLast(1) + syllable), inner = b.inner + inner)
                            }
                        } else {
                            val text = q.substring(s.pos, r.end)
                            val inner = KoreanMorpheme(variant.display, Kind.PARTICLE, line, text, variant.noted(r.note), register, end = r.end, form = Phonology.allomorph(host, piece), piece = piece)
                            b.copy(inserted = b.inserted + (ordinal to (b.inserted[ordinal].orEmpty() + text)), inner = b.inner + inner)
                        }
                        val s2 = next.copy(host = Host(r.text, StemClass.NOUN), stack = s.stack + cat, usedParticles = s.usedParticles + line)
                        crossJunction(s2, built, idx)
                        junctionParticles(s2, built, idx, scope, depth + 1)
                    }
                }
            }
        }
    }

    /** The optional space of a junction; the next segment starts after it. */
    private fun crossJunction(s: SearchState, b: ConstructionMatch, idx: Int) {
        if (s.open) return
        var p = s.pos
        if (p < q.length && q[p] == ' ') p++
        if (p >= q.length) return
        segments(s.copy(pos = p, segStart = p, junctions = s.junctions + 1, stack = emptyList(), usedParticles = emptySet()), b, idx + 1)
    }

    private fun predSegment(s: SearchState, b: ConstructionMatch, seg: Segment.Pred) {
        val start = s.pos
        if (start >= q.length) return
        // No form changes a word's first consonant, so most auxiliaries need no look in the dictionary.
        if (!Hangul.isSyllable(q[start]) || Hangul.initial(q[start]) != Hangul.initial(seg.lemma.first())) return
        // 집 나간 is 집 + 나가다, not 집 나다 + -아/어/여 가다.
        if (s.parts.isEmpty() && ' ' in s.root.lemma && lexicon.has(q.substring(s.root.lemma.lastIndexOf(' ') + 1, start) + seg.lemma)) return
        // 들고 나가다 is 들고 + 나가다, not -고 나다 + -아/어/여 가다.
        val joined = if (s.predStart >= 0 && s.cons > 0) q.substring(s.predStart, start) + seg.lemma else null
        if (joined != null && ' ' !in joined && lexicon.has(joined)) return
        // Shown with the auxiliary's stem (어버리, 어만 가): a later ending may rewrite its last syllable (리+었 → 렸).
        val part = b.part(q.substring(b.start, start) + seg.stem, start, listOf(seg.lemma))
        val ctx = ctx(seg.lemma).let { if ((b.line as? Construction)?.sameCategory == true) it.like(s.pred) else it }
        val base = s.copy(segStart = start, predStart = start, parts = s.parts + part, cons = s.cons + 1, fixedEnd = start + seg.stem.length).enter(ctx)
        // The citation form: 잊어 가다 is 잊다 + -아/어/여 가다, with no further ending.
        if (q.startsWith(seg.lemma, start)) accept(base.copy(pos = start + seg.lemma.length))
        for (r in grammar.stemClasses.readings(seg.lemma, lexicon)) visit(base.reading(seg.stem, r))
        for (form in facts.forms) {
            if (form.lemma != seg.lemma || !q.startsWith(form.surface, start)) continue
            val lines = form.patterns.map { grammar.line(it) }
            if (lines.any { it == null }) continue
            applyForm(base, form, lines.filterNotNull(), start)
        }
    }

    /** A construction that ends in the copula: `-고 난리(이)다`. Its label already shows (이)다. */
    private fun copulaSegment(s: SearchState, b: ConstructionMatch) {
        if (s.copulas >= KoreanAnalyzer.MAX_COPULAS) return
        val noun = q.substring(s.segStart, s.pos)
        val literal = (b.variant.rest.lastOrNull { it is Segment.Literal } as? Segment.Literal)?.text
        val part = b.part(q.substring(b.start, s.pos), s.pos, listOfNotNull(literal))
        // The citation form: 하고 난리이다 / 하고 난리다.
        val citation = when {
            q.startsWith("이다", s.pos) -> "이다"
            Hangul.endsWithVowel(noun) && q.startsWith("다", s.pos) -> "다"
            else -> null
        }
        if (citation != null) accept(s.copy(pos = s.pos + citation.length, parts = s.parts + part))
        visit(s.copy(parts = s.parts + part, cons = s.cons + 1, copulas = s.copulas + 1).enter(COPULA_CTX, Host(noun + "이", StemClass.COPULA)))
    }

    // ---- nouns, particles, the copula ---------------------------------------------------------

    private fun copulaStep(s: SearchState) {
        if (s.copulas >= KoreanAnalyzer.MAX_COPULAS) return
        if ((s.parts.lastOrNull()?.line as? Suffix)?.takesCopula == false) return
        // Only a bare noun may hide the copula's coda ending in its last syllable (친군데).
        if (s.open && s.phase != Phase.NOUN && s.phase != Phase.PART) return
        val text = s.host.text
        if (text.isEmpty()) return
        val copula = s.copy(
            pendingCopula = true,
            copulaWritten = s.phase == Phase.CONN,
            copulaHidden = s.open && s.phase == Phase.PART,
            copulaWhole = s.host.text.takeIf { s.lastLine?.actsAsNoun == true },
            copulas = s.copulas + 1,
        )
        visit(copula.enter(COPULA_CTX, Host(text + "이", StemClass.COPULA)))
    }

    private fun yoStep(s: SearchState) {
        if (s.open) return
        val host = Host(s.host.text, StemClass.NOUN)
        val line = grammar.yo
        val variant = line.variants.first()
        val piece = variant.head.piece
        for (r in realize(s.copy(host = host), piece)) {
            if (r.end <= s.pos) continue
            val next = commit(s, r, false, listOfNotNull(r.register, line.register))
            visit(
                next.copy(
                    host = Host(r.text, StemClass.NOUN),
                    phase = Phase.YO,
                    parts = next.parts + KoreanMorpheme(
                        variant.display, Kind.PARTICLE, line, r.realized, r.note, worst(r.register, line.register),
                        end = r.end, form = Phonology.allomorph(host, piece), piece = piece,
                    ),
                ),
            )
        }
    }

    private fun particleSteps(s: SearchState, scope: Scope, allowYo: Boolean = true, ender: Boolean = false) {
        val hostText = s.host.text
        val host = Host(hostText, StemClass.NOUN)
        val probe = s.copy(host = host)
        for (line in grammar.particles) {
            val cat = line.particleCat
            val follows = if (ender) line.onlyAfterSentence || (line.afterSentence && s.lastLine?.casual != true) else !line.onlyAfterSentence
            if (!follows) continue
            // Nothing follows a contracted particle: 눈에 is not 누 + ㄴ + 에.
            if (cat != ParticleCat.YO && s.parts.lastOrNull()?.line?.shortFor != null) continue
            if (cat == ParticleCat.YO && !allowYo) continue
            if (!particleAllowed(line, cat, s, scope, hostText)) continue
            if (cat == ParticleCat.VOC && (s.parts.any { it.label != "들" } || hostText.length < line.minSyllables)) continue
            for (variant in line.variants) {
                for (piece in particlePieces(variant.head, line, host)) {
                    // Tentative: a contracted particle may follow and rewrite the last syllable (에게 + ㄴ → 에겐).
                    for (r in realize(probe, piece, tentative = cat != ParticleCat.YO)) {
                        if (r.end < s.pos || r.text == hostText) continue
                        val next = commit(s, r, false, listOfNotNull(r.register, variant.register, line.register))
                            .let { if (cat == ParticleCat.VOC) it.flagged(Flag.VOCATIVE) else it }
                        val part = KoreanMorpheme(
                            variant.display, Kind.PARTICLE, line, r.realized, variant.noted(r.note), worst(r.register, variant.register, line.register),
                            end = r.end, form = Phonology.allomorph(host, piece), piece = piece,
                        )
                        visit(
                            next.copy(
                                host = Host(r.text, StemClass.NOUN),
                                // Nothing follows a particle after a sentence ender.
                                phase = if (cat == ParticleCat.YO || ender) Phase.YO else Phase.PART,
                                parts = next.parts + part,
                                stack = s.stack + cat,
                                usedParticles = s.usedParticles + line,
                                scope = scope,
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Whether particle [line] may follow [hostText] here: in [scope] (보조사 alone after a
     * connective, and 을/를 or ㄹ too after -지), not twice, in stacking order, and in the shape
     * it needs (을랑 after a consonant: 먹어을랑 is no word).
     */
    private fun particleAllowed(line: Particle, cat: ParticleCat, s: SearchState, scope: Scope, hostText: String, connective: String? = null): Boolean {
        val inScope = when (scope) {
            Scope.ALL -> true
            Scope.AUX -> cat == ParticleCat.AUX || cat == ParticleCat.YO || (connective != null && "-$connective" in grammar.afterConnectives(line))
        }
        if (!inScope || line in s.usedParticles || !stackAllows(s.stack, cat)) return false
        if ((s.parts.lastOrNull()?.line as? Particle)?.endsWord == true) return false
        if (!line.onlyAfterConsonant && !line.onlyAfterVowel) return true
        val last = hostText.lastOrNull()
        return last != null && Hangul.isSyllable(last) && line.onlyAfterConsonant == Hangul.hasFinal(last)
    }

    /** ㄹ for 을/를, ㄴ for 은/는. */
    private fun contractedParticle(head: Head): Particle? {
        val (consonant, vowel) = head.pair ?: return null
        return grammar.particles.firstOrNull { it.shortFor == "$consonant/$vowel" }
    }

    /** Grammar that starts with a particle: 학교에 대해, 너를 위해, 그런데도 불구하고. */
    private fun phraseSteps(s: SearchState) {
        if (s.cons >= KoreanAnalyzer.MAX_CONS || s.parts.lastOrNull()?.line?.shortFor != null) return
        if (!stackAllows(s.stack, ParticleCat.ADV)) return
        val host = Host(s.host.text, StemClass.NOUN)
        val probe = s.copy(host = host)
        // 걸 가지고 is 거 + 를 가지고: only the contracted particle fits a noun written with a final consonant.
        val contracts = s.root.lemma == host.text && facts.contractedBeforePhrases.any(host.text::endsWith)
        if (s.open && !contracts) return
        for (line in grammar.phrases) {
            for (variant in line.variants) {
                val short = if (contracts) contractedParticle(variant.head) else null
                val pieces = if (s.open) emptyList() else particlePieces(variant.head, line, host)
                for (piece in pieces + listOfNotNull(short?.variants?.first()?.head?.piece)) {
                    val contracted = piece !in pieces
                    for (r in realize(probe, piece, tentative = true)) {
                        // A contracted particle adds no syllable, only a final consonant.
                        val written = if (contracted) r.text != host.text else r.end > s.pos
                        if (!written) continue
                        val spoken = short?.register?.takeIf { contracted }
                        val next = commit(s, r, false, listOfNotNull(r.register, variant.register, line.register, spoken))
                        val register = worst(r.register, variant.register, line.register, spoken)
                        val head = Phonology.allomorph(host, piece)
                        val match = ConstructionMatch(line, variant, r.start, register, variant.noted(r.note), dropped = false, head = head)
                        val joined = next.copy(host = Host(r.text, StemClass.PLAIN), stack = emptyList(), usedParticles = emptySet())
                        segments(joined, match, 0)
                    }
                }
            }
        }
    }

    /** Direct-quote markers after a sentence or a noun: 바빠라고, 선생님이라고. */
    private fun quoteSteps(s: SearchState) {
        if (s.quotes >= KoreanAnalyzer.MAX_QUOTES || s.open) return
        val host = Host(s.host.text, StemClass.NOUN)
        val probe = s.copy(host = host)
        for (line in grammar.quotes) {
            for (variant in line.variants) {
                for (piece in particlePieces(variant.head, line, host)) {
                    for (r in realize(probe, piece)) {
                        if (r.end <= s.pos) continue
                        val next = commit(s, r, false, listOfNotNull(r.register, variant.register, line.register))
                        val part = KoreanMorpheme(
                            variant.display, Kind.QUOTE, line, r.realized, variant.noted(r.note), worst(r.register, variant.register, line.register),
                            end = r.end, form = Phonology.allomorph(host, piece), piece = piece,
                        )
                        visit(
                            next.copy(
                                host = Host(r.text, StemClass.NOUN),
                                phase = Phase.QUOTE,
                                parts = next.parts + part,
                                quotes = s.quotes + 1,
                                stack = emptyList(),
                                lastLine = null,
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Productive derivation from a noun headword, only when the derived word is not itself a
     * headword: 공주 + -답다 → 공주다워요. The suffix decides the conjugation class.
     */
    private fun derivSteps(s: SearchState) {
        val noun = s.root.lemma
        if (s.open || s.segStart != 0 || s.pos != noun.length || s.pos >= q.length) return
        for (line in grammar.suffixes) {
            if (line.onlyAfterConsonant && !Hangul.hasFinal(noun.last())) continue
            val variant = line.variants.first()
            val suffix = variant.head.piece.body
            val next = q[s.pos]
            if (!Hangul.isSyllable(next) || Hangul.initial(next) != Hangul.initial(suffix[0])) continue
            val part = KoreanMorpheme(variant.display, Kind.DERIV, line, "", end = s.pos, form = variant.display)
            if (suffix.endsWith("다")) {
                val lemma = noun + suffix
                if (lexicon.has(lemma)) continue
                var st = s.copy(
                    pos = 0,
                    host = Host(noun + suffix.dropLast(1), line.conjugation ?: StemClass.REGULAR),
                    phase = Phase.PRED,
                    pred = PredCtx(lemma, verb = Cat.VERB in line.makes, adj = Cat.ADJ in line.makes, exist = false, copula = false),
                    prev = STEM,
                    parts = listOf(part),
                ).flagged(Flag.DERIVED)
                if (line.expects != null && !lexicon.has(noun + line.expects)) st = st.flagged(Flag.UNATTESTED)
                if (q.startsWith(suffix, s.pos)) accept(st.copy(pos = s.pos + suffix.length))
                visit(st)
            } else if (q.startsWith(suffix, s.pos)) {
                val end = s.pos + suffix.length
                val derived = listOf(part.copy(realized = suffix, end = end))
                if (Cat.NOUN in line.makes) {
                    // A noun stays a noun (번 + -씩), so particles and the copula may follow.
                    if (lexicon.has(noun + suffix)) continue
                    visit(s.copy(pos = end, host = Host(noun + suffix, StemClass.NOUN), parts = derived).flagged(Flag.DERIVED))
                } else {
                    visit(s.copy(pos = end, phase = Phase.ADV, parts = derived).flagged(Flag.DERIVED))
                }
            }
        }
    }

    private fun stackAllows(stack: List<ParticleCat>, cat: ParticleCat): Boolean {
        if (stack.size >= 3) return false
        val prev = stack.lastOrNull() ?: return true
        if (prev == ParticleCat.GEN || prev == ParticleCat.YO || prev == ParticleCat.VOC) return false
        return when (cat) {
            // 의 also follows 와/과 (너와의 약속).
            ParticleCat.GEN -> prev == ParticleCat.ADV || prev == ParticleCat.AUX || prev == ParticleCat.CONJ
            ParticleCat.CASE, ParticleCat.CONJ, ParticleCat.ADV -> prev == ParticleCat.ADV || prev == ParticleCat.AUX
            // A 보조사 replaces structural case rather than following it: 책도, never 책을도.
            ParticleCat.AUX -> prev != ParticleCat.CASE
            ParticleCat.YO -> true
            ParticleCat.VOC -> prev == ParticleCat.AUX
        }
    }

    /** A particle's form after [host]: 이 or 가, 이나 or 나; both after a non-Hangul word. */
    private fun particlePieces(head: Head, line: GrammarLine, host: Host): List<Piece> {
        val last = host.text.lastOrNull()
        val known = last != null && Hangul.isSyllable(last)
        val consonant = known && Hangul.hasFinal(last)
        return when (head.marker) {
            Marker.PAIR -> {
                val (a, b) = head.pair!!
                val afterConsonant = if (line.vowelFirst) b else a
                val afterVowel = if (line.vowelFirst) a else b
                when {
                    !known -> listOf(afterConsonant, afterVowel)
                    consonant -> listOf(afterConsonant)
                    else -> listOf(afterVowel)
                }.map { Piece(Lead.PLAIN, it) }
            }
            Marker.I -> {
                val body = head.piece.body
                when {
                    !known -> listOf("이$body", body)
                    consonant -> listOf("이$body")
                    else -> listOf(body)
                }.map { Piece(Lead.PLAIN, it) }
            }
            else -> listOf(head.piece)
        }
    }

    // ---- realization ------------------------------------------------------------------------

    /**
     * Every way [piece] joins the host that still matches the text. With [tentative] the last
     * syllable may differ from the input in all but its initial, for an ending the next one fuses
     * with (가시 + 어요 → 가세요, 간다 + 해도 → 간대도); the next join must then match exactly. A
     * contracted 하 (생각지, 흔치) only with [haContracts], from a line that `contractsHa`.
     */
    private fun realize(s: SearchState, piece: Piece, tentative: Boolean = false, haContracts: Boolean = false): List<Realization> {
        val host = s.host
        val joined = Phonology.join(host, piece)
        if (joined.isEmpty()) return emptyList()
        val out = ArrayList<Realization>(2)
        for (j in joined) {
            val t = j.text
            if (t.isEmpty() || (j.haContracted && !haContracts)) continue
            if (s.pendingCopula && s.copulaWritten && j.unwritten) continue
            if (s.pendingCopula && s.copulaHidden && !j.unwritten) continue
            if (s.pendingCopula && j.unwritten && s.copulaWhole != null && !t.startsWith(s.copulaWhole)) continue
            val exact = q.startsWith(t, s.segStart)
            if (!exact && !(tentative && openTail(t, s.segStart))) continue
            val d = commonPrefix(host.text, t)
            val appended = if (d >= host.text.length) t.substring(host.text.length) else null
            val note = when {
                j.unwritten -> null
                j.note != null -> j.note
                host.text.isEmpty() -> null
                appended != null && naive(piece, appended) -> null
                else -> {
                    val k = minOf(d, host.text.length - 1)
                    "${host.text.substring(k)}+${piece.written} → ${t.substring(k)}"
                }
            }
            val from = minOf(d, t.length)
            out += Realization(s.segStart + from, s.segStart + t.length, t, t.substring(from), note, j.register, j.unwritten, piece, !exact)
        }
        return out
    }

    /** [t] matches the input at [start] but for an open last syllable with the same initial. */
    private fun openTail(t: String, start: Int): Boolean {
        val end = start + t.length
        if (end > q.length || !q.regionMatches(start, t, 0, t.length - 1)) return false
        val a = t.last()
        val b = q[end - 1]
        return Hangul.isSyllable(a) && Hangul.isSyllable(b) && !Hangul.hasFinal(a) && Hangul.initial(a) == Hangul.initial(b)
    }

    /** Whether [appended] is the piece simply written after the host (no note needed). */
    private fun naive(piece: Piece, appended: String): Boolean = when (piece.lead) {
        Lead.PLAIN -> appended == piece.body
        Lead.EPEN -> appended == piece.body || appended == withEu(piece.body)
        Lead.SEU -> appended == "습" + piece.body.drop(1)
        Lead.VOWEL -> appended.isNotEmpty() && Hangul.isSyllable(appended[0]) && Hangul.initial(appended[0]) == 'ㅇ' &&
            Hangul.vowel(appended[0]) in "ㅏㅓㅕ" && Hangul.final(appended[0]) == piece.jong && appended.drop(1) == piece.body
        Lead.CODA -> false
    }

    private fun withEu(body: String): String {
        val first = body.first()
        return if (Hangul.isJamo(first)) Hangul.syllable('ㅇ', 'ㅡ', first) + body.drop(1) else "으$body"
    }

    /**
     * Moves the walk past a realization: records the copula part a previous step left pending
     * and the contraction note of a fused quotative, and adds the flags.
     */
    private fun commit(s: SearchState, r: Realization, cross: Boolean, registers: List<Register>): SearchState {
        var parts = s.parts
        val fusion = s.fusion
        if (fusion != null && parts.isNotEmpty()) {
            val ha = Phonology.join(Host("하", StemClass.HA), r.piece).filter { it.register == null }.minByOrNull { it.text.length }?.text
                ?: ("하" + r.piece.written)
            val contracted = q.substring(fusion.at, r.end)
            val note = "${fusion.syllable}고 $ha → $contracted"
            val last = parts.last()
            parts = parts.dropLast(1) + last.copy(note = note)
        }
        if (s.pendingCopula) {
            val at = s.segStart + s.host.text.length - 1
            val written = if (!r.unwritten && at < r.end && q[at] == '이') "이" else ""
            parts = parts + KoreanMorpheme(
                "-이-",
                null,
                null,
                written,
                unwritten = r.unwritten,
                lookup = listOf("이다"),
                end = at + written.length,
                form = if (r.unwritten) "(이)" else "이",
            )
        }
        var penalty = s.penalty
        val flags = HashSet(s.flags)
        if (cross) {
            penalty += Flag.CROSS_CATEGORY.penalty
            flags += Flag.CROSS_CATEGORY
        }
        for (register in registers) {
            val f = Flag.of(register)
            penalty += f.penalty
            flags += f
        }
        return s.copy(pos = r.end, parts = parts, penalty = penalty, flags = flags, pendingCopula = false, fusion = null, open = r.tentative)
    }

    private fun commonPrefix(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }
}
