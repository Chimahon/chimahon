package chimahon.dictionary.ko

import chimahon.LookupResult
import chimahon.TermResult
import chimahon.dictionary.DeinflectionResult
import chimahon.dictionary.Deinflector
import java.text.Normalizer
import java.util.StringTokenizer

/**
 * Korean deinflector powered by the upstream `bee-san/hoshidicts` Korean ruleset
 * plus guarded modern, spoken, copula, and auxiliary extensions.
 *
 * Pipeline:
 * 1. Fast-path Unicode NFC normalization + full compound-Jamo disassembly (`disassembleFull`).
 * 2. Reversed-suffix trie + exact whole-word lookup with `Int` condition bitmask chaining
 *    and stem constraints (`stemMinLength`, `stemEndsWith`, `stemNotEndsWith`).
 * 3. Filtering of intermediate-only states (`isDictionaryForm = false`) before
 *    reassembling Jamo back into Hangul syllables (`assembleFull`).
 */
object KoreanDeinflector : Deinflector {

    private const val MAX_RESULTS = 200
    private const val MAX_DEPTH = 10
    private const val CHAIN_MASK = 1 shl 30

    private val CONDITIONS: List<Pair<String, Boolean>> = listOf(
        "v" to true,
        "adj" to true,
        "ida" to true,
        "p" to false,
        "f" to false,
        "eusi" to false,
        "euob" to false,
        "euo" to false,
        "sao" to false,
        "saob" to false,
        "sab" to false,
        "jaob" to false,
        "jao" to false,
        "do" to false,
        "n" to true,
        "pron" to true,
        "particle" to true,
        "-시" to false,
        "-었" to false,
        "-겠" to false,
        "-다" to false,
        "jab" to false,
    )

    private val conditionBits = CONDITIONS.mapIndexed { i, (name, _) -> name to (1 shl i) }.toMap()
    private val dictionaryFormMask = CONDITIONS.fold(0) { mask, (name, isDictionaryForm) ->
        if (isDictionaryForm) mask or conditionBits.getValue(name) else mask
    }

    /** Rules come from dictionaries, so an absent or unrecognized tag is inconclusive. */
    internal fun matchesRules(conditions: Int, rules: String): Boolean {
        if (conditions == 0 || rules.isEmpty()) return true
        val tokens = StringTokenizer(rules, " \t\n\r,")
        var known = false
        while (tokens.hasMoreTokens()) {
            val tag = when (val token = tokens.nextToken()) {
                "verb" -> "v"
                "adjective" -> "adj"
                "noun" -> "n"
                "pn", "pronoun" -> "pron"
                else -> token
            }
            val bit = conditionBits[tag] ?: continue
            if (bit and dictionaryFormMask == 0) continue
            if (bit and conditions != 0) return true
            known = true
        }
        return !known
    }

    /** One per matchLength scan. Shorter prefixes can reach the same lemma with different conditions. */
    internal class MatchFilter(private val query: (String) -> Array<TermResult>) {
        private val rulesByText = HashMap<String, List<String>>()

        /** The native existence probe has already succeeded. Only derived forms need an entry read. */
        fun accepts(candidate: DeinflectionResult): Boolean {
            if (candidate.conditionsOut == 0) return true
            val rules = rulesByText.getOrPut(candidate.text) { query(candidate.text).map { it.rules } }
            return rules.any { matchesRules(candidate.conditionsOut, it) }
        }
    }

    private class CompiledRule(
        val deinflected: String,
        val conditionsInMask: Int,
        val conditionsOutMask: Int,
        val stemMinLength: Int,
        val stemEndsWith: CharClassMatcher?,
        val stemNotEndsWith: CharClassMatcher?,
    ) {
        fun matchesStem(text: String, end: Int): Boolean {
            if (end < stemMinLength) return false
            if (end == 0) return stemEndsWith == null
            val last = text[end - 1]
            return stemEndsWith?.matches(last) != false && stemNotEndsWith?.matches(last) != true
        }
    }

    private class SuffixTrieNode {
        var children: HashMap<Char, SuffixTrieNode>? = null
        var mutableRules: ArrayList<CompiledRule>? = null
        var rules: Array<CompiledRule>? = null

        fun childOrCreate(ch: Char): SuffixTrieNode {
            val map = children ?: HashMap<Char, SuffixTrieNode>(4).also { children = it }
            return map.getOrPut(ch) { SuffixTrieNode() }
        }

        fun addRule(rule: CompiledRule) {
            val list = mutableRules ?: ArrayList<CompiledRule>(2).also { mutableRules = it }
            list.add(rule)
        }

        fun freeze() {
            mutableRules?.let { list ->
                if (list.isNotEmpty()) {
                    rules = list.toTypedArray()
                }
                mutableRules = null
            }
            children?.values?.forEach { it.freeze() }
        }
    }

    private class Engine(
        val suffixRoot: SuffixTrieNode,
        val wholeWordRules: Map<String, Array<CompiledRule>>,
    ) {
        data class State(val text: String, val conditions: Int, val depth: Int)

        private data class SeenKey(val text: String, val conditions: Int)

        fun deinflect(text: String): List<State> {
            if (text.isEmpty()) return emptyList()

            val queue = ArrayList<State>(32)
            val seen = HashSet<SeenKey>(64)
            queue.add(State(text, 0, 0))
            seen.add(SeenKey(text, 0))

            var index = 0
            while (index < queue.size && queue.size < MAX_RESULTS) {
                val current = queue[index++]
                if (current.depth >= MAX_DEPTH) continue

                // 1. Exact whole-word rules
                wholeWordRules[current.text]?.let { rules ->
                    for (rIdx in rules.indices) {
                        val rule = rules[rIdx]
                        if (!conditionsMatch(current.conditions, rule.conditionsInMask)) continue
                        if (enqueue(queue, seen, rule.deinflected, rule.conditionsOutMask, current.depth + 1)) break
                    }
                }
                if (queue.size >= MAX_RESULTS) break

                // 2. Reversed suffix trie walk
                var node: SuffixTrieNode? = suffixRoot
                var pos = current.text.length
                while (node != null && queue.size < MAX_RESULTS) {
                    val rules = node.rules
                    if (rules != null) {
                        var stem: String? = null
                        for (rIdx in rules.indices) {
                            val rule = rules[rIdx]
                            if (!conditionsMatch(current.conditions, rule.conditionsInMask)) continue
                            if (!rule.matchesStem(current.text, pos)) continue
                            if (stem == null) stem = current.text.substring(0, pos)
                            val nextText = if (rule.deinflected.isEmpty()) stem else stem + rule.deinflected
                            if (nextText.isEmpty()) continue
                            if (enqueue(queue, seen, nextText, rule.conditionsOutMask, current.depth + 1)) break
                        }
                    }
                    if (pos == 0) break
                    node = node.children?.get(current.text[--pos])
                }
            }

            return queue.filter { state ->
                state.depth == 0 ||
                    state.conditions == 0 ||
                    (state.conditions and dictionaryFormMask) != 0
            }
        }

        private fun conditionsMatch(current: Int, ruleIn: Int): Boolean {
            return current == 0 || current == CHAIN_MASK || (current and ruleIn) != 0
        }

        private fun enqueue(
            queue: ArrayList<State>,
            seen: HashSet<SeenKey>,
            text: String,
            conditions: Int,
            depth: Int,
        ): Boolean {
            if (seen.add(SeenKey(text, conditions))) {
                queue.add(State(text, conditions, depth))
                return queue.size >= MAX_RESULTS
            }
            return false
        }
    }

    /**
     * Zero-regex character-class matcher for stem constraints
     * (`{vowel}`, `{consonant}`, and bracket classes such as `[ㅏㅓㅕㅡ]` or `[\u3131-\u3138\u313A-\u314E]`).
     */
    private class CharClassMatcher(
        private val ranges: IntArray,
        private val singles: CharArray,
    ) {
        fun matches(ch: Char): Boolean {
            for (i in singles.indices) {
                if (singles[i] == ch) return true
            }
            val code = ch.code
            var i = 0
            while (i < ranges.size) {
                if (code in ranges[i]..ranges[i + 1]) return true
                i += 2
            }
            return false
        }

        companion object {
            private val VOWEL_RANGE = intArrayOf(0x314F, 0x3163)
            private val CONSONANT_RANGE = intArrayOf(0x3131, 0x314E)
            private val EMPTY_CHARS = CharArray(0)

            fun compile(pattern: String): CharClassMatcher {
                when (pattern) {
                    "{vowel}" -> return CharClassMatcher(VOWEL_RANGE, EMPTY_CHARS)
                    "{consonant}" -> return CharClassMatcher(CONSONANT_RANGE, EMPTY_CHARS)
                }
                require(pattern.length > 2 && pattern.startsWith("[") && pattern.endsWith("]")) {
                    "Invalid stem class '$pattern'"
                }
                val body = pattern.substring(1, pattern.length - 1)
                val ranges = ArrayList<Int>()
                val singles = ArrayList<Char>()
                var i = 0
                while (i < body.length) {
                    val (first, nextIdx) = readClassChar(body, i)
                    if (nextIdx + 1 < body.length && body[nextIdx] == '-') {
                        val (last, afterRange) = readClassChar(body, nextIdx + 1)
                        require(first <= last) { "Reversed range in '$pattern'" }
                        ranges.add(first.code)
                        ranges.add(last.code)
                        i = afterRange
                    } else {
                        if (first !in singles) singles.add(first)
                        i = nextIdx
                    }
                }
                return CharClassMatcher(ranges.toIntArray(), singles.toCharArray())
            }

            private fun readClassChar(s: String, index: Int): Pair<Char, Int> {
                val escaped = s.startsWith("\\u", index)
                val end = index + if (escaped) 6 else 1
                require(end <= s.length) { "Incomplete escape in [$s]" }
                val ch = if (escaped) s.substring(index + 2, end).toInt(16).toChar() else s[index]
                require(ch in 'ㄱ'..'ㅣ') { "Invalid character in [$s]" }
                return ch to end
            }
        }
    }

    private val engine: Engine by lazy { loadEngine(ruleTables()) }

    internal fun validateRuleTable(table: String) {
        loadEngine(listOf(table))
    }

    private fun loadEngine(tables: List<String>): Engine {
        require(CONDITIONS.size <= 30 && conditionBits.size == CONDITIONS.size) { "Invalid condition bit layout" }

        val masks = hashMapOf("" to 0)
        fun toMask(csv: String): Int = masks.getOrPut(csv) {
            var mask = 0
            for (token in csv.split(',')) {
                val bit = requireNotNull(conditionBits[token]) { "Unknown condition '$token'" }
                mask = mask or bit
            }
            mask
        }

        val matcherCache = HashMap<String, CharClassMatcher>()
        fun matcher(pattern: String): CharClassMatcher? {
            if (pattern.isEmpty()) return null
            return matcherCache.getOrPut(pattern) { CharClassMatcher.compile(pattern) }
        }

        val suffixRoot = SuffixTrieNode()
        val wholeWordMutable = HashMap<String, ArrayList<CompiledRule>>()

        fun ingestRow(line: String) {
            val parts = line.split('|')
            require(parts.size in 5..8) { "Expected 5 to 8 fields" }
            val (type, inflected, deinflected, cIn, cOut) = parts
            require(type == "s" || type == "w") { "Unknown rule type '$type'" }
            require(inflected.isNotBlank() && (type != "w" || (deinflected.isNotBlank() && parts.size == 5))) {
                "Invalid rule form or whole-word constraints"
            }
            require(inflected.all(::isRuleChar) && deinflected.all(::isRuleChar)) { "Expected disassembled Jamo" }
            val minLength = parts.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toInt() ?: 0
            require(minLength >= 0) { "Negative minimum stem length" }
            val compiled = CompiledRule(
                deinflected = deinflected,
                conditionsInMask = toMask(cIn),
                conditionsOutMask = if (cOut == "chain") CHAIN_MASK else toMask(cOut),
                stemMinLength = minLength,
                stemEndsWith = matcher(parts.getOrNull(6).orEmpty()),
                stemNotEndsWith = matcher(parts.getOrNull(7).orEmpty()),
            )
            if (type == "w") {
                wholeWordMutable.getOrPut(inflected) { ArrayList(2) }.add(compiled)
            } else {
                var node = suffixRoot
                for (i in inflected.lastIndex downTo 0) {
                    node = node.childOrCreate(inflected[i])
                }
                node.addRule(compiled)
            }
        }

        for ((tableIndex, table) in tables.withIndex()) {
            for ((lineIndex, line) in table.lineSequence().withIndex()) {
                if (line.isEmpty() || line.startsWith('#')) continue
                try {
                    ingestRow(line)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "Korean rule table ${tableIndex + 1}, line ${lineIndex + 1}: ${e.message} ($line)",
                        e,
                    )
                }
            }
        }

        suffixRoot.freeze()
        val wholeWordMap = HashMap<String, Array<CompiledRule>>(wholeWordMutable.size)
        for ((k, list) in wholeWordMutable) {
            wholeWordMap[k] = list.toTypedArray()
        }

        return Engine(suffixRoot, wholeWordMap)
    }

    private fun isRuleChar(ch: Char) = ch == ' ' || (ch in 'ㄱ'..'ㅣ' && splitCompoundJamo(ch) == null)

    /** Dictionary-provided formOf references are looked up without running the rule engine. */
    internal fun lemmaVariants(text: String): List<String> {
        val jamo = disassembleFull(text)
        return listOf(assembleFull(jamo), jamo)
    }

    // Use the default identity preprocessor so splitting ㄳ or joining a trailing ㅋ
    // cannot discard the original spelling before the exact lookup.
    override fun deinflect(
        text: String,
        languageCode: String,
    ): List<DeinflectionResult> {
        if (text.isEmpty()) return emptyList()
        val states = engine.deinflect(disassembleFull(text))
        val candidates = LinkedHashMap<String, Int>(states.size + 1)
        candidates[text] = 0
        for (state in states) {
            val assembled = assembleFull(state.text)
            val previous = candidates[assembled]
            // Distinct paths can license different parts of speech. An exact match is unrestricted.
            candidates[assembled] = when {
                previous == null -> state.conditions
                previous == 0 || state.conditions == 0 -> 0
                else -> previous or state.conditions
            }
        }
        return candidates.map { (candidate, conditions) -> DeinflectionResult(candidate, conditions) }
    }

    override fun wrapResults(
        originalQuery: String,
        candidates: List<String>,
        terms: List<TermResult>,
    ): List<LookupResult> {
        val assembledCandidates = candidates.map { assembleFull(it) }
        val allLookups = (candidates + assembledCandidates).distinct()
        val termsByText = terms.groupBy { it.expression }
        return allLookups.flatMap { candidate ->
            val termList = termsByText[candidate]
            if (termList != null && termList.isNotEmpty()) {
                termList.map { term ->
                    LookupResult(
                        matched = originalQuery,
                        deinflected = candidate,
                        process = emptyArray(),
                        term = term,
                        preprocessorSteps = 0,
                    )
                }
            } else {
                emptyList()
            }
        }
    }

    // Full Jamo disassembly/assembly matching `hoshidicts` `hangul.disassemble` / `hangul.assemble`:
    // normalizes NFC first (handling NFD conjoining Jamo) and splits/rejoins compound vowels
    // (ㅘ→ㅗㅏ, ㅝ→ㅜㅓ, ...) and compound finals (ㄶ→ㄴㅎ, ㄺ→ㄹㄱ, ...) using zero-allocation tables.
    private const val S_BASE = 0xAC00
    private const val JAMO_BASE = 0x3131
    private const val JAMO_SPAN = 51 // 0x3131 ('ㄱ') .. 0x3163 ('ㅣ')
    private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private val JUNG_DISASSEMBLED = arrayOf(
        "ㅏ", "ㅐ", "ㅑ", "ㅒ", "ㅓ", "ㅔ", "ㅕ", "ㅖ", "ㅗ", "ㅗㅏ", "ㅗㅐ",
        "ㅗㅣ", "ㅛ", "ㅜ", "ㅜㅓ", "ㅜㅔ", "ㅜㅣ", "ㅠ", "ㅡ", "ㅡㅣ", "ㅣ",
    )
    private val JONG = arrayOf(
        "", "ㄱ", "ㄲ", "ㄳ", "ㄴ", "ㄵ", "ㄶ", "ㄷ", "ㄹ", "ㄺ", "ㄻ", "ㄼ", "ㄽ", "ㄾ",
        "ㄿ", "ㅀ", "ㅁ", "ㅂ", "ㅄ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ",
    )
    private val JONG_DISASSEMBLED = arrayOf(
        "", "ㄱ", "ㄲ", "ㄱㅅ", "ㄴ", "ㄴㅈ", "ㄴㅎ", "ㄷ", "ㄹ", "ㄹㄱ", "ㄹㅁ", "ㄹㅂ", "ㄹㅅ", "ㄹㅌ",
        "ㄹㅍ", "ㄹㅎ", "ㅁ", "ㅂ", "ㅂㅅ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ",
    )

    private val CHO_IDX = IntArray(JAMO_SPAN) { -1 }.apply {
        for (idx in CHO.indices) this[CHO[idx].code - JAMO_BASE] = idx
    }
    private val JUNG_IDX = IntArray(JAMO_SPAN) { -1 }.apply {
        for (idx in JUNG.indices) this[JUNG[idx].code - JAMO_BASE] = idx
    }
    private val JONG_SINGLE_IDX = IntArray(JAMO_SPAN) { 0 }.apply {
        for (idx in 1 until JONG.size) {
            val s = JONG[idx]
            if (s.length == 1) this[s[0].code - JAMO_BASE] = idx
        }
    }

    private fun choIndex(c: Char): Int {
        val o = c.code - JAMO_BASE
        return if (o in 0 until JAMO_SPAN) CHO_IDX[o] else -1
    }

    private fun jungIndex(c: Char): Int {
        val o = c.code - JAMO_BASE
        return if (o in 0 until JAMO_SPAN) JUNG_IDX[o] else -1
    }

    private fun jongSingleIndex(c: Char): Int {
        val o = c.code - JAMO_BASE
        return if (o in 0 until JAMO_SPAN) JONG_SINGLE_IDX[o] else 0
    }

    private fun splitCompoundJamo(ch: Char): String? = when (ch) {
        'ㅘ' -> "ㅗㅏ"
        'ㅙ' -> "ㅗㅐ"
        'ㅚ' -> "ㅗㅣ"
        'ㅝ' -> "ㅜㅓ"
        'ㅞ' -> "ㅜㅔ"
        'ㅟ' -> "ㅜㅣ"
        'ㅢ' -> "ㅡㅣ"
        'ㄳ' -> "ㄱㅅ"
        'ㄵ' -> "ㄴㅈ"
        'ㄶ' -> "ㄴㅎ"
        'ㄺ' -> "ㄹㄱ"
        'ㄻ' -> "ㄹㅁ"
        'ㄼ' -> "ㄹㅂ"
        'ㄽ' -> "ㄹㅅ"
        'ㄾ' -> "ㄹㅌ"
        'ㄿ' -> "ㄹㅍ"
        'ㅀ' -> "ㄹㅎ"
        'ㅄ' -> "ㅂㅅ"
        else -> null
    }

    private fun joinVowel(a: Char, b: Char): Char = when (a) {
        'ㅗ' -> when (b) {
            'ㅏ' -> 'ㅘ'
            'ㅐ' -> 'ㅙ'
            'ㅣ' -> 'ㅚ'
            else -> '\u0000'
        }
        'ㅜ' -> when (b) {
            'ㅓ' -> 'ㅝ'
            'ㅔ' -> 'ㅞ'
            'ㅣ' -> 'ㅟ'
            else -> '\u0000'
        }
        'ㅡ' -> if (b == 'ㅣ') 'ㅢ' else '\u0000'
        else -> '\u0000'
    }

    private fun joinJongIndex(a: Char, b: Char): Int = when (a) {
        'ㄱ' -> if (b == 'ㅅ') 3 else 0
        'ㄴ' -> when (b) {
            'ㅈ' -> 5
            'ㅎ' -> 6
            else -> 0
        }
        'ㄹ' -> when (b) {
            'ㄱ' -> 9
            'ㅁ' -> 10
            'ㅂ' -> 11
            'ㅅ' -> 12
            'ㅌ' -> 13
            'ㅍ' -> 14
            'ㅎ' -> 15
            else -> 0
        }
        'ㅂ' -> if (b == 'ㅅ') 18 else 0
        else -> 0
    }

    internal fun disassembleFull(text: String): String {
        val normalized = if (Normalizer.isNormalized(text, Normalizer.Form.NFC)) {
            text
        } else {
            Normalizer.normalize(text, Normalizer.Form.NFC)
        }
        val sb = StringBuilder(normalized.length * 3)
        for (i in 0 until normalized.length) {
            val ch = normalized[i]
            val code = ch.code - S_BASE
            if (code in 0 until 11172) {
                val ci = code / 588
                val ji = (code % 588) / 28
                val ti = code % 28
                sb.append(CHO[ci])
                sb.append(JUNG_DISASSEMBLED[ji])
                if (ti > 0) {
                    sb.append(JONG_DISASSEMBLED[ti])
                }
            } else {
                val split = splitCompoundJamo(ch)
                if (split != null) {
                    sb.append(split)
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    internal fun assembleFull(text: String): String {
        val sb = StringBuilder(text.length)
        val n = text.length
        var i = 0
        while (i < n) {
            val ci = choIndex(text[i])
            if (ci >= 0 && i + 1 < n) {
                var vLen = 1
                var vChar = text[i + 1]
                if (i + 2 < n) {
                    val joinedV = joinVowel(vChar, text[i + 2])
                    if (joinedV != '\u0000') {
                        vChar = joinedV
                        vLen = 2
                    }
                }
                val ji = jungIndex(vChar)
                if (ji >= 0) {
                    var ti = 0
                    var step = 1 + vLen
                    val p = i + step
                    val compoundTi = if (p + 1 < n) joinJongIndex(text[p], text[p + 1]) else 0
                    val nextAfterCompoundIsVowel = compoundTi != 0 && p + 2 < n && jungIndex(text[p + 2]) >= 0
                    if (compoundTi != 0 && !nextAfterCompoundIsVowel) {
                        ti = compoundTi
                        step += 2
                    } else if (p < n) {
                        val singleTi = jongSingleIndex(text[p])
                        val nextAfterSingleIsVowel = singleTi > 0 && p + 1 < n && jungIndex(text[p + 1]) >= 0
                        if (singleTi > 0 && !nextAfterSingleIsVowel) {
                            ti = singleTi
                            step += 1
                        }
                    }
                    sb.append((S_BASE + ci * 588 + ji * 28 + ti).toChar())
                    i += step
                    continue
                }
            }
            sb.append(text[i++])
        }
        return sb.toString()
    }

    private fun ruleTables(): List<String> = listOf(
        BASE_RULES_PART_1,
        BASE_RULES_PART_2,
        BASE_RULES_PART_3,
        BASE_RULES_PART_4,
        EXTENDED_RULES,
    )

    // Rule row format: type|inflected|deinflected|conditionsIn|conditionsOut|minLen|ends|notEnds
    // Generated by chimahon/scripts/generate_korean_rules.py (3007 rules).
    // https://raw.githubusercontent.com/bee-san/hoshidicts/7346c5250aa4d58f40f3774e03faff9e1a2a5049/languages/ko/transforms.json
    // GPL-3.0-or-later. Includes Yomitan rules, Copyright (C) 2024-2026 Yomitan Authors.
    private const val BASE_RULES_PART_1 = """
# 어간
s|ㅃ|ㅃㄷㅏ||v,adj
s|ㅈ|ㅈㄷㅏ||v,adj
s|ㅉ|ㅉㄷㅏ||v,adj
s|ㄸ|ㄸㄷㅏ||v,adj
s|ㄲ|ㄲㄷㅏ||v,adj
s|ㅆ|ㅆㄷㅏ||v,adj
s|ㅇ|ㅇㄷㅏ||v,adj
s|ㅎ|ㅎㄷㅏ||v,adj
s|ㅋ|ㅋㄷㅏ||v,adj
s|ㅊ|ㅊㄷㅏ||v,adj
s|ㅍ|ㅍㄷㅏ||v,adj
s|ㅛ|ㅛㄷㅏ||v,adj
s|ㅕ|ㅕㄷㅏ||v,adj
s|ㅑ|ㅑㄷㅏ||v,adj
s|ㅐ|ㅐㄷㅏ||v,adj
s|ㅒ|ㅒㄷㅏ||v,adj
s|ㅔ|ㅔㄷㅏ||v,adj
s|ㅓ|ㅓㄷㅏ||v,adj
s|ㅏ|ㅏㄷㅏ||v,adj
s|ㅠ|ㅠㄷㅏ||v,adj
s|ㅡ|ㅡㄷㅏ||v,adj
# -거나
s|ㄱㅓㄴㅏ|||p,f,euob,eusi
s|ㄱㅓㄴㅏ|ㄷㅏ||v,adj,ida,-었,-시|2
# -거늘
s|ㄱㅓㄴㅡㄹ|||p,f,euob,eusi
# -거니
s|ㄱㅓㄴㅣ|ㄷㅏ||v,adj,ida
s|ㄱㅓㄴㅣ|||p,f,euob,eusi
# -거니와
s|ㄱㅓㄴㅣㅇㅗㅏ|ㄷㅏ||v,adj,ida
s|ㄱㅓㄴㅣㅇㅗㅏ|||p,f,eusi
# -거던
s|ㄱㅓㄷㅓㄴ|||p,f,eusi
# -거드면
s|ㄱㅓㄷㅡㅁㅕㄴ|||p,f,eusi
# -거든
s|ㄱㅓㄷㅡㄴ|||p,f,eusi
s|ㄱㅓㄷㅡㄴ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄱㅓㄷㅡㄴㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -거들랑
s|ㄱㅓㄷㅡㄹㄹㅏㅇ|||p,f,eusi
# -건
s|ㄱㅓㄴ|||p,f,euob,eusi
# -건대
s|ㄱㅓㄴㄷㅐ|||p,eusi,jaob
# -건만
s|ㄱㅓㄴㅁㅏㄴ|||p,f,eusi
# -걸랑
s|ㄱㅓㄹㄹㅏㅇ|||p,f,eusi
# -것다
s|ㄱㅓㅅㄷㅏ|||p,eusi
# -것마는
s|ㄱㅓㅅㅁㅏㄴㅡㄴ|||p,f,eusi
# -게
s|ㄱㅔ|||p,eusi
s|ㄱㅔ|ㄷㅏ||v,adj,ida,-시|2
# -게끔
s|ㄱㅔㄲㅡㅁ|ㄷㅏ||v,adj
s|ㄱㅔㄲㅡㅁ|||eusi
# -게나
s|ㄱㅔㄴㅏ|||eusi
# -게시리
s|ㄱㅔㅅㅣㄹㅣ|||eusi
# -겠
s|ㄱㅔㅆ|ㄷㅏ|f|v,adj,ida
s|ㄱㅔㅆ||f|p,eusi
s|ㄱㅔㅆㄷㅏ|ㄷㅏ|-겠|v,adj,-었,-시|2
s|ㄱㅔㅆ|ㄷㅏ|f|v,adj,-었,-시|2
# -고는 하다
s|ㄱㅗㄴㅡㄴ ㅎㅏㄷㅏ|ㄷㅏ|v|v
s|ㄱㅗㄴㅡㄴ ㅎㅏㄷㅏ||v|eusi
# -곤 하다
s|ㄱㅗㄴ ㅎㅏㄷㅏ|ㄷㅏ|v|v
s|ㄱㅗㄴ ㅎㅏㄷㅏ||v|eusi
# -고는
s|ㄱㅗㄴㅡㄴ|||eusi
# -곤
s|ㄱㅗㄴ|ㄷㅏ||v,adj
s|ㄱㅗㄴ|||eusi
# -고도
s|ㄱㅗㄷㅗ|ㄷㅏ||v,adj,ida
s|ㄱㅗㄷㅗ|||eusi
# -고말고
s|ㄱㅗㅁㅏㄹㄱㅗ|ㄷㅏ||v,adj,ida
s|ㄱㅗㅁㅏㄹㄱㅗ|||p,eusi
# -고서
s|ㄱㅗㅅㅓ|||eusi
s|ㅇㅏㄴㅣㄱㅗㅅㅓ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄱㅗㅅㅓ|ㄷㅏ||v,-시|2
# -고야
s|ㄱㅗㅇㅑ|||eusi
# -고자
s|ㄱㅗㅈㅏ|ㄷㅏ||v
s|ㄱㅗㅈㅏ|||eusi
s|ㅇㅣㅆㄱㅗㅈㅏ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄱㅗㅈㅏ|ㅇㅓㅂㅅㄷㅏ||
# -고저
s|ㄱㅗㅈㅓ|||eusi
s|ㅇㅣㅆㄱㅗㅈㅓ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄱㅗㅈㅓ|ㅇㅓㅂㅅㄷㅏ||
# -관데
s|ㄱㅗㅏㄴㄷㅔ|||p,eusi
# -구나
s|ㄱㅜㄴㅏ|||p,f,eusi
s|ㄱㅜㄴㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -구려
s|ㄱㅜㄹㅕ|||p,f,eusi
# -구료
s|ㄱㅜㄹㅛ|||p,f,eusi
# -구만
s|ㄱㅜㅁㅏㄴ|||p,f,eusi
# -구먼
s|ㄱㅜㅁㅓㄴ|ㄷㅏ||v,adj,ida
s|ㄱㅜㅁㅓㄴ|||p,f,eusi
# -구면
s|ㄱㅜㅁㅕㄴ|||p,f,eusi
# -군
s|ㄱㅜㄴ|||p,f,eusi
s|ㄱㅜㄴ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄱㅜㄴㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -기
s|ㄱㅣ|||p,f,eusi
s|ㄱㅣ|ㄷㅏ||v,adj,ida,-었,-시|2
# -기로니
s|ㄱㅣㄹㅗㄴㅣ|ㄷㅏ||v,adj,ida
# -기로서
s|ㄱㅣㄹㅗㅅㅓ|ㄷㅏ||v,adj,ida
s|ㄱㅣㄹㅗㅅㅓ|||p
# -기로서니
s|ㄱㅣㄹㅗㅅㅓㄴㅣ|ㄷㅏ||v,adj,ida
s|ㄱㅣㄹㅗㅅㅓㄴㅣ|||p
# -기로선들
s|ㄱㅣㄹㅗㅅㅓㄴㄷㅡㄹ|ㄷㅏ||v,adj,ida
s|ㄱㅣㄹㅗㅅㅓㄴㄷㅡㄹ|||p
# -기에
s|ㄱㅣㅇㅔ|||p,f,eusi
s|ㄱㅣㅇㅔ|ㄷㅏ||v,adj,ida,-었,-시|2
s|ㄱㅣㄹㄹㅐ|ㄷㅏ||v,adj,ida,-었,-시|2
# -길래
s|ㄱㅣㄹㄹㅐ|||p,eusi
# -(으)ㄹ
s|ㄹ|||eusi
s|ㅇㅡㄹ|||p
s|ㄹ|ㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅡㄹ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹ|ㄹㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㄹ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄹ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄹ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄹ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)ㄹ거나
s|ㄹㄱㅓㄴㅏ|ㄷㅏ||v,adj,ida
s|ㄹㄱㅓㄴㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄱㅓㄴㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄱㅓㄴㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄱㅓㄴㅏ|ㅅㄷㅏ||v,adj
s|ㄹㄱㅓㄴㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄱㅓㄴㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄱㅓㄴㅏ|||eusi
s|ㅇㅡㄹㄱㅓㄴㅏ|||p,f
# -(으)ㄹ걸
s|ㄹㄱㅓㄹ|||eusi
s|ㅇㅡㄹㄱㅓㄹ|||p
s|ㄹㄱㅓㄹ|ㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅡㄹㄱㅓㄹ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄱㅓㄹ|ㄹㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㄹㄱㅓㄹ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄹㄱㅓㄹ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄹㄱㅓㄹ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄹㄱㅓㄹ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
s|ㄹㄱㅓㄹㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅡㄹㄱㅓㄹㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄱㅓㄹㅇㅛ|ㄹㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㄹㄱㅓㄹㅇㅛ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄹㄱㅓㄹㅇㅛ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄹㄱㅓㄹㅇㅛ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄹㄱㅓㄹㅇㅛ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)ㄹ 거야
s|ㄹ ㄱㅓㅇㅑ|ㄷㅏ||v,adj,ida
s|ㄹ ㄱㅓㅇㅑ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅇㅑ|ㄷㅏ||v,adj
s|ㅇㅜㄹ ㄱㅓㅇㅑ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅇㅑ|ㅅㄷㅏ||v,adj
s|ㄹ ㄱㅓㅇㅑ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹ ㄱㅓㅇㅑ|ㄷㄷㅏ||v,adj
# -(으)ㄹ 거예요
s|ㄹ ㄱㅓㅇㅖㅇㅛ|ㄷㅏ||v,adj,ida
s|ㅇㅡㄹ ㄱㅓㅇㅖㅇㅛ|ㄷㅏ||v,adj
s|ㅇㅜㄹ ㄱㅓㅇㅖㅇㅛ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅇㅖㅇㅛ|ㅅㄷㅏ||v,adj
s|ㄹ ㄱㅓㅇㅖㅇㅛ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹ ㄱㅓㅇㅖㅇㅛ|ㄷㄷㅏ||v,adj
# -(으)ㄹ 것이다
s|ㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㄷㅏ||v,adj,ida
s|ㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹ ㄱㅓㅅㅇㅣㄷㅏ|ㄷㄷㅏ||v,adj
# -(으)ㄹ 것입니다
s|ㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj,ida
s|ㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹ ㄱㅓㅅㅇㅣㅂㄴㅣㄷㅏ|ㄷㄷㅏ||v,adj
# -(으)ㄹ 거다
s|ㄹ ㄱㅓㄷㅏ|ㄷㅏ||v,adj,ida
s|ㄹ ㄱㅓㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹ ㄱㅓㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹ ㄱㅓㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹ ㄱㅓㄷㅏ|ㄷㄷㅏ||v,adj
# -(으)ㄹ 겁니다
s|ㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj,ida
s|ㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹ ㄱㅓㅂㄴㅣㄷㅏ|ㄷㄷㅏ||v,adj
# -(으)ㄹ께
s|ㄹㄲㅔ|ㄷㅏ||v,adj,ida
s|ㄹㄲㅔ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄲㅔ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄲㅔ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄲㅔ|ㅅㄷㅏ||v,adj
s|ㄹㄲㅔ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄲㅔ|ㄷㄷㅏ||v,adj
# -(으)나
s|ㅇㅡㄴㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅇㅡㄴㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅡㄴㅏ|||p,f
s|ㄴㅏ|||p,f,eusi,sao
# -나니
s|ㄴㅏㄴㅣ|||p,f,eusi,sab,euob
# -(으)나마
s|ㅇㅡㄴㅏㅁㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅏㅁㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅏㅁㅏ|ㅅㄷㅏ||v,adj
s|ㄴㅏㅁㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅏㅁㅏ|ㄷㄷㅏ||v,adj
s|ㄴㅏㅁㅏ|||eusi
s|ㅇㅡㄴㅏㅁㅏ|||p,f
# -나이까
s|ㄴㅏㅇㅣㄲㅏ|||p,f,eusi,saob,euob
# -나이다
s|ㄴㅏㅇㅣㄷㅏ|||p,f,eusi,saob,jaob,jab,euob
# -남
s|ㄴㅏㅁ|||p,f,eusi
# -(으)냐
s|ㄴㅑ|||p,f,eusi
s|ㅇㅡㄴㅑ|||p,f,eusi
s|ㄴㅑ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅑ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅡㄴㅑ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄴㅑ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㅑ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㅑ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㅑ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으)냐고
s|ㄴㅑㄱㅗ|||p,f,eusi
s|ㅇㅡㄴㅑㄱㅗ|||p,f,eusi
s|ㄴㅑㄱㅗ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅑㄱㅗ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅑㄱㅗㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅑㄱㅗㅇㅛ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅡㄴㅑㄱㅗ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㅑㄱㅗ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㅑㄱㅗ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㅑㄱㅗ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
s|ㄴㅒ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅒ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅒㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅒㅇㅛ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅡㄴㅑㄱㅗ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄴㅑㄱㅗ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㅑㄱㅗ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㅑㄱㅗ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㅑㄱㅗ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -네
s|ㄴㅔ|||p,f,eusi
s|ㄴㅔ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅔ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅔㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅔㅇㅛ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅔ|ㅎㄷㅏ||adj||[ㅏㅓㅑㅕ]
s|ㄴㅔㅇㅛ|ㅎㄷㅏ||adj||[ㅏㅓㅑㅕ]
# -노니
s|ㄴㅗㄴㅣ|||p,f,eusi,sab,euob
# -노라
s|ㄴㅗㄹㅏ|ㄷㅏ||v
s|ㄴㅗㄹㅏ|||p,f
# -노라고
s|ㄴㅗㄹㅏㄱㅗ|ㄷㅏ||v
# -노라니
s|ㄴㅗㄹㅏㄴㅣ|ㄷㅏ||v,adj
# -노라니까
s|ㄴㅗㄹㅏㄴㅣㄲㅏ|ㄷㅏ||v,adj
# -노라면
s|ㄴㅗㄹㅏㅁㅕㄴ|||eusi
s|ㅇㅣㅆㄴㅗㄹㅏㅁㅕㄴ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅗㄹㅏㅁㅕㄴ|ㅇㅓㅂㅅㄷㅏ||
# -(으)뇨
s|ㅇㅡㄴㅛ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅛ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅛ|ㅅㄷㅏ||v,adj
s|ㄴㅛ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅛ|ㄷㄷㅏ||v,adj
s|ㄴㅛ|||eusi
# -누
s|ㄴㅜ|ㄷㅏ||v,adj
s|ㄴㅜ|||p,f
# -누나
s|ㄴㅜㄴㅏ|||eusi
# -누만
s|ㄴㅜㅁㅏㄴ|||eusi
# -누먼
s|ㄴㅜㅁㅓㄴ|||eusi
# -느냐
s|ㄴㅡㄴㅑ|||p,f,eusi
s|ㄴㅡㄴㅑ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㅑ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㅑ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㅑ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
# -느냐고
s|ㄴㅡㄴㅑㄱㅗ|ㄷㅏ||v,adj
s|ㄴㅡㄴㅑㄱㅗ|||p,f,eusi
# -느뇨
s|ㄴㅡㄴㅛ|||p,f,eusi
# -느니
s|ㄴㅡㄴㅣ|ㄷㅏ||v,adj
s|ㄴㅡㄴㅣ|||p,f,eusi
# -느니만
s|ㄴㅡㄴㅣㅁㅏㄴ ㅁㅗㅅㅎㅏㄷㅏ|ㄷㅏ|v|v,adj
# -느라
s|ㄴㅡㄹㅏ|||eusi
# -느라고
s|ㄴㅡㄹㅏㄱㅗ|||eusi
s|ㄴㅡㄹㅏㄱㅗ|ㄷㅏ||v,-시|2
s|ㄴㅡㄹㅏㄱㅗ|ㄹㄷㅏ||v,-시||{vowel}
s|ㄴㅡㄹㅏ|ㄷㅏ||v,-시|2
s|ㄴㅡㄹㅏ|ㄹㄷㅏ||v,-시||{vowel}
# -는
s|ㄴㅡㄴ|||eusi,f
s|ㅇㅓㅂㅅㄴㅡㄴ|ㅇㅓㅂㅅㄷㅏ||adj
s|ㄴㅡㄴ|ㄷㅏ||v,-시|2
s|ㄴㅡㄴ|ㄹㄷㅏ||v,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴ|ㅇㅣㅆㄷㅏ||v,adj,-시
s|ㅇㅓㅂㅅㄴㅡㄴ|ㅇㅓㅂㅅㄷㅏ||v,adj,-시
# -(으)ㄴ
s|ㄴ|||eusi,f
s|ㄴ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄴ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄴ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으/느)ㄴ가
s|ㄴㄱㅏ|ㄷㅏ||adj,ida
s|ㄴㅡㄴㄱㅏ|ㄷㅏ||v
s|ㅇㅡㄴㄱㅏ|ㄷㅏ||adj
s|ㅇㅡㄴㄱㅏ|ㄹㄷㅏ||adj
s|ㅇㅜㄴㄱㅏ|ㅂㄷㅏ||adj
s|ㅇㅡㄴㄱㅏ|ㅅㄷㅏ||adj
s|ㄴㄱㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㄱㅏ|ㄷㄷㅏ||adj
s|ㄴㄱㅏ|||eusi
s|ㄴㅡㄴㄱㅏ|||p,f,eusi
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅏ|ㅇㅓㅂㅅㄷㅏ||
# -(으/느)ㄴ감
s|ㄴㄱㅏㅁ|ㄷㅏ||adj,ida
s|ㄴㄱㅏㅁ|ㄹㄷㅏ||adj
s|ㅇㅡㄴㄱㅏㅁ|ㄷㅏ||adj
s|ㅇㅡㄴㄱㅏㅁ|ㄹㄷㅏ||adj
s|ㅇㅜㄴㄱㅏㅁ|ㅂㄷㅏ||adj
s|ㅇㅡㄴㄱㅏㅁ|ㅅㄷㅏ||adj
s|ㄴㄱㅏㅁ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㄱㅏㅁ|ㄷㄷㅏ||adj
s|ㄴㄱㅏㅁ|||eusi
s|ㄴㅡㄴㄱㅏㅁ|||p,f,eusi
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅏㅁ|ㅇㅓㅂㅅㄷㅏ||
# -(으/느)ㄴ걸
s|ㅇㅡㄴㄱㅓㄹ|ㄹㄷㅏ||v,adj
s|ㄴㄱㅓㄹ|||eusi
s|ㄴㅡㄴㄱㅓㄹ|||p,f,eusi
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅓㄹ|ㅇㅓㅂㅅㄷㅏ||
s|ㄴㅡㄴㄱㅓㄹ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㄱㅓㄹ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㄱㅓㄹ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅓㄹ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
s|ㄴㅡㄴㄱㅓㄹㅇㅛ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㄱㅓㄹㅇㅛ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㄱㅓㄹㅇㅛ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅓㄹㅇㅛ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
s|ㄴㄱㅓㄹ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄴㄱㅓㄹ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㄱㅓㄹ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄴㄱㅓㄹ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㄱㅓㄹ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㄱㅓㄹ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㄱㅓㄹ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄴㄱㅓㄹㅇㅛ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄴㄱㅓㄹㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㄱㅓㄹㅇㅛ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄴㄱㅓㄹㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㄱㅓㄹㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㄱㅓㄹㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㄱㅓㄹㅇㅛ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으/느)ㄴ고
s|ㅇㅡㄴㄱㅗ|ㄷㅏ||adj
s|ㅇㅡㄴㄱㅗ|ㄹㄷㅏ||adj
s|ㅇㅜㄴㄱㅗ|ㅂㄷㅏ||adj
s|ㅇㅡㄴㄱㅗ|ㅅㄷㅏ||adj
s|ㄴㄱㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㄱㅗ|ㄷㄷㅏ||adj
s|ㄴㄱㅗ|||eusi
s|ㄴㅡㄴㄱㅗ|||p,f,eusi
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅗ|ㅇㅓㅂㅅㄷㅏ||
# -는구나
s|ㄴㅡㄴㄱㅜㄴㅏ|||eusi
s|ㄴㅡㄴㄱㅜㄴㅏ|ㄷㅏ||v,-시|2
s|ㄴㅡㄴㄱㅜㄴㅏ|ㄹㄷㅏ||v,-시||{vowel}
# -는구려
s|ㄴㅡㄴㄱㅜㄹㅕ|||eusi
# -는구료
s|ㄴㅡㄴㄱㅜㄹㅛ|||eusi
# -는구만
s|ㄴㅡㄴㄱㅜㅁㅏㄴ|||eusi
# -는구먼
s|ㄴㅡㄴㄱㅜㅁㅓㄴ|||eusi
# -는구면
s|ㄴㅡㄴㄱㅜㅁㅕㄴ|||eusi
# -는군
s|ㄴㅡㄴㄱㅜㄴ|||eusi
s|ㄴㅡㄴㄱㅜㄴ|ㄷㅏ||v,-시|2
s|ㄴㅡㄴㄱㅜㄴ|ㄹㄷㅏ||v,-시||{vowel}
s|ㄴㅡㄴㄱㅜㄴㅇㅛ|ㄷㅏ||v,-시|2
s|ㄴㅡㄴㄱㅜㄴㅇㅛ|ㄹㄷㅏ||v,-시||{vowel}
# -는궈니
s|ㄴㅡㄴㄱㅜㅓㄴㅣ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㄱㅜㅓㄴㅣ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅜㅓㄴㅣ|ㅇㅓㅂㅅㄷㅏ||
# -는과니
s|ㄴㅡㄴㄱㅗㅏㄴㅣ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㄱㅗㅏㄴㅣ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㄱㅗㅏㄴㅣ|ㅇㅓㅂㅅㄷㅏ||
# -(느)ㄴ다
s|ㄴㄷㅏ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏ|ㄷㅏ||v
s|ㄴㄷㅏ|ㄹㄷㅏ||v
s|ㄴㄷㅏ|||eusi
s|ㄴㄷㅏ|ㄷㅏ|-다|v,-시
s|ㄴㄷㅏ|ㄹㄷㅏ|-다|v,-시
s|ㄴㅡㄴㄷㅏ|ㄷㅏ|-다|v,-시||{consonant}
# -((느)ㄴ)다고
s|ㄴㄷㅏㄱㅗ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㄱㅗ|ㄷㅏ||v
s|ㄴㄷㅏㄱㅗ|ㄹㄷㅏ||v
s|ㄴㄷㅏㄱㅗ|||eusi
s|ㄷㅏㄱㅗ|||p,f,eusi
s|ㄷㅏㄱㅗ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㄱㅗㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㄴㅡㄴ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㅁㅕㄴ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅐ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅐㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㄴㄷㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㅁㅕ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㅁㅕㄴㅅㅓ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㅁㅕㄴㅅㅓㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
s|ㄷㅏㄴㅣ|ㄷㅏ||v,adj,ida,-겠,-었,-시,-다|2
# -((느)ㄴ)다나
s|ㄴㅡㄴㄷㅏㄴㅏ|ㄷㅏ||v
s|ㄴㄷㅏㄴㅏ|ㄹㄷㅏ||v
s|ㄴㄷㅏㄴㅏ|||eusi
s|ㄷㅏㄴㅏ|ㄷㅏ||adj
s|ㄷㅏㄴㅏ|||p,f,eusi
# -((느)ㄴ)다네
s|ㄴㅡㄴㄷㅏㄴㅔ|ㄷㅏ||v
s|ㄴㄷㅏㄴㅔ|ㄹㄷㅏ||v
s|ㄴㄷㅏㄴㅔ|||eusi
s|ㄷㅏㄴㅔ|ㄷㅏ||adj
s|ㄷㅏㄴㅔ|||p,f,eusi
# -((느)ㄴ)다느니
s|ㄴㅡㄴㄷㅏㄴㅡㄴㅣ|ㄷㅏ||v
s|ㄴㄷㅏㄴㅡㄴㅣ|ㄹㄷㅏ||v
s|ㄴㄷㅏㄴㅡㄴㅣ|||eusi
s|ㄷㅏㄴㅡㄴㅣ|ㄷㅏ||adj
s|ㄷㅏㄴㅡㄴㅣ|||p,f,eusi
# -((느)ㄴ)다니
s|ㄴㄷㅏㄴㅣ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㄴㅣ|ㄷㅏ||v
s|ㄴㄷㅏㄴㅣ|ㄹㄷㅏ||v
s|ㄴㄷㅏㄴㅣ|||eusi
s|ㄷㅏㄴㅣ|||p,f,eusi
# -((느)ㄴ)다니까
s|ㄴㅡㄴㄷㅏㄴㅣㄲㅏ|ㄷㅏ||v
s|ㄴㄷㅏㄴㅣㄲㅏ|||eusi
s|ㄷㅏㄴㅣㄲㅏ|ㄷㅏ||adj
s|ㄷㅏㄴㅣㄲㅏ|||p,f,eusi
# -((느)ㄴ)다더라
s|ㄴㄷㅏㄷㅓㄹㅏ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㄷㅓㄹㅏ|ㄷㅏ||v
s|ㄴㄷㅏㄷㅓㄹㅏ|||eusi
s|ㄷㅏㄷㅓㄹㅏ|ㄷㅏ||adj
s|ㄷㅏㄷㅓㄹㅏ|||p,f,eusi
# -((느)ㄴ)다마는
s|ㄴㅡㄴㄷㅏㅁㅏㄴㅡㄴ|ㄷㅏ||v
s|ㄴㄷㅏㅁㅏㄴㅡㄴ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅁㅏㄴㅡㄴ|||eusi
s|ㄷㅏㅁㅏㄴㅡㄴ|ㄷㅏ||adj
s|ㄷㅏㅁㅏㄴㅡㄴ|||p,f,eusi
# -((느)ㄴ)다만
s|ㄴㅡㄴㄷㅏㅁㅏㄴ|ㄷㅏ||v
s|ㄴㄷㅏㅁㅏㄴ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅁㅏㄴ|||eusi
s|ㄷㅏㅁㅏㄴ|ㄷㅏ||adj
s|ㄷㅏㅁㅏㄴ|||p,f,eusi
# -((느)ㄴ)다며
s|ㄴㄷㅏㅁㅕ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㅁㅕ|ㄷㅏ||v
s|ㄴㄷㅏㅁㅕ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅁㅕ|||eusi
s|ㄷㅏㅁㅕ|||p,f,eusi
# -((느)ㄴ)다면
s|ㄴㄷㅏㅁㅕㄴ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㅁㅕㄴ|ㄷㅏ||v
s|ㄴㄷㅏㅁㅕㄴ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅁㅕㄴ|||eusi
s|ㄷㅏㅁㅕㄴ|||p,f,eusi
# -((느)ㄴ)다면서
s|ㄴㄷㅏㅁㅕㄴㅅㅓ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㅁㅕㄴㅅㅓ|ㄷㅏ||v
s|ㄴㄷㅏㅁㅕㄴㅅㅓ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅁㅕㄴㅅㅓ|||eusi
s|ㄷㅏㅁㅕㄴㅅㅓ|||p,f,eusi
# -((느)ㄴ)다손
s|ㄴㅡㄴㄷㅏㅅㅗㄴ|ㄷㅏ||v
s|ㄴㄷㅏㅅㅗㄴ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅅㅗㄴ|||eusi
s|ㄷㅏㅁㅕㄴㅅㅗㄴ|ㄷㅏ||adj
s|ㄷㅏㅁㅕㄴㅅㅗㄴ|||p,f,eusi
# -((느)ㄴ)다오
s|ㄴㅡㄴㄷㅏㅇㅗ|ㄷㅏ||v
s|ㄴㄷㅏㅇㅗ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅇㅗ|||eusi
s|ㄷㅏㅇㅗ|||p,f,eusi
# -((느)ㄴ)다지
s|ㄴㅡㄴㄷㅏㅈㅣ|ㄷㅏ||v
s|ㄴㄷㅏㅈㅣ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅈㅣ|||eusi
s|ㄷㅏㅈㅣ|ㄷㅏ||adj
s|ㄷㅏㅈㅣ|||p,f,eusi
# -((느)ㄴ)단다
s|ㄴㄷㅏㄴㄷㅏ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㄴㄷㅏ|ㄷㅏ||v
s|ㄴㄷㅏㄴㄷㅏ|ㄹㄷㅏ||v
s|ㄴㄷㅏㄴㄷㅏ|||eusi
s|ㄷㅏㄴㄷㅏ|||p,f,eusi
# -((느)ㄴ)담
s|ㄴㅡㄴㄷㅏㅁ|ㄷㅏ||v
s|ㄴㄷㅏㅁ|ㄹㄷㅏ||v
s|ㄴㄷㅏㅁ|||eusi
s|ㄷㅏㅁ|ㄷㅏ||adj
s|ㄷㅏㅁ|||p,f,eusi
# -((느)ㄴ)답니까
s|ㄴㅡㄴㄷㅏㅂㄴㅣㄲㅏ|ㄷㅏ||v
s|ㄴㄷㅏㅂㄴㅣㄲㅏ|||eusi
s|ㄷㅏㅂㄴㅣㄲㅏ|||p,f,eusi
# -((느)ㄴ)답니다
s|ㄴㄷㅏㅂㄴㅣㄷㅏ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅏㅂㄴㅣㄷㅏ|ㄷㅏ||v
s|ㄴㄷㅏㅂㄴㅣㄷㅏ|||eusi
s|ㄷㅏㅂㄴㅣㄷㅏ|||p,f,eusi
# -((느)ㄴ)답시고
s|ㄴㄷㅏㅂㅅㅣㄱㅗ|ㄷㅏ||v
s|ㄴㄷㅏㅂㅅㅣㄱㅗ|ㄹㄷㅏ||v
s|ㄴㅡㄴㄷㅏㅂㅅㅣㄱㅗ|||eusi
s|ㄷㅏㅂㅅㅣㄱㅗ|||p,f,eusi
# -((느)ㄴ)대
s|ㄴㄷㅐ|ㄷㅏ||v
s|ㄴㅡㄴㄷㅐ|ㄷㅏ||v
s|ㄴㄷㅐ|ㄹㄷㅏ||v
s|ㄴㄷㅐ|||eusi
s|ㄷㅐ|||p,f,eusi
# -((느)ㄴ)대요
s|ㄴㄷㅐㅇㅛ|ㄷㅏ||v,ida
s|ㄴㅡㄴㄷㅐㅇㅛ|ㄷㅏ||v
s|ㄴㄷㅐㅇㅛ|ㄹㄷㅏ||v
s|ㄴㄷㅐㅇㅛ|||eusi
s|ㄷㅐㅇㅛ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㄷㅐㅇㅛ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㄷㅐㅇㅛ|ㅇㅓㅂㅅㄷㅏ||
# -((느)ㄴ)댄다
s|ㄴㅡㄴㄷㅐㄴㄷㅏ|ㄷㅏ||v
s|ㄴㄷㅐㄴㄷㅏ|ㄹㄷㅏ||v
s|ㄴㄷㅐㄴㄷㅏ|||eusi
s|ㄷㅐㄴㄷㅏ|||p,f,eusi
# -(으/느)ㄴ데
s|ㄴㄷㅔ|||eusi,sao
s|ㄴㅡㄴㄷㅔ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㄷㅔ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㄷㅔ|ㅇㅓㅂㅅㄷㅏ||
s|ㄴㅡㄴㄷㅔ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㄷㅔ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㄷㅔ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㄷㅔ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
s|ㄴㅡㄴㄷㅔㅇㅛ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㄷㅔㅇㅛ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㄷㅔㅇㅛ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㄷㅔㅇㅛ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
s|ㄴㄷㅔ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄴㄷㅔ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㄷㅔ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄴㄷㅔ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㄷㅔ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㄷㅔ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㄷㅔ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄴㄷㅔㅇㅛ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄴㄷㅔㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㄷㅔㅇㅛ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄴㄷㅔㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㄷㅔㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㄷㅔㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㄷㅔㅇㅛ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으/느)ㄴ뎁쇼
s|ㄴㄷㅔㅂㅅㅛ|ㄷㅏ||adj,ida
s|ㄴㄷㅔㅂㅅㅛ|ㄹㄷㅏ||v
s|ㅇㅡㄴㄷㅔㅂㅅㅛ|ㄷㅏ||adj
s|ㅇㅜㄴㄷㅔㅂㅅㅛ|ㅂㄷㅏ||adj
s|ㅇㅡㄴㄷㅔㅂㅅㅛ|ㅅㄷㅏ||adj
s|ㄴㄷㅔㅂㅅㅛ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㄷㅔㅂㅅㅛ|ㄷㄷㅏ||adj
s|ㄴㄷㅔㅂㅅㅛ|||eusi
s|ㄴㅡㄴㄷㅔㅂㅅㅛ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㄷㅔㅂㅅㅛ|||
s|ㅇㅓㅂㅅㄴㅡㄴㄷㅔㅂㅅㅛ|||
# -는도다
s|ㄴㅡㄴㄷㅗㄷㅏ|ㄷㅏ||v
# -(으/느)ㄴ바
s|ㄴㅂㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅜㄴㅂㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅂㅏ|ㅅㄷㅏ||v,adj
s|ㄴㅂㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅂㅏ|ㄷㄷㅏ||v,adj
s|ㄴㅂㅏ|||eusi
s|ㄴㅡㄴㅂㅏ|||p,f,eusi
s|ㅇㅡㄴㅂㅏ|||eusi
s|ㅇㅣㅆㄴㅡㄴㅂㅏ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㅂㅏ|ㅇㅓㅂㅅㄷㅏ||
# -(으/느)ㄴ지
s|ㄴㅈㅣ|||eusi
s|ㄴㅡㄴㅈㅣ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㅈㅣ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㅈㅣ|ㅇㅓㅂㅅㄷㅏ||
s|ㄴㅡㄴㅈㅣ|ㄷㅏ||v,-겠,-었,-시|2
s|ㄴㅡㄴㅈㅣ|ㄹㄷㅏ||v,-겠,-었,-시||{vowel}
s|ㅇㅣㅆㄴㅡㄴㅈㅣ|ㅇㅣㅆㄷㅏ||v,adj,-겠,-었,-시
s|ㅇㅓㅂㅅㄴㅡㄴㅈㅣ|ㅇㅓㅂㅅㄷㅏ||v,adj,-겠,-었,-시
s|ㄴㅈㅣ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄴㅈㅣ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㅈㅣ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄴㅈㅣ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄴㅈㅣ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄴㅈㅣ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄴㅈㅣ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으/느)ㄴ지고
s|ㅇㅡㄴㅈㅣㄱㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅈㅣㄱㅗ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅈㅣㄱㅗ|ㅅㄷㅏ||v,adj
s|ㄴㅈㅣㄱㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅈㅣㄱㅗ|ㄷㄷㅏ||v,adj
s|ㄴㅈㅣㄱㅗ|||eusi
s|ㄴㅡㄴㅈㅣㄱㅗ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㅈㅣㄱㅗ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㅈㅣㄱㅗ|ㅇㅓㅂㅅㄷㅏ||
# -(으/느)ㄴ지라
s|ㅇㅡㄴㅈㅣㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅈㅣㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅈㅣㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄴㅈㅣㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅈㅣㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄴㅈㅣㄹㅏ|||eusi
s|ㄴㅡㄴㅈㅣㄹㅏ|||p,f,eusi
s|ㅇㅣㅆㄴㅡㄴㅈㅣㄹㅏ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄴㅡㄴㅈㅣㄹㅏ|ㅇㅓㅂㅅㄷㅏ||
# -(으)니
s|ㅇㅡㄴㅣ|||p,f,eusi,euo,sao,jao
s|ㄴㅣ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅣ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅡㄴㅣ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄴㅣ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㄹㅇㅡㄴㅣ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅡㄴㅣ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅣ|ㅎㄷㅏ||adj,ida,-겠,-었,-시||[ㅏㅓㅑㅕ]
# -(으)니까
s|ㄴㅣㄲㅏ|||eusi
s|ㅇㅡㄴㅣㄲㅏ|||p,f
s|ㄴㅣㄲㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅡㄴㅣㄲㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㅣㄲㅏ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅜㄴㅣㄲㅏ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㄹㅇㅡㄴㅣㄲㅏ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅡㄴㅣㄲㅏ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅣㄲㅏ|ㅎㄷㅏ||adj,ida,-겠,-었,-시||[ㅏㅓㅑㅕ]
# -(으)니까느루
s|ㅇㅡㄴㅣㄲㅏㄴㅡㄹㅜ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅣㄲㅏㄴㅡㄹㅜ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅣㄲㅏㄴㅡㄹㅜ|ㅅㄷㅏ||v,adj
s|ㄴㅣㄲㅏㄴㅡㄹㅜ|ㅎㄷㅏ||adj
s|ㄴㅣㄲㅏㄴㅡㄹㅜ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㄴㅣㄲㅏㄴㅡㄹㅜ|ㄷㄷㅏ||v,adj
s|ㄴㅣㄲㅏㄴㅡㄹㅜ|||eusi
s|ㅇㅡㄴㅣㄲㅏㄴㅡㄹㅜ|||p,f
# -(으)니까는
s|ㅇㅡㄴㅣㄲㅏㄴㅡㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅣㄲㅏㄴㅡㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅣㄲㅏㄴㅡㄴ|ㅅㄷㅏ||v,adj
s|ㄴㅣㄲㅏㄴㅡㄴ|ㅎㄷㅏ||adj
s|ㄴㅣㄲㅏㄴㅡㄴ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㄴㅣㄲㅏㄴㅡㄴ|ㄷㄷㅏ||v,adj
s|ㄴㅣㄲㅏㄴㅡㄴ|||eusi
s|ㅇㅡㄴㅣㄲㅏㄴㅡㄴ|||p,f
# -(으)니깐
s|ㄴㅣㄲㅏㄴ|ㄷㅏ||v,adj,ida
s|ㅇㅡㄴㅣㄲㅏㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅣㄲㅏㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅣㄲㅏㄴ|ㅅㄷㅏ||v,adj
s|ㄴㅣㄲㅏㄴ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅣㄲㅏㄴ|ㄷㄷㅏ||v,adj
s|ㄴㅣㄲㅏㄴ|||eusi
s|ㅇㅡㄴㅣㄲㅏㄴ|||p,f
# -(으/느)니라
s|ㄴㅣㄹㅏ|ㄷㅏ||adj,ida
s|ㄴㅣㄹㅏ|ㄹㄷㅏ||adj
s|ㄴㅡㄴㅣㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅡㄴㅣㄹㅏ|ㄷㅏ||adj
s|ㅇㅜㄴㅣㄹㅏ|ㅂㄷㅏ||adj
s|ㅇㅡㄴㅣㄹㅏ|ㅅㄷㅏ||adj
s|ㄴㅣㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅣㄹㅏ|ㄷㄷㅏ||adj
s|ㄴㅣㄹㅏ|||eusi
s|ㅇㅡㄴㅣㄹㅏ|||p,f,eusi
# -(으/느)니만치
s|ㄴㅣㅁㅏㄴㅊㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄴㅣㅁㅏㄴㅊㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅣㅁㅏㄴㅊㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅣㅁㅏㄴㅊㅣ|ㅅㄷㅏ||v,adj
s|ㄴㅣㅁㅏㄴㅊㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅣㅁㅏㄴㅊㅣ|ㄷㄷㅏ||v,adj
s|ㄴㅣㅁㅏㄴㅊㅣ|||eusi
s|ㄴㅡㄴㅣㅁㅏㄴㅊㅣ|||eusi
s|ㅇㅡㄴㅣㅁㅏㄴㅊㅣ|||p,f
# -(으/느)니만큼
s|ㄴㅣㅁㅏㄴㅋㅡㅁ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄴㅣㅁㅏㄴㅋㅡㅁ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅣㅁㅏㄴㅋㅡㅁ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅣㅁㅏㄴㅋㅡㅁ|ㅅㄷㅏ||v,adj
s|ㄴㅣㅁㅏㄴㅋㅡㅁ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㅣㅁㅏㄴㅋㅡㅁ|ㄷㄷㅏ||v,adj
s|ㄴㅣㅁㅏㄴㅋㅡㅁ|||eusi
s|ㄴㅡㄴㅣㅁㅏㄴㅋㅡㅁ|||eusi
s|ㅇㅡㄴㅣㅁㅏㄴㅋㅡㅁ|||p,f
# -다가
s|ㄷㅏㄱㅏ|||p,eusi
s|ㄷㅏㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시|2
# -다가는
s|ㄷㅏㄱㅏㄴㅡㄴ|ㄷㅏ||v,adj,ida
s|ㄷㅏㄱㅏㄴㅡㄴ|||p,f,eusi
# -다간
s|ㄷㅏㄱㅏㄴ|ㄷㅏ||v,adj
s|ㄷㅏㄱㅏㄴ|||p,f,eusi
# -다마다
s|ㄷㅏㅁㅏㄷㅏ|||p,eusi
# -다시피
s|ㄷㅏㅅㅣㅍㅣ|ㄷㅏ||v,adj
s|ㄷㅏㅅㅣㅍㅣ|||p,f
s|ㅇㅣㅆㄷㅏㅅㅣㅍㅣ|ㅇㅣㅆㄷㅏ||
s|ㅇㅓㅂㅅㄷㅏㅅㅣㅍㅣ|ㅇㅓㅂㅅㄷㅏ||
# -단
s|ㄷㅏㄴ|||p,f,eusi
# -더
s|ㄷㅓ|ㄷㅏ|do|v,adj,ida
s|ㄷㅓ||do|p,f,eusi
# -더구나
s|ㄷㅓㄱㅜㄴㅏ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄱㅜㄴㅏ|||p,f,eusi
# -더구려
s|ㄷㅓㄱㅜㄹㅕ|||p,f,eusi
# -더구료
s|ㄷㅓㄱㅜㄹㅛ|||p,f,eusi
# -더구만
s|ㄷㅓㄱㅜㅁㅏㄴ|||p,f,eusi
# -더구먼
s|ㄷㅓㄱㅜㅁㅓㄴ|||p,f,eusi
# -더구면
s|ㄷㅓㄱㅜㅁㅕㄴ|||p,f,eusi
# -더군
s|ㄷㅓㄱㅜㄴ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄱㅜㄴ|||p,f,eusi
# -더냐
s|ㄷㅓㄴㅑ|||p,f,eusi
# -더뇨
s|ㄷㅓㄴㅛ|||p,f,eusi
# -더니
s|ㄷㅓㄴㅣ|||p,f,eusi,euob,euo,sab
s|ㄷㅓㄴㅣ|ㄷㅏ||v,adj,ida,-었,-시|2
# -더니라
s|ㄷㅓㄴㅣㄹㅏ|||p,f,eusi
# -더니마는
s|ㄷㅓㄴㅣㅁㅏㄴㅡㄴ|||p,f,eusi
# -더니만
s|ㄷㅓㄴㅣㅁㅏㄴ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄴㅣㅁㅏㄴ|||p,f,eusi
# -더니이까
s|ㄷㅓㄴㅣㅇㅣㄲㅏ|||p,f,eusi
# -더니이다
s|ㄷㅓㄴㅣㅇㅣㄷㅏ|||p,f,eusi
# -더라도
s|ㄷㅓㄹㅏㄷㅗ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄹㅏㄷㅗ|||p,f,eusi
# -더이까
s|ㄷㅓㅇㅣㄲㅏ|||p,f,eusi
# -더이다
s|ㄷㅓㅇㅣㄷㅏ|||p,f,eusi
# -던
s|ㄷㅓㄴ|||p,f,eusi
s|ㄷㅓㄴ|ㄷㅏ||v,adj,ida,-었,-시|2
# -던가
s|ㄷㅓㄴㄱㅏ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄴㄱㅏ|||p,f,eusi
# -던감
s|ㄷㅓㄴㄱㅏㅁ|||p,f,eusi
# -던걸
s|ㄷㅓㄴㄱㅓㄹ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄴㄱㅓㄹ|||p,f,eusi
# -던고
s|ㄷㅓㄴㄱㅗ|||p,f,eusi
# -던데
s|ㄷㅓㄴㄷㅔ|||p,f,eusi
s|ㄷㅓㄴㄷㅔ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄷㅓㄴㄷㅔㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -던들
s|ㄷㅓㄴㄷㅡㄹ|||p
# -던지
s|ㄷㅓㄴㅈㅣ|ㄷㅏ||v,adj,ida
s|ㄷㅓㄴㅈㅣ|||p,f,eusi
# -데요
s|ㄷㅔㅇㅛ|ㄷㅏ||v,adj,ida
s|ㄷㅔㅇㅛ|||p,f,eusi
# -도다
s|ㄷㅗㄷㅏ|||p,f,eusi
# -도록
s|ㄷㅗㄹㅗㄱ|||eusi
s|ㄷㅗㄹㅗㄱ|ㄷㅏ||v,adj,ida,-시|2
# -(으)되
s|ㄷㅗㅣ|||eusi
s|ㅇㅡㄷㅗㅣ|||p,f
s|ㄷㅗㅣ|ㄷㅏ||v,adj,ida,-었,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄷㅗㅣ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄷㅗㅣ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄷㅗㅣ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄷㅗㅣ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄷㅗㅣ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -드구나
s|ㄷㅡㄱㅜㄴㅏ|||p,f,eusi
# -드구료
s|ㄷㅡㄱㅜㄹㅛ|||p,f,eusi
# -드구면
s|ㄷㅡㄱㅜㅁㅕㄴ|||p,f,eusi
# -드군
s|ㄷㅡㄱㅜㄴ|||p,f,eusi
# -드냐
s|ㄷㅡㄴㅑ|||p,f,eusi
# -드니
s|ㄷㅡㄴㅣ|||p,f,eusi
# -드니라
s|ㄷㅡㄴㅣㄹㅏ|||p,f,eusi
# -드라
s|ㄷㅡㄹㅏ|||p,f,eusi
# -드라도
s|ㄷㅡㄹㅏㄷㅗ|||p,f,eusi
# -드라면
s|ㄷㅡㄹㅏㅁㅕㄴ|||p
# -드래도
s|ㄷㅡㄹㅐㄷㅗ|||p,f,eusi
# -든
s|ㄷㅡㄴ|||p,eusi
# -든가
s|ㄷㅡㄴㄱㅏ|||p,eusi
# -든걸
s|ㄷㅡㄴㄱㅓㄹ|||p,f,eusi
# -든고
s|ㄷㅡㄴㄱㅗ|||p,f,eusi
# -든데
s|ㄷㅡㄴㄷㅔ|||p,f,eusi
# -든들
s|ㄷㅡㄴㄷㅡㄹ|||p
# -든지
s|ㄷㅡㄴㅈㅣ|||p,eusi
s|ㄷㅡㄴㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시|2
s|ㄷㅡㄴㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시|2
s|ㄷㅡㄴ|ㄷㅏ||v,adj,ida,-었,-시|2
# -듯
s|ㄷㅡㅅ|ㄷㅏ||v,adj,ida
s|ㄷㅡㅅ|||p,f,eusi
# -듯이
s|ㄷㅡㅅㅇㅣ|ㄷㅏ||v,adj,ida
s|ㄷㅡㅅㅇㅣ|||p,f,eusi
# -디
s|ㄷㅣ|||p,f,eusi
# -(으)라
s|ㅇㅏㄴㅣㄹㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏ|||eusi,do
s|ㄹㅏ|ㄷㅏ||v,-시||{vowel}
s|ㅇㅡㄹㅏ|ㄷㅏ||v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅏ|ㅂㄷㅏ||v,-시|1
s|ㄹㅇㅡㄹㅏ|ㄷㄷㅏ||v,-시
s|ㅇㅡㄹㅏ|ㅅㄷㅏ||v,-시||{vowel}
# -(으)라고
s|ㅇㅏㄴㅣㄹㅏㄱㅗ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄱㅗ|||eusi,do
s|ㄹㅏㄱㅗ|ㄷㅏ||v,adj,ida,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅏㄱㅗ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅏㄱㅗ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㅏㄱㅗ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㅏㄱㅗ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㅏㄱㅗ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄹㅏㄱㅗㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅏㄱㅗㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅏㄱㅗㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㅏㄱㅗㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㅏㄱㅗㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㅏㄱㅗㅇㅛ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄹㅐ|ㄷㅏ||v,adj,ida,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅐ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅐ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㅐ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㅐ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㅐ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄹㅐㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅐㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅐㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㅐㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㅐㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㅐㅇㅛ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄹㅏㄴㅡㄴ|ㄷㅏ||v,adj,ida,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅏㄴㅡㄴ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅏㄴㅡㄴ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㅏㄴㅡㄴ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㅏㄴㅡㄴ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㅏㄴㅡㄴ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으)라구
s|ㄹㅏㄱㅜ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㄱㅜ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄱㅜ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄱㅜ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄱㅜ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄱㅜ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄱㅜ|||eusi,do
# -(으)라나
s|ㅇㅡㄹㅏㄴㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄴㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴㅏ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴㅏ|||eusi,do
# -(으)라네
s|ㄹㅏㄴㅔ|ㄹㄷㅏ||v
s|ㅇㅜㄹㅏㄴㅔ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴㅔ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴㅔ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴㅔ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴㅔ|||eusi,do
# -(으)라느니
s|ㄹㅏㄴㅡㄴㅣ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㄴㅡㄴㅣ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄴㅡㄴㅣ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴㅡㄴㅣ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴㅡㄴㅣ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴㅡㄴㅣ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴㅡㄴㅣ|||eusi,do
# -(으)라니
s|ㅇㅡㄹㅏㄴㅣ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄴㅣ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴㅣ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴㅣ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴㅣ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴㅣ|||eusi,do
# -(으)라니까
s|ㅇㅡㄹㅏㄴㅣㄲㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄴㅣㄲㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴㅣㄲㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴㅣㄲㅏ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴㅣㄲㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴㅣㄲㅏ|||eusi,do
# -라도
s|ㅇㅏㄴㅣㄹㅏㄷㅗ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄷㅗ|ㄷㅏ||ida
# -(으)라며
s|ㄹㅏㅁㅕ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅁㅕ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅁㅕ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅁㅕ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅁㅕ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅁㅕ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅁㅕ|||eusi,do
# -(으)라면
s|ㅇㅡㄹㅏㅁㅕㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅁㅕㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅁㅕㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅁㅕㄴ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅁㅕㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅁㅕㄴ|||eusi,do
# -(으)라면서
s|ㄹㅏㅁㅕㄴㅅㅓ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅁㅕㄴㅅㅓ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅁㅕㄴㅅㅓ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅁㅕㄴㅅㅓ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅁㅕㄴㅅㅓ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅁㅕㄴㅅㅓ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅁㅕㄴㅅㅓ|||eusi,do
# -라서
s|ㅇㅏㄴㅣㄹㅏㅅㅓ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅅㅓ|||eusi
s|ㄹㅏㅅㅓ|ㄷㅏ||adj,particle,ida||[ㅣ]
# -(으)라손
s|ㄹㅏㅅㅗㄴ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅅㅗㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅅㅗㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅅㅗㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅅㅗㄴ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅅㅗㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅅㅗㄴ|||eusi,do
# -라야
s|ㅇㅏㄴㅣㄹㅏㅇㅑ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅇㅑ|ㄷㅏ||ida
s|ㄹㅏㅇㅑ|||eusi
# -라야만
s|ㅇㅏㄴㅣㄹㅏㅇㅑㅁㅏㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅇㅑㅁㅏㄴ|ㄷㅏ||ida
s|ㄹㅏㅇㅑㅁㅏㄴ|||eusi
# -(으)라오
s|ㄹㅏㅇㅗ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅇㅗ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅇㅗ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅇㅗ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅇㅗ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅇㅗ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅇㅗ|||eusi,do
# -(으)라지
s|ㄹㅏㅈㅣ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅈㅣ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅈㅣ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅈㅣ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅈㅣ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅈㅣ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅈㅣ|||eusi,do
# -(으)락
s|ㅇㅡㄹㅏㄱ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅏㄱ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅏㄱ|ㅅㄷㅏ||v,adj
s|ㄹㅏㄱ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅏㄱ|ㄷㄷㅏ||v,adj
# -(으)란
s|ㅇㅡㄹㅏㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴ|||eusi,do
# -(으)란다
s|ㄹㅏㄴㄷㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㄴㄷㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅏㄴㄷㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㄴㄷㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㄴㄷㅏ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㄴㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㄴㄷㅏ|||eusi,do
# -(으)람
s|ㅇㅡㄹㅏㅁ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅁ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅁ|ㅅㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅁ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅁ|||eusi,do
# -(으)랍니까
s|ㄹㅏㅂㄴㅣㄲㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅂㄴㅣㄲㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅂㄴㅣㄲㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅂㄴㅣㄲㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅂㄴㅣㄲㅏ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅂㄴㅣㄲㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅂㄴㅣㄲㅏ|||eusi,do
# -(으)랍니다
s|ㄹㅏㅂㄴㅣㄷㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅏㅂㄴㅣㄷㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅏㅂㄴㅣㄷㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅏㅂㄴㅣㄷㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅏㅂㄴㅣㄷㅏ|ㄷㄷㅏ||v
s|ㅇㅏㄴㅣㄹㅏㅂㄴㅣㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅂㄴㅣㄷㅏ|||eusi
# -랍시고
s|ㅇㅏㄴㅣㄹㅏㅂㅅㅣㄱㅗ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅏㅂㅅㅣㄱㅗ|ㄷㅏ||ida
s|ㄹㅏㅂㅅㅣㄱㅗ|||eusi
# -(으)래
s|ㅇㅏㄴㅣㄹㅐ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅐ|||eusi
# -(으)래요
s|ㅇㅏㄴㅣㄹㅐㅇㅛ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅐㅇㅛ|||eusi
# -(으)랴
s|ㄹㅑ|ㄹㄷㅏ||v
s|ㅇㅜㄹㅑ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅑ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅑ|ㄷㄷㅏ||v
s|ㄹㅑ|||eusi
# -(으)러
s|ㄹㅓ|ㄷㅏ||v,ida
s|ㄹㅓ|||eusi
s|ㄹㅓ|ㄷㅏ||v,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅓ|ㄷㅏ||v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅓ|ㅂㄷㅏ||v,-시|1
s|ㄹㅇㅡㄹㅓ|ㄷㄷㅏ||v,-시
s|ㅇㅡㄹㅓ|ㅅㄷㅏ||v,-시||{vowel}
# -러니
s|ㅇㅏㄴㅣㄹㅓㄴㅣ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄴㅣ|ㄷㅏ||ida
s|ㄹㅓㄴㅣ|||eusi
# -러니라
s|ㅇㅏㄴㅣㄹㅓㄴㅣㄹㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄴㅣㄹㅏ|ㄷㅏ||ida
s|ㄹㅓㄴㅣㄹㅏ|||eusi
# -러니이까
s|ㅇㅏㄴㅣㄹㅓㄴㅣㅇㅣㄲㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄴㅣㅇㅣㄲㅏ|ㄷㅏ||ida
s|ㄹㅓㄴㅣㅇㅣㄲㅏ|||eusi
# -러니이다
s|ㅇㅏㄴㅣㄹㅓㄴㅣㅇㅣㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄴㅣㅇㅣㄷㅏ|ㄷㅏ||ida
s|ㄹㅓㄴㅣㅇㅣㄷㅏ|||eusi
# -러라
s|ㅇㅏㄴㅣㄹㅓㄹㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄹㅏ|ㄷㅏ||ida
s|ㄹㅓㄹㅏ|||eusi
# -러이까
s|ㅇㅏㄴㅣㄹㅓㅇㅣㄲㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㅇㅣㄲㅏ|ㄷㅏ||ida
s|ㄹㅓㅇㅣㄲㅏ|||eusi
# -러이다
s|ㅇㅏㄴㅣㄹㅓㅇㅣㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㅇㅣㄷㅏ|ㄷㅏ||ida
s|ㄹㅓㅇㅣㄷㅏ|||eusi
# -런가
s|ㅇㅏㄴㅣㄹㅓㄴㄱㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄴㄱㅏ|ㄷㅏ||ida
s|ㄹㅓㄴㄱㅏ|||eusi
# -런들
s|ㅇㅏㄴㅣㄹㅓㄴㄷㅡㄹ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅓㄴㄷㅡㄹ|ㄷㅏ||ida
s|ㄹㅓㄴㄷㅡㄹ|||eusi
# -(으)려
s|ㅇㅡㄹㅕ|ㄷㅏ||v
s|ㅇㅜㄹㅕ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕ|ㄷㄷㅏ||v
s|ㄹㅕ|||eusi
s|ㅇㅡㄹㅕ|||p
# -(으)려거든
s|ㄹㅕㄱㅓㄷㅡㄴ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㄱㅓㄷㅡㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅕㄱㅓㄷㅡㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㄱㅓㄷㅡㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㄱㅓㄷㅡㄴ|ㄷㄷㅏ||v
s|ㄹㅕㄱㅓㄷㅡㄴ|||eusi
s|ㅇㅡㄹㅕㄱㅓㄷㅡㄴ|||p
# -(으)려고
s|ㄹㅕㄱㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㄱㅗ|ㅂㄷㅏ||v,adj
s|ㄹㅇㅡㄹㅕㄱㅗ|ㄷㄷㅏ||v,adj
s|ㄹㅕㄱㅗ|||eusi
s|ㅇㅡㄹㅕㄱㅗ|||p
s|ㄹㅕㄱㅗ|ㄷㅏ||v,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅕㄱㅗ|ㄷㅏ||v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅕㄱㅗ|ㅂㄷㅏ||v,-시|1
s|ㄹㅇㅡㄹㅕㄱㅗ|ㄷㄷㅏ||v,-시
s|ㅇㅡㄹㅕㄱㅗ|ㅅㄷㅏ||v,-시||{vowel}
s|ㄹㅕㅁㅕㄴ|ㄷㅏ||v,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅕㅁㅕㄴ|ㄷㅏ||v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅕㅁㅕㄴ|ㅂㄷㅏ||v,-시|1
s|ㄹㅇㅡㄹㅕㅁㅕㄴ|ㄷㄷㅏ||v,-시
s|ㅇㅡㄹㅕㅁㅕㄴ|ㅅㄷㅏ||v,-시||{vowel}
# -(으)려나
s|ㄹㅕㄴㅏ|ㄷㅏ||v,adj,ida
s|ㄹㅕㄴㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㄴㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅕㄴㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㄴㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅕㄴㅏ|||eusi
s|ㅇㅡㄹㅕㄴㅏ|||p
# -(으)려니
s|ㄹㅕㄴㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㄴㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅕㄴㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㄴㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅕㄴㅣ|||eusi
s|ㅇㅡㄹㅕㄴㅣ|||p
# -(으)려니와
s|ㄹㅕㄴㅣㅇㅗㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅣㅇㅗㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㄴㅣㅇㅗㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅣㅇㅗㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅕㄴㅣㅇㅗㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㄴㅣㅇㅗㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅕㄴㅣㅇㅗㅏ|||eusi
s|ㅇㅡㄹㅕㄴㅣㅇㅗㅏ|||p
# -(으)려든
s|ㄹㅕㄷㅡㄴ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㄷㅡㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅕㄷㅡㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㄷㅡㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㄷㅡㄴ|ㄷㄷㅏ||v
s|ㄹㅕㄷㅡㄴ|||eusi
s|ㅇㅡㄹㅕㄷㅡㄴ|||p
# -(으)려마
s|ㄹㅕㅁㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㅁㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅕㅁㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㅁㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㅁㅏ|ㄷㄷㅏ||v
s|ㄹㅕㅁㅏ|||eusi
s|ㅇㅡㄹㅕㅁㅏ|||p
# -(으)려면
s|ㄹㅕㅁㅕㄴ|ㄷㅏ||v,adj,ida
s|ㄹㅕㅁㅕㄴ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㅁㅕㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㅁㅕㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅕㅁㅕㄴ|ㅅㄷㅏ||v,adj
s|ㄹㅕㅁㅕㄴ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㅁㅕㄴ|ㄷㄷㅏ||v,adj
s|ㄹㅕㅁㅕㄴ|||eusi
s|ㅇㅡㄹㅕㅁㅕㄴ|||p
# -(으)려무나
s|ㄹㅕㅁㅜㄴㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㅁㅜㄴㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅕㅁㅜㄴㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㅁㅜㄴㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㅁㅜㄴㅏ|ㄷㄷㅏ||v
s|ㄹㅕㅁㅜㄴㅏ|||eusi
s|ㅇㅡㄹㅕㅁㅜㄴㅏ|||p
# -(으)련
s|ㅇㅡㄹㅕㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅕㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㄴ|ㄷㄷㅏ||v
s|ㄹㅕㄴ|||eusi
s|ㅇㅡㄹㅕㄴ|||p
# -(으)련마는
s|ㄹㅕㄴㅁㅏㄴㅡㄴ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅁㅏㄴㅡㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㄴㅁㅏㄴㅡㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅁㅏㄴㅡㄴ|ㅅㄷㅏ||v,adj
s|ㄹㅕㄴㅁㅏㄴㅡㄴ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㄴㅁㅏㄴㅡㄴ|ㄷㄷㅏ||v,adj
s|ㄹㅕㄴㅁㅏㄴㅡㄴ|||eusi
s|ㅇㅡㄹㅕㄴㅁㅏㄴㅡㄴ|||p
# -(으)련만
s|ㄹㅕㄴㅁㅏㄴ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅁㅏㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㄴㅁㅏㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅕㄴㅁㅏㄴ|ㅅㄷㅏ||v,adj
s|ㄹㅕㄴㅁㅏㄴ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㄴㅁㅏㄴ|ㄷㄷㅏ||v,adj
s|ㄹㅕㄴㅁㅏㄴ|||eusi
s|ㅇㅡㄹㅕㄴㅁㅏㄴ|||p
# -(으)렴
s|ㄹㅕㅁ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㅁ|ㄷㅏ||v
s|ㅇㅜㄹㅕㅁ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㅁ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㅁ|ㄷㄷㅏ||v
s|ㄹㅕㅁ|||eusi
s|ㅇㅡㄹㅕㅁ|||p
# -(으)렵니까
s|ㄹㅕㅂㄴㅣㄲㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㅂㄴㅣㄲㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅕㅂㄴㅣㄲㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㅂㄴㅣㄲㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㅂㄴㅣㄲㅏ|ㄷㄷㅏ||v
s|ㄹㅕㅂㄴㅣㄲㅏ|||eusi
s|ㅇㅡㄹㅕㅂㄴㅣㄲㅏ|||p
# -(으)렵니다
s|ㄹㅕㅂㄴㅣㄷㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅕㅂㄴㅣㄷㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅕㅂㄴㅣㄷㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅕㅂㄴㅣㄷㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅕㅂㄴㅣㄷㅏ|ㄷㄷㅏ||v
s|ㄹㅕㅂㄴㅣㄷㅏ|||eusi
s|ㅇㅡㄹㅕㅂㄴㅣㄷㅏ|||p
# -(으)렷다
s|ㄹㅕㅅㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅕㅅㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅕㅅㄷㅏ|ㅂㄷㅏ||v,adj
"""

    private const val BASE_RULES_PART_2 = """
s|ㅇㅡㄹㅕㅅㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅕㅅㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅕㅅㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅕㅅㄷㅏ|||eusi
s|ㅇㅡㄹㅕㅅㄷㅏ|||p
# -로고
s|ㅇㅏㄴㅣㄹㅗㄱㅗ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅗ|ㄷㅏ||ida
s|ㄹㅗㄱㅗ|||eusi
# -로고나
s|ㅇㅏㄴㅣㄹㅗㄱㅗㄴㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅗㄴㅏ|ㄷㅏ||ida
s|ㄹㅗㄱㅗㄴㅏ|||eusi
# -로구나
s|ㅇㅏㄴㅣㄹㅗㄱㅜㄴㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㄴㅏ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㄴㅏ|||eusi
# -로구려
s|ㅇㅏㄴㅣㄹㅗㄱㅜㄹㅕ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㄹㅕ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㄹㅕ|||eusi
# -로구료
s|ㅇㅏㄴㅣㄹㅗㄱㅜㄹㅛ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㄹㅛ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㄹㅛ|||eusi
# -로구만
s|ㅇㅏㄴㅣㄹㅗㄱㅜㅁㅏㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㅁㅏㄴ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㅁㅏㄴ|||eusi
# -로구먼
s|ㅇㅏㄴㅣㄹㅗㄱㅜㅁㅓㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㅁㅓㄴ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㅁㅓㄴ|||eusi
# -로구면
s|ㅇㅏㄴㅣㄹㅗㄱㅜㅁㅕㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㅁㅕㄴ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㅁㅕㄴ|||eusi
# -로군
s|ㅇㅏㄴㅣㄹㅗㄱㅜㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄱㅜㄴ|ㄷㅏ||ida
s|ㄹㅗㄱㅜㄴ|||eusi
# -로다
s|ㅇㅏㄴㅣㄹㅗㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄷㅏ|ㄷㅏ||ida
s|ㄹㅗㄷㅏ|||eusi
# -로되
s|ㅇㅏㄴㅣㄹㅗㄷㅗㅣ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄷㅗㅣ|ㄷㅏ||ida
s|ㄹㅗㄷㅗㅣ|||eusi
# -로라
s|ㅇㅏㄴㅣㄹㅗㄹㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㄹㅏ|ㄷㅏ||ida
# -로서니
s|ㅇㅏㄴㅣㄹㅗㅅㅓㄴㅣ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㅅㅓㄴㅣ|ㄷㅏ||ida
# -로세
s|ㅇㅏㄴㅣㄹㅗㅅㅔ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㄹㅗㅅㅔ|ㄷㅏ||ida
s|ㄹㅗㅅㅔ|||eusi
# -(으)리
s|ㅇㅡㄹㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅣ|||eusi,euo
s|ㅇㅡㄹㅣ|||p
# -(으)리까
s|ㅇㅜㄹㅣㄲㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄲㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅣㄲㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㄲㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅣㄲㅏ|||eusi,euo
s|ㅇㅡㄹㅣㄲㅏ|||p
# -(으)리니
s|ㅇㅡㄹㅣㄴㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㄴㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄴㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅇㅡㄹㅣㄴㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅣㄴㅣ|||eusi,euo
s|ㅇㅡㄹㅣㄴㅣ|||p
# -(으)리니라
s|ㄹㅣㄴㅣㄹㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄴㅣㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㄴㅣㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄴㅣㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅣㄴㅣㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㄴㅣㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅣㄴㅣㄹㅏ|||eusi,euo
s|ㅇㅡㄹㅣㄴㅣㄹㅏ|||p
# -(으)리다
s|ㅇㅡㄹㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅣㄷㅏ|||eusi,euo
s|ㅇㅡㄹㅣㄷㅏ|||p
# -(으)리라
s|ㅇㅡㄹㅣㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅣㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅣㄹㅏ|||eusi
s|ㅇㅡㄹㅣㄹㅏ|||p
# -(으)리로다
s|ㄹㅣㄹㅗㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄹㅗㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㄹㅗㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㄹㅗㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅣㄹㅗㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㄹㅗㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅣㄹㅗㄷㅏ|||eusi,euo
s|ㅇㅡㄹㅣㄹㅗㄷㅏ|||p
# -(으)리만치
s|ㄹㅣㅁㅏㄴㅊㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅣㅁㅏㄴㅊㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㅁㅏㄴㅊㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㅁㅏㄴㅊㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅣㅁㅏㄴㅊㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㅁㅏㄴㅊㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅣㅁㅏㄴㅊㅣ|||eusi,euo
s|ㅇㅡㄹㅣㅁㅏㄴㅊㅣ|||p
# -(으)리만큼
s|ㄹㅣㅁㅏㄴㅋㅡㅁ|ㄷㅏ||v,adj,ida
s|ㄹㅣㅁㅏㄴㅋㅡㅁ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅣㅁㅏㄴㅋㅡㅁ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㅁㅏㄴㅋㅡㅁ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㅁㅏㄴㅋㅡㅁ|ㅅㄷㅏ||v,adj
s|ㄹㅣㅁㅏㄴㅋㅡㅁ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㅁㅏㄴㅋㅡㅁ|ㄷㄷㅏ||v,adj
s|ㄹㅣㅁㅏㄴㅋㅡㅁ|||eusi,euo
s|ㅇㅡㄹㅣㅁㅏㄴㅋㅡㅁ|||p
# -(으)리오
s|ㄹㅣㅇㅗ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅣㅇㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅣㅇㅗ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅣㅇㅗ|ㅅㄷㅏ||v,adj
s|ㄹㅣㅇㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅣㅇㅗ|ㄷㄷㅏ||v,adj
s|ㄹㅣㅇㅗ|||eusi,euo
s|ㅇㅡㄹㅣㅇㅗ|||p
# -(으)마
s|ㅇㅡㅁㅏ|ㄷㅏ||v
s|ㅇㅜㅁㅏ|ㅂㄷㅏ||v
s|ㅇㅡㅁㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅁㅏ|ㄷㄷㅏ||v
# -(으)매
s|ㅇㅜㅁㅐ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅁㅐ|ㅅㄷㅏ||v,adj
s|ㅁㅐ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅁㅐ|ㄷㄷㅏ||v,adj
s|ㅁㅐ|||eusi
s|ㅇㅡㅁㅐ|||p,f
# -(으)며
s|ㅁㅕ|ㄹㄷㅏ||v,adj
s|ㅁㅕ|||eusi
s|ㅇㅡㅁㅕ|||p,f
s|ㅁㅕ|ㄷㅏ||v,adj,ida,-었,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㅁㅕ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㅁㅕ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㅁㅕ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㅁㅕ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅁㅕ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)면
s|ㅇㅡㅁㅕㄴ|||p,f
s|ㅁㅕㄴ|ㄷㅏ||v,adj,ida,-었,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㅁㅕㄴ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㅁㅕㄴ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㅁㅕㄴ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㅁㅕㄴ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅁㅕㄴ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)면서
s|ㅁㅕㄴㅅㅓ|ㄹㄷㅏ||v,adj
s|ㅁㅕㄴㅅㅓ|||eusi
s|ㅇㅡㅁㅕㄴㅅㅓ|||p,f
s|ㅁㅕㄴㅅㅓ|ㄷㅏ||v,adj,ida,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㅁㅕㄴㅅㅓ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㅁㅕㄴㅅㅓ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㅁㅕㄴㅅㅓ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㅁㅕㄴㅅㅓ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅁㅕㄴㅅㅓ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으)므로
s|ㅁㅡㄹㅗ|ㄹㄷㅏ||v,adj
s|ㅁㅡㄹㅗ|||eusi
s|ㅇㅡㅁㅡㄹㅗ|||p,f
s|ㅁㅡㄹㅗ|ㄷㅏ||v,adj,ida,-었,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㅁㅡㄹㅗ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㅁㅡㄹㅗ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㅁㅡㄹㅗ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㅁㅡㄹㅗ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅁㅡㄹㅗ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)사
s|ㅇㅡㅅㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅅㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅅㅏ|ㅅㄷㅏ||v,adj
s|ㅅㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅅㅏ|ㄷㄷㅏ||v,adj
# -사오
s|ㅅㅏㅇㅗ|ㄷㅏ|sao|v,adj
s|ㅅㅏㅇㅗ||sao|p,f
# -사오니까
s|ㅅㅏㅇㅗㄴㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㄴㅣㄲㅏ|||p,f
# -사오리까
s|ㅅㅏㅇㅗㄹㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㄹㅣㄲㅏ|||p,f
# -사오리다
s|ㅅㅏㅇㅗㄹㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㄹㅣㄷㅏ|||p,f
# -사오리이까
s|ㅅㅏㅇㅗㄹㅣㅇㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㄹㅣㅇㅣㄲㅏ|||p,f
# -사오리이다
s|ㅅㅏㅇㅗㄹㅣㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㄹㅣㅇㅣㄷㅏ|||p,f
# -사오이다
s|ㅅㅏㅇㅗㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㅇㅣㄷㅏ|||p,f
# -사옵
s|ㅅㅏㅇㅗㅂ|ㄷㅏ|saob|v,adj
s|ㅅㅏㅇㅗㅂ||saob|p,f
# -사옵니까
s|ㅅㅏㅇㅗㅂㄴㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㅂㄴㅣㄲㅏ|||p,f
# -사옵니다
s|ㅅㅏㅇㅗㅂㄴㅣㄷㅏ|||p,f
# -사옵디까
s|ㅅㅏㅇㅗㅂㄷㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㅂㄷㅣㄲㅏ|||p,f
# -사옵디다
s|ㅅㅏㅇㅗㅂㄷㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㅂㄷㅣㄷㅏ|||p,f
# -사와
s|ㅅㅏㅇㅗㅏ|||p,f
# -사외다
s|ㅅㅏㅇㅗㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅏㅇㅗㅣㄷㅏ|||p,f
# -(으)사이다
s|ㅇㅡㅅㅏㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅅㅏㅇㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅅㅏㅇㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅅㅏㅇㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅅㅏㅇㅣㄷㅏ|ㄷㄷㅏ||v,adj
# -삽
s|ㅅㅏㅂ|ㄷㅏ|sab|v,adj
s|ㅅㅏㅂ||sab|p,f
# -(으)세
s|ㅇㅡㅅㅔ|ㄷㅏ||v
s|ㅇㅜㅅㅔ|ㅂㄷㅏ||v
s|ㅇㅡㅅㅔ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅅㅔ|ㄷㄷㅏ||v
# -(으)세요
s|ㅅㅔㅇㅛ|ㄷㅏ||v,adj,ida
s|ㅇㅜㅅㅔㅇㅛ|ㅂㄷㅏ||v,adj
s|ㅅㅔㅇㅛ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅅㅔㅇㅛ|ㄷㄷㅏ||v,adj
s|ㅅㅔㅇㅛ|ㅅㅣㄷㅏ||-시|1
s|ㄱㅖㅅㅔㅇㅛ|ㄱㅖㅅㅣㄷㅏ||v,adj,ida
s|ㅁㅜㅅㅔㅇㅛ|ㅁㅜㅅㅣㄷㅏ||v,adj,ida|2
s|ㄷㅡㅅㅔㅇㅛ|ㄷㅡㅅㅣㄷㅏ||v,adj,ida
s|ㅈㅏㅂㅅㅜㅅㅔㅇㅛ|ㅈㅏㅂㅅㅜㅅㅣㄷㅏ||v,adj,ida
# -(으)셔요
s|ㅇㅜㅅㅕㅇㅛ|ㅂㄷㅏ||v,adj
s|ㄹㅇㅡㅅㅕㅇㅛ|ㄷㄷㅏ||v,adj
# -소
s|ㅅㅗ|||p,f
# -소다
s|ㅅㅗㄷㅏ|||p,f
# -(으)소서
s|ㅇㅡㅅㅗㅅㅓ|ㄷㅏ||v,adj
s|ㅇㅜㅅㅗㅅㅓ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅅㅗㅅㅓ|ㅅㄷㅏ||v,adj
s|ㅅㅗㅅㅓ|ㅎㄷㅏ||adj
s|ㅅㅗㅅㅓ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅅㅗㅅㅓ|ㄷㄷㅏ||v,adj
# -소이까
s|ㅅㅗㅇㅣㄲㅏ|ㄷㅏ||v,adj,ida
s|ㅅㅗㅇㅣㄲㅏ|||p,f
# -소이다
s|ㅅㅗㅇㅣㄷㅏ|||p,f
# -쇠다
s|ㅅㅗㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅗㅣㄷㅏ|||p,f
# -(스)ㅂ네
s|ㅅㅡㅂㄴㅔ|ㄷㅏ||v,adj
s|ㅅㅡㅂㄴㅔ|||p,f
s|ㅂㄴㅔ|||eusi
# -(스)ㅂ늰다
s|ㅂㄴㅡㅣㄴㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅅㅡㅂㄴㅡㅣㄴㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅡㅂㄴㅡㅣㄴㄷㅏ|||p,f
s|ㅂㄴㅡㅣㄴㄷㅏ|||eusi
# -(스)ㅂ니까
s|ㅅㅡㅂㄴㅣㄲㅏ|||p,f
s|ㅂㄴㅣㄲㅏ|||eusi
s|ㅅㅡㅂㄴㅣㄲㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||{consonant}
s|ㅂㄴㅣㄲㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅂㄴㅣㄲㅏ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
# -(스)ㅂ니다
s|ㅅㅡㅂㄴㅣㄷㅏ|||p,f
s|ㅂㄴㅣㄷㅏ|||eusi
s|ㅅㅡㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||{consonant}
s|ㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅂㄴㅣㄷㅏ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
# -(스)ㅂ디까
s|ㅂㄷㅣㄲㅏ|ㄹㄷㅏ||v,adj
s|ㅅㅡㅂㄷㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅅㅡㅂㄷㅣㄲㅏ|||p,f
s|ㅂㄷㅣㄲㅏ|||eusi
# -(스)ㅂ디다
s|ㅂㄷㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅅㅡㅂㄷㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅡㅂㄷㅣㄷㅏ|||p,f
s|ㅂㄷㅣㄷㅏ|||eusi
# -(스)ㅂ딘다
s|ㅂㄷㅣㄴㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅅㅡㅂㄷㅣㄴㄷㅏ|ㄷㅏ||v,adj
s|ㅅㅡㅂㄷㅣㄴㄷㅏ|||p,f
s|ㅂㄷㅣㄴㄷㅏ|||eusi
# -(스)ㅂ죠
s|ㅂㅈㅛ|ㄹㄷㅏ||v,adj
s|ㅅㅡㅂㅈㅛ|ㄷㅏ||v,adj
s|ㅅㅡㅂㅈㅛ|||p,f
s|ㅂㅈㅛ|||eusi
# -(스)ㅂ지요
s|ㅂㅈㅣㅇㅛ|ㄹㄷㅏ||v,adj
s|ㅅㅡㅂㅈㅣㅇㅛ|ㄷㅏ||v,adj
s|ㅅㅡㅂㅈㅣㅇㅛ|||p,f
s|ㅂㅈㅣㅇㅛ|||eusi
# -(으)시압
s|ㅅㅣㅇㅏㅂ|ㄷㅏ||v
s|ㅅㅣㅇㅏㅂ|ㄹㄷㅏ||v
s|ㅇㅡㅅㅣㅇㅏㅂ|ㄷㅏ||v
s|ㅇㅜㅅㅣㅇㅏㅂ|ㅂㄷㅏ||v
s|ㅇㅡㅅㅣㅇㅏㅂ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅅㅣㅇㅏㅂ|ㄷㄷㅏ||v
# -(으)시어요
s|ㅅㅣㅇㅓㅇㅛ|ㄷㅏ||v,adj,ida
s|ㅇㅡㅅㅣㅇㅓㅇㅛ|ㄷㅏ||v,adj
s|ㅇㅜㅅㅣㅇㅓㅇㅛ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅅㅣㅇㅓㅇㅛ|ㅅㄷㅏ||v,adj
s|ㅅㅣㅇㅓㅇㅛ|ㅎㄷㅏ||adj
s|ㅅㅣㅇㅓㅇㅛ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅅㅣㅇㅓㅇㅛ|ㄷㄷㅏ||v,adj
# -(으)십사
s|ㅅㅣㅂㅅㅏ|ㄷㅏ||v
s|ㅅㅣㅂㅅㅏ|ㄹㄷㅏ||v
s|ㅇㅡㅅㅣㅂㅅㅏ|ㄷㅏ||v
s|ㅇㅜㅅㅣㅂㅅㅏ|ㅂㄷㅏ||v
s|ㅇㅡㅅㅣㅂㅅㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅅㅣㅂㅅㅏ|ㄷㄷㅏ||v
# -(으)십시다
s|ㅅㅣㅂㅅㅣㄷㅏ|ㄷㅏ||v
s|ㅅㅣㅂㅅㅣㄷㅏ|ㄹㄷㅏ||v
s|ㅇㅡㅅㅣㅂㅅㅣㄷㅏ|ㄷㅏ||v
s|ㅇㅜㅅㅣㅂㅅㅣㄷㅏ|ㅂㄷㅏ||v
s|ㅇㅡㅅㅣㅂㅅㅣㄷㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅅㅣㅂㅅㅣㄷㅏ|ㄷㄷㅏ||v
# -(으)십시오
s|ㅅㅣㅂㅅㅣㅇㅗ|ㄷㅏ||v
s|ㅅㅣㅂㅅㅣㅇㅗ|ㄹㄷㅏ||v
s|ㅇㅜㅅㅣㅂㅅㅣㅇㅗ|ㅂㄷㅏ||v
s|ㄹㅇㅡㅅㅣㅂㅅㅣㅇㅗ|ㄷㄷㅏ||v
s|ㅅㅣㅂㅅㅣㅇㅗ|ㅅㅣㄷㅏ||-시
s|ㄱㅖㅅㅣㅂㅅㅣㅇㅗ|ㄱㅖㅅㅣㄷㅏ||v,adj,ida
s|ㅁㅜㅅㅣㅂㅅㅣㅇㅗ|ㅁㅜㅅㅣㄷㅏ||v,adj,ida
s|ㄷㅡㅅㅣㅂㅅㅣㅇㅗ|ㄷㅡㅅㅣㄷㅏ||v,adj,ida
s|ㅈㅏㅂㅅㅜㅅㅣㅂㅅㅣㅇㅗ|ㅈㅏㅂㅅㅜㅅㅣㄷㅏ||v,adj,ida
# -아/어
s|ㅇㅕ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓ|||p,f
s|ㅇㅓ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅗ]
s|ㅓ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅜ]
s|ㅕ|ㅣㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅐ|ㅣㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅗ]
s|ㅓ|ㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏ|ㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅊㅣㄹㅓ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄷㅡㄹㄹㅓ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅜㄹㅓㄹㅓ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄷㅏㄷㅏㄹㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄹㄹㅏ|ㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓ|ㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓ|ㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅜㅓ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㅇㅗㅏ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㄹㅇㅓ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄹㅇㅏ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅓ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅏ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅐ|ㅓㅎㄷㅏ||adj,ida,-겠,-었,-시||{consonant}
s|ㅐ|ㅏㅎㄷㅏ||adj,ida,-겠,-었,-시||{consonant}
s|ㅒ|ㅑㅎㄷㅏ||adj,ida,-겠,-었,-시
s|ㅖ|ㅕㅎㄷㅏ||adj,ida,-겠,-었,-시
s|ㅔ|ㅓㅎㄷㅏ||adj,ida,-겠,-었,-시||{consonant}
s|ㄱㅡㄹㅐ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅣㄹㅐ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅈㅓㄹㅐ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅓㅉㅐ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅎㅐ|ㅎㅏㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅎㅏㅇㅕ|ㅎㅏㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄴㅗㅏ|ㄴㅗㅎㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅍㅓ|ㅍㅜㄷㅏ||v,adj,ida,-겠,-었,-시
w|ㅁㅏ|ㅁㅏㄹㄷㅏ||v
# -아/어다
s|ㅇㅓㄷㅏ|ㄷㅏ||v,adj,ida
s|ㅇㅕㄷㅏ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅎㅏㅇㅕㄷㅏ|ㅎㅏㄷㅏ||v,adj
s|ㅇㅜㅓㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅐㄷㅏ|ㅏㅎㄷㅏ||adj
s|ㅐㄷㅏ|ㅓㅎㄷㅏ||adj
s|ㅖㄷㅏ|ㅕㅎㄷㅏ||adj
s|ㅒㄷㅏ|ㅑㅎㄷㅏ||adj
s|ㄹㅇㅏㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅇㅓㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅏㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㄹㄹㅓㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㄹㅡㄹㅓㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㅇㅓㄷㅏ|||p,f
# -아/어다가
s|ㅏㄷㅏㄱㅏ|ㅏㄷㅏ||v,adj
s|ㅓㄷㅏㄱㅏ|ㅓㄷㅏ||v,adj
s|ㅇㅕㄷㅏㄱㅏ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㄷㅏㄱㅏ|||p,f
s|ㅇㅓㄷㅏㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㄷㅏㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㄷㅏㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㄷㅏㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㄷㅏㄱㅏ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㄷㅏㄱㅏ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㄷㅏㄱㅏ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㄷㅏㄱㅏ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㄷㅏㄱㅏ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㄷㅏㄱㅏ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㄷㅏㄱㅏ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㄷㅏㄱㅏ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㄷㅏㄱㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㄷㅏㄱㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㄷㅏㄱㅏ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㄷㅏㄱㅏ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㄷㅏㄱㅏ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㄷㅏㄱㅏ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㄷㅏㄱㅏ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㄷㅏㄱㅏ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㄷㅏㄱㅏ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㄷㅏㄱㅏ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㄷㅏㄱㅏ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㄷㅏㄱㅏ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㄷㅏㄱㅏ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㄷㅏㄱㅏ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㄷㅏㄱㅏ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㄷㅏㄱㅏ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㄷㅏㄱㅏ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㄷㅏㄱㅏ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㄷㅏㄱㅏ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㄷㅏㄱㅏ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㄷㅏㄱㅏ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㄷㅏㄱㅏ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㄷㅏㄱㅏ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㄷㅏㄱㅏ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
# -아/어도
s|ㅏㄷㅗ|ㅏㄷㅏ||v,adj
s|ㅓㄷㅗ|ㅓㄷㅏ||v,adj
s|ㅇㅕㄷㅗ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㄷㅗ|||p,f
s|ㅇㅓㄷㅗ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㄷㅗ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㄷㅗ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㄷㅗ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㄷㅗ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㄷㅗ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㄷㅗ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㄷㅗ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㄷㅗ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㄷㅗ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㄷㅗ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㄷㅗ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㄷㅗ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㄷㅗ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㄷㅗ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㄷㅗ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㄷㅗ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㄷㅗ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㄷㅗ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㄷㅗ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㄷㅗ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㄷㅗ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㄷㅗ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㄷㅗ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㄷㅗ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㄷㅗ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㄷㅗ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㄷㅗ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㄷㅗ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㄷㅗ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㄷㅗ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㄷㅗ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㄷㅗ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㄷㅗ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㄷㅗ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㄷㅗ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
# -아/어라
s|ㅏㄹㅏ|ㅏㄷㅏ||v,adj
s|ㅓㄹㅏ|ㅓㄷㅏ||v,adj
s|ㅇㅕㄹㅏ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㄹㅏ|||p,f
s|ㅇㅓㄹㅏ|ㄷㅏ||v,adj,ida|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㄹㅏ|ㄷㅏ||v,adj,ida|2||[ㅏㅓㅕㅡ]
s|ㄹㅏ|ㄷㅏ||v,adj,ida||[ㅏㅓㅕㅐㅔ]
s|ㅏㄹㅏ|ㄷㅏ||v,adj,ida||[ㅗ]
s|ㅓㄹㅏ|ㄷㅏ||v,adj,ida||[ㅜ]
s|ㅕㄹㅏ|ㅣㄷㅏ||v,adj,ida
s|ㅐㄹㅏ|ㅣㄷㅏ||v,adj,ida||[ㅗ]
s|ㅓㄹㅏ|ㅡㄷㅏ||v,adj,ida||[\u3131-\u3138\u313A-\u314E]
s|ㅏㄹㅏ|ㅡㄷㅏ||v,adj,ida||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㄹㅏ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida
s|ㅊㅣㄹㅓㄹㅏ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida
s|ㄷㅡㄹㄹㅓㄹㅏ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida
s|ㅇㅜㄹㅓㄹㅓㄹㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida
s|ㄷㅏㄷㅏㄹㅏㄹㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida
s|ㄹㄹㅏㄹㅏ|ㄹㅡㄷㅏ||v,adj,ida||[ㅏㅗㅑ]
s|ㄹㄹㅓㄹㅏ|ㄹㅡㄷㅏ||v,adj,ida||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㄹㅏ|ㄹㅡㄷㅏ||v,adj,ida||{vowel}
s|ㅇㅜㅓㄹㅏ|ㅂㄷㅏ||v,adj,ida|1
s|ㅇㅗㅏㄹㅏ|ㅂㄷㅏ||v,adj,ida|1
s|ㄹㅇㅓㄹㅏ|ㄷㄷㅏ||v,adj,ida
s|ㄹㅇㅏㄹㅏ|ㄷㄷㅏ||v,adj,ida
s|ㅇㅓㄹㅏ|ㅅㄷㅏ||v,adj,ida||{vowel}
s|ㅇㅏㄹㅏ|ㅅㄷㅏ||v,adj,ida||{vowel}
s|ㅐㄹㅏ|ㅓㅎㄷㅏ||adj,ida||{consonant}
s|ㅐㄹㅏ|ㅏㅎㄷㅏ||adj,ida||{consonant}
s|ㅒㄹㅏ|ㅑㅎㄷㅏ||adj,ida
s|ㅖㄹㅏ|ㅕㅎㄷㅏ||adj,ida
s|ㅔㄹㅏ|ㅓㅎㄷㅏ||adj,ida||{consonant}
s|ㄱㅡㄹㅐㄹㅏ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida
s|ㅇㅣㄹㅐㄹㅏ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida
s|ㅈㅓㄹㅐㄹㅏ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida
s|ㅇㅓㅉㅐㄹㅏ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida
s|ㅎㅐㄹㅏ|ㅎㅏㄷㅏ||v,adj,ida
s|ㅎㅏㅇㅕㄹㅏ|ㅎㅏㄷㅏ||v,adj,ida
s|ㄴㅗㅏㄹㅏ|ㄴㅗㅎㄷㅏ||v,adj,ida
s|ㅍㅓㄹㅏ|ㅍㅜㄷㅏ||v,adj,ida
w|ㅁㅏㄹㅏ|ㅁㅏㄹㄷㅏ||v
# -아/어서
s|ㅏㅅㅓ|ㅏㄷㅏ||v,adj
s|ㅓㅅㅓ|ㅓㄷㅏ||v,adj
s|ㅇㅕㅅㅓ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㅅㅓ|||p,f
s|ㅇㅓㅅㅓ|ㄷㅏ||v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅅㅓ|ㄷㅏ||v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅅㅓ|ㄷㅏ||v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅅㅓ|ㄷㅏ||v,adj,ida,-시||[ㅗ]
s|ㅓㅅㅓ|ㄷㅏ||v,adj,ida,-시||[ㅜ]
s|ㅕㅅㅓ|ㅣㄷㅏ||v,adj,ida,-시
s|ㅐㅅㅓ|ㅣㄷㅏ||v,adj,ida,-시||[ㅗ]
s|ㅓㅅㅓ|ㅡㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅅㅓ|ㅡㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅅㅓ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-시
s|ㅊㅣㄹㅓㅅㅓ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅅㅓ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅅㅓ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅅㅓ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄹㄹㅏㅅㅓ|ㄹㅡㄷㅏ||v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅅㅓ|ㄹㅡㄷㅏ||v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅅㅓ|ㄹㅡㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅅㅓ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㅇㅗㅏㅅㅓ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅓㅅㅓ|ㄷㄷㅏ||v,adj,ida,-시
s|ㄹㅇㅏㅅㅓ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅓㅅㅓ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅏㅅㅓ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅐㅅㅓ|ㅓㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㅐㅅㅓ|ㅏㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㅒㅅㅓ|ㅑㅎㄷㅏ||adj,ida,-시
s|ㅖㅅㅓ|ㅕㅎㄷㅏ||adj,ida,-시
s|ㅔㅅㅓ|ㅓㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅅㅓ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅇㅣㄹㅐㅅㅓ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅈㅓㄹㅐㅅㅓ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅇㅓㅉㅐㅅㅓ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-시
s|ㅎㅐㅅㅓ|ㅎㅏㄷㅏ||v,adj,ida,-시
s|ㅎㅏㅇㅕㅅㅓ|ㅎㅏㄷㅏ||v,adj,ida,-시
s|ㄴㅗㅏㅅㅓ|ㄴㅗㅎㄷㅏ||v,adj,ida,-시
s|ㅍㅓㅅㅓ|ㅍㅜㄷㅏ||v,adj,ida,-시
# -아/어야
s|ㅏㅇㅑ|ㅏㄷㅏ||v,adj
s|ㅓㅇㅑ|ㅓㄷㅏ||v,adj
s|ㅇㅕㅇㅑ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㅇㅑ|||p,f
s|ㅇㅓㅇㅑ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㅇㅑ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㅇㅑ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㅇㅑ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㅇㅑ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㅇㅑ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㅇㅑ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㅇㅑ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㅇㅑ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㅇㅑ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㅇㅑ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㅇㅑ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㅇㅑ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㅇㅑ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㅇㅑ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㅇㅑ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㅇㅑ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㅇㅑ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㅇㅑ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㅇㅑ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㅇㅑ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㅇㅑ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㅇㅑ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㅇㅑㅈㅣ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㅇㅑㅈㅣ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅈㅣ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑㅈㅣ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑㅈㅣ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㅇㅑㅈㅣ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㅇㅑㅈㅣ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑㅈㅣ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑㅈㅣ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㅇㅑㅈㅣ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑㅈㅣ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑㅈㅣ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㅇㅑㅈㅣ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㅇㅑㅈㅣ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㅇㅑㅈㅣ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㅇㅑㅈㅣ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅈㅣ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㅇㅑㅈㅣ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㅇㅑㅈㅣ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㅇㅑㅈㅣ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㅇㅑㅈㅣ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㅇㅑㅈㅣ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㅇㅑㅈㅣ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑㅈㅣ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㅇㅑㅈㅣ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㅇㅑㅈㅣ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㅇㅑㅈㅣ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㅇㅑㅈㅣ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㅇㅑㅈㅣ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㅇㅑㅈㅣ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㅇㅑㅈㅣ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅈㅣㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑㅈㅣㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑㅈㅣㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑㅈㅣㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅈㅣㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㅇㅑㅈㅣㅇㅛ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㅇㅑㅈㅣㅇㅛ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅈㅣㅇㅛ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑㅈㅣㅇㅛ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑㅈㅣㅇㅛ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㅇㅑㅈㅣㅇㅛ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㅇㅑㅈㅣㅇㅛ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑㅈㅣㅇㅛ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑㅈㅣㅇㅛ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㅇㅑㅈㅣㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑㅈㅣㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑㅈㅣㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㅇㅑㅈㅣㅇㅛ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㅇㅑㅈㅣㅇㅛ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㅇㅑㅈㅣㅇㅛ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㅇㅑㅈㅣㅇㅛ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅈㅣㅇㅛ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㅇㅑㅈㅣㅇㅛ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㅇㅑㅈㅣㅇㅛ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㅇㅑㅈㅣㅇㅛ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㅇㅑㅈㅣㅇㅛ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㅇㅑㅈㅣㅇㅛ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㅇㅑㅈㅣㅇㅛ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑㅈㅣㅇㅛ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㅇㅑㅈㅣㅇㅛ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㅇㅑㅈㅣㅇㅛ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㅇㅑㅈㅣㅇㅛ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㅇㅑㅈㅣㅇㅛ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㅇㅑㅈㅣㅇㅛ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㅇㅑㅈㅣㅇㅛ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㅇㅑㅈㅣㅇㅛ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅈㅛ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑㅈㅛ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑㅈㅛ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑㅈㅛ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅈㅛ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㅇㅑㅈㅛ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㅇㅑㅈㅛ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅈㅛ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑㅈㅛ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑㅈㅛ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㅇㅑㅈㅛ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㅇㅑㅈㅛ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑㅈㅛ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑㅈㅛ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㅇㅑㅈㅛ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑㅈㅛ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑㅈㅛ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㅇㅑㅈㅛ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㅇㅑㅈㅛ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㅇㅑㅈㅛ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㅇㅑㅈㅛ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅈㅛ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㅇㅑㅈㅛ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㅇㅑㅈㅛ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㅇㅑㅈㅛ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㅇㅑㅈㅛ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㅇㅑㅈㅛ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㅇㅑㅈㅛ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑㅈㅛ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㅇㅑㅈㅛ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㅇㅑㅈㅛ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㅇㅑㅈㅛ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㅇㅑㅈㅛ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㅇㅑㅈㅛ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㅇㅑㅈㅛ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㅇㅑㅈㅛ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
# -아/어야겠
s|ㅏㅇㅑㄱㅔㅆ|ㅏㄷㅏ|f|v,adj
s|ㅓㅇㅑㄱㅔㅆ|ㅓㄷㅏ|f|v,adj
s|ㅇㅕㅇㅑㄱㅔㅆ|ㅇㅣㄷㅏ|f|v,adj,ida
s|ㅇㅓㅇㅑㄱㅔㅆㄷㅏ|ㄷㅏ|-겠|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑㄱㅔㅆㄷㅏ|ㄷㅏ|-겠|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑㄱㅔㅆㄷㅏ|ㄷㅏ|-겠|v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑㄱㅔㅆㄷㅏ|ㄷㅏ|-겠|v,adj,ida,-시||[ㅗ]
s|ㅓㅇㅑㄱㅔㅆㄷㅏ|ㄷㅏ|-겠|v,adj,ida,-시||[ㅜ]
s|ㅕㅇㅑㄱㅔㅆㄷㅏ|ㅣㄷㅏ|-겠|v,adj,ida,-시
s|ㅐㅇㅑㄱㅔㅆㄷㅏ|ㅣㄷㅏ|-겠|v,adj,ida,-시||[ㅗ]
s|ㅓㅇㅑㄱㅔㅆㄷㅏ|ㅡㄷㅏ|-겠|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑㄱㅔㅆㄷㅏ|ㅡㄷㅏ|-겠|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑㄱㅔㅆㄷㅏ|ㄸㅏㄹㅡㄷㅏ|-겠|v,adj,ida,-시
s|ㅊㅣㄹㅓㅇㅑㄱㅔㅆㄷㅏ|ㅊㅣㄹㅡㄷㅏ|-겠|v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅇㅑㄱㅔㅆㄷㅏ|ㄷㅡㄹㄹㅡㄷㅏ|-겠|v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑㄱㅔㅆㄷㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ|-겠|v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑㄱㅔㅆㄷㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ|-겠|v,adj,ida,-시
s|ㄹㄹㅏㅇㅑㄱㅔㅆㄷㅏ|ㄹㅡㄷㅏ|-겠|v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑㄱㅔㅆㄷㅏ|ㄹㅡㄷㅏ|-겠|v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑㄱㅔㅆㄷㅏ|ㄹㅡㄷㅏ|-겠|v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅇㅑㄱㅔㅆㄷㅏ|ㅂㄷㅏ|-겠|v,adj,ida,-시|1
s|ㅇㅗㅏㅇㅑㄱㅔㅆㄷㅏ|ㅂㄷㅏ|-겠|v,adj,ida,-시|1
s|ㄹㅇㅓㅇㅑㄱㅔㅆㄷㅏ|ㄷㄷㅏ|-겠|v,adj,ida,-시
s|ㄹㅇㅏㅇㅑㄱㅔㅆㄷㅏ|ㄷㄷㅏ|-겠|v,adj,ida,-시
s|ㅇㅓㅇㅑㄱㅔㅆㄷㅏ|ㅅㄷㅏ|-겠|v,adj,ida,-시||{vowel}
s|ㅇㅏㅇㅑㄱㅔㅆㄷㅏ|ㅅㄷㅏ|-겠|v,adj,ida,-시||{vowel}
s|ㅐㅇㅑㄱㅔㅆㄷㅏ|ㅓㅎㄷㅏ|-겠|adj,ida,-시||{consonant}
s|ㅐㅇㅑㄱㅔㅆㄷㅏ|ㅏㅎㄷㅏ|-겠|adj,ida,-시||{consonant}
s|ㅒㅇㅑㄱㅔㅆㄷㅏ|ㅑㅎㄷㅏ|-겠|adj,ida,-시
s|ㅖㅇㅑㄱㅔㅆㄷㅏ|ㅕㅎㄷㅏ|-겠|adj,ida,-시
s|ㅔㅇㅑㄱㅔㅆㄷㅏ|ㅓㅎㄷㅏ|-겠|adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑㄱㅔㅆㄷㅏ|ㄱㅡㄹㅓㄷㅏ|-겠|v,adj,ida,-시
s|ㅇㅣㄹㅐㅇㅑㄱㅔㅆㄷㅏ|ㅇㅣㄹㅓㄷㅏ|-겠|v,adj,ida,-시
s|ㅈㅓㄹㅐㅇㅑㄱㅔㅆㄷㅏ|ㅈㅓㄹㅓㄷㅏ|-겠|v,adj,ida,-시
s|ㅇㅓㅉㅐㅇㅑㄱㅔㅆㄷㅏ|ㅇㅓㅉㅓㄷㅏ|-겠|v,adj,ida,-시
s|ㅎㅐㅇㅑㄱㅔㅆㄷㅏ|ㅎㅏㄷㅏ|-겠|v,adj,ida,-시
s|ㅎㅏㅇㅕㅇㅑㄱㅔㅆㄷㅏ|ㅎㅏㄷㅏ|-겠|v,adj,ida,-시
s|ㄴㅗㅏㅇㅑㄱㅔㅆㄷㅏ|ㄴㅗㅎㄷㅏ|-겠|v,adj,ida,-시
s|ㅍㅓㅇㅑㄱㅔㅆㄷㅏ|ㅍㅜㄷㅏ|-겠|v,adj,ida,-시
s|ㅇㅓㅇㅑㄱㅔㅆ|ㄷㅏ|f|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑㄱㅔㅆ|ㄷㅏ|f|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑㄱㅔㅆ|ㄷㅏ|f|v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑㄱㅔㅆ|ㄷㅏ|f|v,adj,ida,-시||[ㅗ]
s|ㅓㅇㅑㄱㅔㅆ|ㄷㅏ|f|v,adj,ida,-시||[ㅜ]
s|ㅕㅇㅑㄱㅔㅆ|ㅣㄷㅏ|f|v,adj,ida,-시
s|ㅐㅇㅑㄱㅔㅆ|ㅣㄷㅏ|f|v,adj,ida,-시||[ㅗ]
s|ㅓㅇㅑㄱㅔㅆ|ㅡㄷㅏ|f|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑㄱㅔㅆ|ㅡㄷㅏ|f|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑㄱㅔㅆ|ㄸㅏㄹㅡㄷㅏ|f|v,adj,ida,-시
s|ㅊㅣㄹㅓㅇㅑㄱㅔㅆ|ㅊㅣㄹㅡㄷㅏ|f|v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅇㅑㄱㅔㅆ|ㄷㅡㄹㄹㅡㄷㅏ|f|v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑㄱㅔㅆ|ㅇㅜㄹㅓㄹㅡㄷㅏ|f|v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑㄱㅔㅆ|ㄷㅏㄷㅏㄹㅡㄷㅏ|f|v,adj,ida,-시
s|ㄹㄹㅏㅇㅑㄱㅔㅆ|ㄹㅡㄷㅏ|f|v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑㄱㅔㅆ|ㄹㅡㄷㅏ|f|v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑㄱㅔㅆ|ㄹㅡㄷㅏ|f|v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅇㅑㄱㅔㅆ|ㅂㄷㅏ|f|v,adj,ida,-시|1
s|ㅇㅗㅏㅇㅑㄱㅔㅆ|ㅂㄷㅏ|f|v,adj,ida,-시|1
s|ㄹㅇㅓㅇㅑㄱㅔㅆ|ㄷㄷㅏ|f|v,adj,ida,-시
s|ㄹㅇㅏㅇㅑㄱㅔㅆ|ㄷㄷㅏ|f|v,adj,ida,-시
s|ㅇㅓㅇㅑㄱㅔㅆ|ㅅㄷㅏ|f|v,adj,ida,-시||{vowel}
s|ㅇㅏㅇㅑㄱㅔㅆ|ㅅㄷㅏ|f|v,adj,ida,-시||{vowel}
s|ㅐㅇㅑㄱㅔㅆ|ㅓㅎㄷㅏ|f|adj,ida,-시||{consonant}
s|ㅐㅇㅑㄱㅔㅆ|ㅏㅎㄷㅏ|f|adj,ida,-시||{consonant}
s|ㅒㅇㅑㄱㅔㅆ|ㅑㅎㄷㅏ|f|adj,ida,-시
s|ㅖㅇㅑㄱㅔㅆ|ㅕㅎㄷㅏ|f|adj,ida,-시
s|ㅔㅇㅑㄱㅔㅆ|ㅓㅎㄷㅏ|f|adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑㄱㅔㅆ|ㄱㅡㄹㅓㄷㅏ|f|v,adj,ida,-시
s|ㅇㅣㄹㅐㅇㅑㄱㅔㅆ|ㅇㅣㄹㅓㄷㅏ|f|v,adj,ida,-시
s|ㅈㅓㄹㅐㅇㅑㄱㅔㅆ|ㅈㅓㄹㅓㄷㅏ|f|v,adj,ida,-시
s|ㅇㅓㅉㅐㅇㅑㄱㅔㅆ|ㅇㅓㅉㅓㄷㅏ|f|v,adj,ida,-시
s|ㅎㅐㅇㅑㄱㅔㅆ|ㅎㅏㄷㅏ|f|v,adj,ida,-시
s|ㅎㅏㅇㅕㅇㅑㄱㅔㅆ|ㅎㅏㄷㅏ|f|v,adj,ida,-시
s|ㄴㅗㅏㅇㅑㄱㅔㅆ|ㄴㅗㅎㄷㅏ|f|v,adj,ida,-시
s|ㅍㅓㅇㅑㄱㅔㅆ|ㅍㅜㄷㅏ|f|v,adj,ida,-시
# -아/어야만
s|ㅏㅇㅑㅁㅏㄴ|ㅏㄷㅏ||v,adj
s|ㅓㅇㅑㅁㅏㄴ|ㅓㄷㅏ||v,adj
s|ㅇㅕㅇㅑㅁㅏㄴ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㅇㅑㅁㅏㄴ|||p,f
s|ㅇㅓㅇㅑㅁㅏㄴ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅑㅁㅏㄴ|ㄷㅏ||v,adj,ida,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅑㅁㅏㄴ|ㄷㅏ||v,adj,ida,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅑㅁㅏㄴ|ㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅁㅏㄴ|ㄷㅏ||v,adj,ida,-었,-시||[ㅜ]
s|ㅕㅇㅑㅁㅏㄴ|ㅣㄷㅏ||v,adj,ida,-었,-시
s|ㅐㅇㅑㅁㅏㄴ|ㅣㄷㅏ||v,adj,ida,-었,-시||[ㅗ]
s|ㅓㅇㅑㅁㅏㄴ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅑㅁㅏㄴ|ㅡㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅑㅁㅏㄴ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅊㅣㄹㅓㅇㅑㅁㅏㄴ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅡㄹㄹㅓㅇㅑㅁㅏㄴ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅑㅁㅏㄴ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅑㅁㅏㄴ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-었,-시
s|ㄹㄹㅏㅇㅑㅁㅏㄴ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅑㅁㅏㄴ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅑㅁㅏㄴ|ㄹㅡㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㅓㅇㅑㅁㅏㄴ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㅇㅗㅏㅇㅑㅁㅏㄴ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅓㅇㅑㅁㅏㄴ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㄹㅇㅏㅇㅑㅁㅏㄴ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅇㅑㅁㅏㄴ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅏㅇㅑㅁㅏㄴ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅐㅇㅑㅁㅏㄴ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅐㅇㅑㅁㅏㄴ|ㅏㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㅒㅇㅑㅁㅏㄴ|ㅑㅎㄷㅏ||adj,ida,-었,-시
s|ㅖㅇㅑㅁㅏㄴ|ㅕㅎㄷㅏ||adj,ida,-었,-시
s|ㅔㅇㅑㅁㅏㄴ|ㅓㅎㄷㅏ||adj,ida,-었,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅑㅁㅏㄴ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅣㄹㅐㅇㅑㅁㅏㄴ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅈㅓㄹㅐㅇㅑㅁㅏㄴ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅓㅉㅐㅇㅑㅁㅏㄴ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅐㅇㅑㅁㅏㄴ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㅎㅏㅇㅕㅇㅑㅁㅏㄴ|ㅎㅏㄷㅏ||v,adj,ida,-었,-시
s|ㄴㅗㅏㅇㅑㅁㅏㄴ|ㄴㅗㅎㄷㅏ||v,adj,ida,-었,-시
s|ㅍㅓㅇㅑㅁㅏㄴ|ㅍㅜㄷㅏ||v,adj,ida,-었,-시
# -아/어야지
s|ㅏㅇㅑㅈㅣ|ㅏㄷㅏ||v,adj
s|ㅓㅇㅑㅈㅣ|ㅓㄷㅏ||v,adj
s|ㅇㅕㅇㅑㅈㅣ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㅇㅑㅈㅣ|||p,f
# -아/어요
s|ㅏㅇㅛ|ㅏㄷㅏ||v,adj
s|ㅓㅇㅛ|ㅓㄷㅏ||v,adj
s|ㅇㅕㅇㅛ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅇㅓㅇㅛ|||p,f
s|ㅇㅓㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅗ]
s|ㅓㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅜ]
s|ㅕㅇㅛ|ㅣㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅐㅇㅛ|ㅣㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅗ]
s|ㅓㅇㅛ|ㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅇㅛ|ㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅇㅛ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅊㅣㄹㅓㅇㅛ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄷㅡㄹㄹㅓㅇㅛ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅜㄹㅓㄹㅓㅇㅛ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄷㅏㄷㅏㄹㅏㅇㅛ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄹㄹㅏㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅜㅓㅇㅛ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㅇㅗㅏㅇㅛ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㄹㅇㅓㅇㅛ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄹㅇㅏㅇㅛ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅓㅇㅛ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅏㅇㅛ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅐㅇㅛ|ㅓㅎㄷㅏ||adj,ida,-겠,-었,-시||{consonant}
s|ㅐㅇㅛ|ㅏㅎㄷㅏ||adj,ida,-겠,-었,-시||{consonant}
s|ㅒㅇㅛ|ㅑㅎㄷㅏ||adj,ida,-겠,-었,-시
s|ㅖㅇㅛ|ㅕㅎㄷㅏ||adj,ida,-겠,-었,-시
s|ㅔㅇㅛ|ㅓㅎㄷㅏ||adj,ida,-겠,-었,-시||{consonant}
s|ㄱㅡㄹㅐㅇㅛ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅣㄹㅐㅇㅛ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅈㅓㄹㅐㅇㅛ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅓㅉㅐㅇㅛ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅎㅐㅇㅛ|ㅎㅏㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅎㅏㅇㅕㅇㅛ|ㅎㅏㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㄴㅗㅏㅇㅛ|ㄴㅗㅎㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅍㅓㅇㅛ|ㅍㅜㄷㅏ||v,adj,ida,-겠,-었,-시
w|ㅁㅏㅇㅛ|ㅁㅏㄹㄷㅏ||v
# -아/어지이다
s|ㅏㅈㅣㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅓㅈㅣㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅏㅈㅣㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅓㅈㅣㅇㅣㄷㅏ|ㄷㅏ||v,adj,ida
s|ㅏㅈㅣㅇㅣㄷㅏ|ㅏㄷㅏ||v,adj
s|ㅓㅈㅣㅇㅣㄷㅏ|ㅓㄷㅏ||v,adj
s|ㅕㅈㅣㅇㅣㄷㅏ|ㅣㄷㅏ||v,adj
s|ㅇㅕㅈㅣㅇㅣㄷㅏ|ㅇㅣㄷㅏ||v,adj,ida
s|ㅎㅐㅈㅣㅇㅣㄷㅏ|ㅎㅏㄷㅏ||v,adj
s|ㅎㅏㅇㅕㅈㅣㅇㅣㄷㅏ|ㅎㅏㄷㅏ||v,adj
s|ㅇㅗㅏㅈㅣㅇㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅜㅓㅈㅣㅇㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅏㅈㅣㅇㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅐㅈㅣㅇㅣㄷㅏ|ㅣㄷㅏ||v,adj
s|ㅐㅈㅣㅇㅣㄷㅏ|ㅏㅎㄷㅏ||adj
s|ㅐㅈㅣㅇㅣㄷㅏ|ㅓㅎㄷㅏ||adj
s|ㅖㅈㅣㅇㅣㄷㅏ|ㅕㅎㄷㅏ||adj
s|ㅒㅈㅣㅇㅣㄷㅏ|ㅑㅎㄷㅏ||adj
s|ㄹㅇㅏㅈㅣㅇㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅇㅓㅈㅣㅇㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅏㅈㅣㅇㅣㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㄹㄹㅓㅈㅣㅇㅣㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㄹㅡㄹㅓㅈㅣㅇㅣㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㅏㅈㅣㅇㅣㄷㅏ|ㅡㄷㅏ||v,adj
s|ㅓㅈㅣㅇㅣㄷㅏ|ㅡㄷㅏ||v,adj
s|ㅇㅓㅈㅣㅇㅣㄷㅏ|||p,f
# -아/어지다
s|ㅏㅈㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅏㅈㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅓㅈㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅏㅈㅣㄷㅏ|ㅏㄷㅏ||v,adj
s|ㅓㅈㅣㄷㅏ|ㅓㄷㅏ||v,adj
s|ㅕㅈㅣㄷㅏ|ㅣㄷㅏ||v,adj
s|ㅇㅕㅈㅣㄷㅏ|ㅇㅣㄷㅏ||v,adj
s|ㅎㅐㅈㅣㄷㅏ|ㅎㅏㄷㅏ||v,adj
s|ㅎㅏㅇㅕㅈㅣㄷㅏ|ㅎㅏㄷㅏ||v,adj
s|ㅇㅗㅏㅈㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅜㅓㅈㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅏㅈㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅓㅈㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅐㅈㅣㄷㅏ|ㅣㄷㅏ||v,adj
s|ㅐㅈㅣㄷㅏ|ㅏㅎㄷㅏ||adj
s|ㅐㅈㅣㄷㅏ|ㅓㅎㄷㅏ||adj
s|ㅖㅈㅣㄷㅏ|ㅕㅎㄷㅏ||adj
s|ㅒㅈㅣㄷㅏ|ㅑㅎㄷㅏ||adj
"""

    private const val BASE_RULES_PART_3 = """
s|ㄹㅇㅏㅈㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅇㅓㅈㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅏㅈㅣㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㄹㄹㅓㅈㅣㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㄹㅡㄹㅓㅈㅣㄷㅏ|ㄹㅡㄷㅏ||v,adj
s|ㅏㅈㅣㄷㅏ|ㅡㄷㅏ||v,adj
s|ㅓㅈㅣㄷㅏ|ㅡㄷㅏ||v,adj
s|ㅇㅓㅈㅣㄷㅏ|||p,f
s|ㅇㅓㅈㅣㄷㅏ|ㄷㅏ|v,adj,ida|adj|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅈㅣㄷㅏ|ㄷㅏ|v,adj,ida|adj|2||[ㅏㅓㅕㅡ]
s|ㅈㅣㄷㅏ|ㄷㅏ|v,adj,ida|adj||[ㅏㅓㅕㅐㅔ]
s|ㅏㅈㅣㄷㅏ|ㄷㅏ|v,adj,ida|adj||[ㅗ]
s|ㅓㅈㅣㄷㅏ|ㄷㅏ|v,adj,ida|adj||[ㅜ]
s|ㅕㅈㅣㄷㅏ|ㅣㄷㅏ|v,adj,ida|adj
s|ㅐㅈㅣㄷㅏ|ㅣㄷㅏ|v,adj,ida|adj||[ㅗ]
s|ㅓㅈㅣㄷㅏ|ㅡㄷㅏ|v,adj,ida|adj||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅈㅣㄷㅏ|ㅡㄷㅏ|v,adj,ida|adj||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅈㅣㄷㅏ|ㄸㅏㄹㅡㄷㅏ|v,adj,ida|adj
s|ㅊㅣㄹㅓㅈㅣㄷㅏ|ㅊㅣㄹㅡㄷㅏ|v,adj,ida|adj
s|ㄷㅡㄹㄹㅓㅈㅣㄷㅏ|ㄷㅡㄹㄹㅡㄷㅏ|v,adj,ida|adj
s|ㅇㅜㄹㅓㄹㅓㅈㅣㄷㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ|v,adj,ida|adj
s|ㄷㅏㄷㅏㄹㅏㅈㅣㄷㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ|v,adj,ida|adj
s|ㄹㄹㅏㅈㅣㄷㅏ|ㄹㅡㄷㅏ|v,adj,ida|adj||[ㅏㅗㅑ]
s|ㄹㄹㅓㅈㅣㄷㅏ|ㄹㅡㄷㅏ|v,adj,ida|adj||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅈㅣㄷㅏ|ㄹㅡㄷㅏ|v,adj,ida|adj||{vowel}
s|ㅇㅜㅓㅈㅣㄷㅏ|ㅂㄷㅏ|v,adj,ida|adj|1
s|ㅇㅗㅏㅈㅣㄷㅏ|ㅂㄷㅏ|v,adj,ida|adj|1
s|ㄹㅇㅓㅈㅣㄷㅏ|ㄷㄷㅏ|v,adj,ida|adj
s|ㄹㅇㅏㅈㅣㄷㅏ|ㄷㄷㅏ|v,adj,ida|adj
s|ㅇㅓㅈㅣㄷㅏ|ㅅㄷㅏ|v,adj,ida|adj||{vowel}
s|ㅇㅏㅈㅣㄷㅏ|ㅅㄷㅏ|v,adj,ida|adj||{vowel}
s|ㅐㅈㅣㄷㅏ|ㅓㅎㄷㅏ|v,adj,ida|adj||{consonant}
s|ㅐㅈㅣㄷㅏ|ㅏㅎㄷㅏ|v,adj,ida|adj||{consonant}
s|ㅒㅈㅣㄷㅏ|ㅑㅎㄷㅏ|v,adj,ida|adj
s|ㅖㅈㅣㄷㅏ|ㅕㅎㄷㅏ|v,adj,ida|adj
s|ㅔㅈㅣㄷㅏ|ㅓㅎㄷㅏ|v,adj,ida|adj||{consonant}
s|ㄱㅡㄹㅐㅈㅣㄷㅏ|ㄱㅡㄹㅓㄷㅏ|v,adj,ida|adj
s|ㅇㅣㄹㅐㅈㅣㄷㅏ|ㅇㅣㄹㅓㄷㅏ|v,adj,ida|adj
s|ㅈㅓㄹㅐㅈㅣㄷㅏ|ㅈㅓㄹㅓㄷㅏ|v,adj,ida|adj
s|ㅇㅓㅉㅐㅈㅣㄷㅏ|ㅇㅓㅉㅓㄷㅏ|v,adj,ida|adj
s|ㅎㅐㅈㅣㄷㅏ|ㅎㅏㄷㅏ|v,adj,ida|adj
s|ㅎㅏㅇㅕㅈㅣㄷㅏ|ㅎㅏㄷㅏ|v,adj,ida|adj
s|ㄴㅗㅏㅈㅣㄷㅏ|ㄴㅗㅎㄷㅏ|v,adj,ida|adj
s|ㅍㅓㅈㅣㄷㅏ|ㅍㅜㄷㅏ|v,adj,ida|adj
# -았/었
s|ㅏㅆ|ㅏㄷㅏ|p|v,adj
s|ㅓㅆ|ㅓㄷㅏ|p|v,adj
s|ㅇㅕㅆ|ㅇㅣㄷㅏ|p|v,adj,ida
s|ㅅㅕㅆ|ㅅㅣ|p|eusi
s|ㅅㅣㅇㅓㅆ|ㅅㅣ|p|eusi
s|ㅇㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시||[ㅗ]
s|ㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시||[ㅜ]
s|ㅕㅆㄷㅏ|ㅣㄷㅏ|-었|v,adj,ida,-시
s|ㅐㅆㄷㅏ|ㅣㄷㅏ|-었|v,adj,ida,-시||[ㅗ]
s|ㅓㅆㄷㅏ|ㅡㄷㅏ|-었|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅆㄷㅏ|ㅡㄷㅏ|-었|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅆㄷㅏ|ㄸㅏㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㅊㅣㄹㅓㅆㄷㅏ|ㅊㅣㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅆㄷㅏ|ㄷㅡㄹㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅆㄷㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅆㄷㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㄹㄹㅏㅆㄷㅏ|ㄹㅡㄷㅏ|-었|v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅆㄷㅏ|ㄹㅡㄷㅏ|-었|v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅆㄷㅏ|ㄹㅡㄷㅏ|-었|v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅆㄷㅏ|ㅂㄷㅏ|-었|v,adj,ida,-시|1
s|ㅇㅗㅏㅆㄷㅏ|ㅂㄷㅏ|-었|v,adj,ida,-시|1
s|ㄹㅇㅓㅆㄷㅏ|ㄷㄷㅏ|-었|v,adj,ida,-시
s|ㄹㅇㅏㅆㄷㅏ|ㄷㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅓㅆㄷㅏ|ㅅㄷㅏ|-었|v,adj,ida,-시||{vowel}
s|ㅇㅏㅆㄷㅏ|ㅅㄷㅏ|-었|v,adj,ida,-시||{vowel}
s|ㅐㅆㄷㅏ|ㅓㅎㄷㅏ|-었|adj,ida,-시||{consonant}
s|ㅐㅆㄷㅏ|ㅏㅎㄷㅏ|-었|adj,ida,-시||{consonant}
s|ㅒㅆㄷㅏ|ㅑㅎㄷㅏ|-었|adj,ida,-시
s|ㅖㅆㄷㅏ|ㅕㅎㄷㅏ|-었|adj,ida,-시
s|ㅔㅆㄷㅏ|ㅓㅎㄷㅏ|-었|adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅆㄷㅏ|ㄱㅡㄹㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅣㄹㅐㅆㄷㅏ|ㅇㅣㄹㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅈㅓㄹㅐㅆㄷㅏ|ㅈㅓㄹㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅓㅉㅐㅆㄷㅏ|ㅇㅓㅉㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅎㅐㅆㄷㅏ|ㅎㅏㄷㅏ|-었|v,adj,ida,-시
s|ㅎㅏㅇㅕㅆㄷㅏ|ㅎㅏㄷㅏ|-었|v,adj,ida,-시
s|ㄴㅗㅏㅆㄷㅏ|ㄴㅗㅎㄷㅏ|-었|v,adj,ida,-시
s|ㅍㅓㅆㄷㅏ|ㅍㅜㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅓㅆ|ㄷㅏ|p|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅆ|ㄷㅏ|p|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅆ|ㄷㅏ|p|v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅆ|ㄷㅏ|p|v,adj,ida,-시||[ㅗ]
s|ㅓㅆ|ㄷㅏ|p|v,adj,ida,-시||[ㅜ]
s|ㅕㅆ|ㅣㄷㅏ|p|v,adj,ida,-시
s|ㅐㅆ|ㅣㄷㅏ|p|v,adj,ida,-시||[ㅗ]
s|ㅓㅆ|ㅡㄷㅏ|p|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅆ|ㅡㄷㅏ|p|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅆ|ㄸㅏㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㅊㅣㄹㅓㅆ|ㅊㅣㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅆ|ㄷㅡㄹㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅆ|ㅇㅜㄹㅓㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅆ|ㄷㅏㄷㅏㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㄹㄹㅏㅆ|ㄹㅡㄷㅏ|p|v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅆ|ㄹㅡㄷㅏ|p|v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅆ|ㄹㅡㄷㅏ|p|v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅆ|ㅂㄷㅏ|p|v,adj,ida,-시|1
s|ㅇㅗㅏㅆ|ㅂㄷㅏ|p|v,adj,ida,-시|1
s|ㄹㅇㅓㅆ|ㄷㄷㅏ|p|v,adj,ida,-시
s|ㄹㅇㅏㅆ|ㄷㄷㅏ|p|v,adj,ida,-시
s|ㅇㅓㅆ|ㅅㄷㅏ|p|v,adj,ida,-시||{vowel}
s|ㅇㅏㅆ|ㅅㄷㅏ|p|v,adj,ida,-시||{vowel}
s|ㅐㅆ|ㅓㅎㄷㅏ|p|adj,ida,-시||{consonant}
s|ㅐㅆ|ㅏㅎㄷㅏ|p|adj,ida,-시||{consonant}
s|ㅒㅆ|ㅑㅎㄷㅏ|p|adj,ida,-시
s|ㅖㅆ|ㅕㅎㄷㅏ|p|adj,ida,-시
s|ㅔㅆ|ㅓㅎㄷㅏ|p|adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅆ|ㄱㅡㄹㅓㄷㅏ|p|v,adj,ida,-시
s|ㅇㅣㄹㅐㅆ|ㅇㅣㄹㅓㄷㅏ|p|v,adj,ida,-시
s|ㅈㅓㄹㅐㅆ|ㅈㅓㄹㅓㄷㅏ|p|v,adj,ida,-시
s|ㅇㅓㅉㅐㅆ|ㅇㅓㅉㅓㄷㅏ|p|v,adj,ida,-시
s|ㅎㅐㅆ|ㅎㅏㄷㅏ|p|v,adj,ida,-시
s|ㅎㅏㅇㅕㅆ|ㅎㅏㄷㅏ|p|v,adj,ida,-시
s|ㄴㅗㅏㅆ|ㄴㅗㅎㄷㅏ|p|v,adj,ida,-시
s|ㅍㅓㅆ|ㅍㅜㄷㅏ|p|v,adj,ida,-시
# -았/었었
s|ㅏㅆㅇㅓㅆ|ㅏㄷㅏ|p|v,adj
s|ㅓㅆㅇㅓㅆ|ㅓㄷㅏ|p|v,adj
s|ㅇㅕㅆㅇㅓㅆ|ㅇㅣㄷㅏ|p|v,adj,ida
s|ㅇㅓㅆㅇㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅆㅇㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅆㅇㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅆㅇㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시||[ㅗ]
s|ㅓㅆㅇㅓㅆㄷㅏ|ㄷㅏ|-었|v,adj,ida,-시||[ㅜ]
s|ㅕㅆㅇㅓㅆㄷㅏ|ㅣㄷㅏ|-었|v,adj,ida,-시
s|ㅐㅆㅇㅓㅆㄷㅏ|ㅣㄷㅏ|-었|v,adj,ida,-시||[ㅗ]
s|ㅓㅆㅇㅓㅆㄷㅏ|ㅡㄷㅏ|-었|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅆㅇㅓㅆㄷㅏ|ㅡㄷㅏ|-었|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅆㅇㅓㅆㄷㅏ|ㄸㅏㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㅊㅣㄹㅓㅆㅇㅓㅆㄷㅏ|ㅊㅣㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅆㅇㅓㅆㄷㅏ|ㄷㅡㄹㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅆㅇㅓㅆㄷㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅆㅇㅓㅆㄷㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ|-었|v,adj,ida,-시
s|ㄹㄹㅏㅆㅇㅓㅆㄷㅏ|ㄹㅡㄷㅏ|-었|v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅆㅇㅓㅆㄷㅏ|ㄹㅡㄷㅏ|-었|v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅆㅇㅓㅆㄷㅏ|ㄹㅡㄷㅏ|-었|v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅆㅇㅓㅆㄷㅏ|ㅂㄷㅏ|-었|v,adj,ida,-시|1
s|ㅇㅗㅏㅆㅇㅓㅆㄷㅏ|ㅂㄷㅏ|-었|v,adj,ida,-시|1
s|ㄹㅇㅓㅆㅇㅓㅆㄷㅏ|ㄷㄷㅏ|-었|v,adj,ida,-시
s|ㄹㅇㅏㅆㅇㅓㅆㄷㅏ|ㄷㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅓㅆㅇㅓㅆㄷㅏ|ㅅㄷㅏ|-었|v,adj,ida,-시||{vowel}
s|ㅇㅏㅆㅇㅓㅆㄷㅏ|ㅅㄷㅏ|-었|v,adj,ida,-시||{vowel}
s|ㅐㅆㅇㅓㅆㄷㅏ|ㅓㅎㄷㅏ|-었|adj,ida,-시||{consonant}
s|ㅐㅆㅇㅓㅆㄷㅏ|ㅏㅎㄷㅏ|-었|adj,ida,-시||{consonant}
s|ㅒㅆㅇㅓㅆㄷㅏ|ㅑㅎㄷㅏ|-었|adj,ida,-시
s|ㅖㅆㅇㅓㅆㄷㅏ|ㅕㅎㄷㅏ|-었|adj,ida,-시
s|ㅔㅆㅇㅓㅆㄷㅏ|ㅓㅎㄷㅏ|-었|adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅆㅇㅓㅆㄷㅏ|ㄱㅡㄹㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅣㄹㅐㅆㅇㅓㅆㄷㅏ|ㅇㅣㄹㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅈㅓㄹㅐㅆㅇㅓㅆㄷㅏ|ㅈㅓㄹㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅓㅉㅐㅆㅇㅓㅆㄷㅏ|ㅇㅓㅉㅓㄷㅏ|-었|v,adj,ida,-시
s|ㅎㅐㅆㅇㅓㅆㄷㅏ|ㅎㅏㄷㅏ|-었|v,adj,ida,-시
s|ㅎㅏㅇㅕㅆㅇㅓㅆㄷㅏ|ㅎㅏㄷㅏ|-었|v,adj,ida,-시
s|ㄴㅗㅏㅆㅇㅓㅆㄷㅏ|ㄴㅗㅎㄷㅏ|-었|v,adj,ida,-시
s|ㅍㅓㅆㅇㅓㅆㄷㅏ|ㅍㅜㄷㅏ|-었|v,adj,ida,-시
s|ㅇㅓㅆㅇㅓㅆ|ㄷㅏ|p|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅆㅇㅓㅆ|ㄷㅏ|p|v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅆㅇㅓㅆ|ㄷㅏ|p|v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅆㅇㅓㅆ|ㄷㅏ|p|v,adj,ida,-시||[ㅗ]
s|ㅓㅆㅇㅓㅆ|ㄷㅏ|p|v,adj,ida,-시||[ㅜ]
s|ㅕㅆㅇㅓㅆ|ㅣㄷㅏ|p|v,adj,ida,-시
s|ㅐㅆㅇㅓㅆ|ㅣㄷㅏ|p|v,adj,ida,-시||[ㅗ]
s|ㅓㅆㅇㅓㅆ|ㅡㄷㅏ|p|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅆㅇㅓㅆ|ㅡㄷㅏ|p|v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅆㅇㅓㅆ|ㄸㅏㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㅊㅣㄹㅓㅆㅇㅓㅆ|ㅊㅣㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅆㅇㅓㅆ|ㄷㅡㄹㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅆㅇㅓㅆ|ㅇㅜㄹㅓㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅆㅇㅓㅆ|ㄷㅏㄷㅏㄹㅡㄷㅏ|p|v,adj,ida,-시
s|ㄹㄹㅏㅆㅇㅓㅆ|ㄹㅡㄷㅏ|p|v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅆㅇㅓㅆ|ㄹㅡㄷㅏ|p|v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅆㅇㅓㅆ|ㄹㅡㄷㅏ|p|v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅆㅇㅓㅆ|ㅂㄷㅏ|p|v,adj,ida,-시|1
s|ㅇㅗㅏㅆㅇㅓㅆ|ㅂㄷㅏ|p|v,adj,ida,-시|1
s|ㄹㅇㅓㅆㅇㅓㅆ|ㄷㄷㅏ|p|v,adj,ida,-시
s|ㄹㅇㅏㅆㅇㅓㅆ|ㄷㄷㅏ|p|v,adj,ida,-시
s|ㅇㅓㅆㅇㅓㅆ|ㅅㄷㅏ|p|v,adj,ida,-시||{vowel}
s|ㅇㅏㅆㅇㅓㅆ|ㅅㄷㅏ|p|v,adj,ida,-시||{vowel}
s|ㅐㅆㅇㅓㅆ|ㅓㅎㄷㅏ|p|adj,ida,-시||{consonant}
s|ㅐㅆㅇㅓㅆ|ㅏㅎㄷㅏ|p|adj,ida,-시||{consonant}
s|ㅒㅆㅇㅓㅆ|ㅑㅎㄷㅏ|p|adj,ida,-시
s|ㅖㅆㅇㅓㅆ|ㅕㅎㄷㅏ|p|adj,ida,-시
s|ㅔㅆㅇㅓㅆ|ㅓㅎㄷㅏ|p|adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅆㅇㅓㅆ|ㄱㅡㄹㅓㄷㅏ|p|v,adj,ida,-시
s|ㅇㅣㄹㅐㅆㅇㅓㅆ|ㅇㅣㄹㅓㄷㅏ|p|v,adj,ida,-시
s|ㅈㅓㄹㅐㅆㅇㅓㅆ|ㅈㅓㄹㅓㄷㅏ|p|v,adj,ida,-시
s|ㅇㅓㅉㅐㅆㅇㅓㅆ|ㅇㅓㅉㅓㄷㅏ|p|v,adj,ida,-시
s|ㅎㅐㅆㅇㅓㅆ|ㅎㅏㄷㅏ|p|v,adj,ida,-시
s|ㅎㅏㅇㅕㅆㅇㅓㅆ|ㅎㅏㄷㅏ|p|v,adj,ida,-시
s|ㄴㅗㅏㅆㅇㅓㅆ|ㄴㅗㅎㄷㅏ|p|v,adj,ida,-시
s|ㅍㅓㅆㅇㅓㅆ|ㅍㅜㄷㅏ|p|v,adj,ida,-시
# -았/었자
s|ㅏㅆㅈㅏ|ㅏㄷㅏ||v,adj
s|ㅓㅆㅈㅏ|ㅓㄷㅏ||v,adj
s|ㅇㅕㅆㅈㅏ|ㅇㅣㄷㅏ||v,adj,ida
s|ㄹㅡㄹㅓㅈㅏ|ㄹㅡㄷㅏ||v,adj
s|ㅅㅕㅆㅈㅏ|ㅅㅣ||eusi
s|ㅇㅓㅆㅈㅏ|ㄷㅏ||v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅆㅈㅏ|ㄷㅏ||v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅆㅈㅏ|ㄷㅏ||v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅆㅈㅏ|ㄷㅏ||v,adj,ida,-시||[ㅗ]
s|ㅓㅆㅈㅏ|ㄷㅏ||v,adj,ida,-시||[ㅜ]
s|ㅕㅆㅈㅏ|ㅣㄷㅏ||v,adj,ida,-시
s|ㅐㅆㅈㅏ|ㅣㄷㅏ||v,adj,ida,-시||[ㅗ]
s|ㅓㅆㅈㅏ|ㅡㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅆㅈㅏ|ㅡㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅆㅈㅏ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-시
s|ㅊㅣㄹㅓㅆㅈㅏ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅆㅈㅏ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅆㅈㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅆㅈㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄹㄹㅏㅆㅈㅏ|ㄹㅡㄷㅏ||v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅆㅈㅏ|ㄹㅡㄷㅏ||v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅆㅈㅏ|ㄹㅡㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅆㅈㅏ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㅇㅗㅏㅆㅈㅏ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅓㅆㅈㅏ|ㄷㄷㅏ||v,adj,ida,-시
s|ㄹㅇㅏㅆㅈㅏ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅓㅆㅈㅏ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅏㅆㅈㅏ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅐㅆㅈㅏ|ㅓㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㅐㅆㅈㅏ|ㅏㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㅒㅆㅈㅏ|ㅑㅎㄷㅏ||adj,ida,-시
s|ㅖㅆㅈㅏ|ㅕㅎㄷㅏ||adj,ida,-시
s|ㅔㅆㅈㅏ|ㅓㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅆㅈㅏ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅇㅣㄹㅐㅆㅈㅏ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅈㅓㄹㅐㅆㅈㅏ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅇㅓㅉㅐㅆㅈㅏ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-시
s|ㅎㅐㅆㅈㅏ|ㅎㅏㄷㅏ||v,adj,ida,-시
s|ㅎㅏㅇㅕㅆㅈㅏ|ㅎㅏㄷㅏ||v,adj,ida,-시
s|ㄴㅗㅏㅆㅈㅏ|ㄴㅗㅎㄷㅏ||v,adj,ida,-시
s|ㅍㅓㅆㅈㅏ|ㅍㅜㄷㅏ||v,adj,ida,-시
# -야
s|ㅇㅏㄴㅣㅇㅑ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㅇㅣㅇㅑ|ㅇㅣㄷㅏ||ida
s|ㅇㅑ|ㄷㅏ||adj,particle,ida||[ㅣ]
s|ㅇㅑ|ㅇㅣㄷㅏ||adj,particle,ida
# -언마는
s|ㅇㅓㄴㅁㅏㄴㅡㄴ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㅇㅓㄴㅁㅏㄴㅡㄴ|ㅇㅣㄷㅏ||ida
s|ㅇㅓㄴㅁㅏㄴㅡㄴ|||eusi
# -언만
s|ㅇㅓㄴㅁㅏㄴ|||p,f,eusi
# -언정
s|ㅇㅓㄴㅈㅓㅇ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㅇㅓㄴㅈㅓㅇ|ㅇㅣㄷㅏ||ida
s|ㅇㅓㄴㅈㅓㅇ|||eusi
# -에라
s|ㅇㅔㄹㅏ|||p
# -(으)오
s|ㅇㅡㅇㅗ|ㄷㅏ|euo|v,adj
s|ㅇㅜㅇㅗ|ㅂㄷㅏ|euo|v,adj
s|ㅇㅡㅇㅗ|ㅅㄷㅏ|euo|v,adj
s|ㅇㅗ|ㅎㄷㅏ|euo|adj
s|ㄹㅇㅡㅇㅗ|ㄷㄷㅏ|euo|v,adj
s|ㅇㅗ||euo|eusi
s|ㅇㅡㅇㅗ||euo|p,f
# -(으)오니까
s|ㅇㅡㅇㅗㄴㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㄴㅣㄲㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㄴㅣㄲㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㄴㅣㄲㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅇㅗㄴㅣㄲㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㄴㅣㄲㅏ|||eusi
s|ㅇㅡㅇㅗㄴㅣㄲㅏ|||p,f
# -(으)오리이까
s|ㅇㅡㅇㅗㄹㅣㅇㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㄹㅣㅇㅣㄲㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㄹㅣㅇㅣㄲㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㄹㅣㅇㅣㄲㅏ|ㅎㄷㅏ||adj
s|ㅇㅗㄹㅣㅇㅣㄲㅏ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅇㅗㄹㅣㅇㅣㄲㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㄹㅣㅇㅣㄲㅏ|||eusi
# -(으)오리이다
s|ㅇㅡㅇㅗㄹㅣㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㄹㅣㅇㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㄹㅣㅇㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㄹㅣㅇㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㅇㅗㄹㅣㅇㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅇㅗㄹㅣㅇㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㄹㅣㅇㅣㄷㅏ|||eusi
# -오이까
s|ㅇㅗㅇㅣㄲㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅗㅇㅣㄲㅏ|||eusi
# -(으)오이다
s|ㅇㅡㅇㅗㅇㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㅇㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅇㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅇㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㅇㅗㅇㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅇㅗㅇㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅇㅣㄷㅏ|||eusi
s|ㅇㅡㅇㅗㅇㅣㄷㅏ|||p,f
# -올습니다
s|ㅇㅏㄴㅣㅇㅗㄹㅅㅡㅂㄴㅣㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㅇㅣㅇㅗㄹㅅㅡㅂㄴㅣㄷㅏ|ㅇㅣㄷㅏ||ida
# -올시다
s|ㅇㅏㄴㅣㅇㅗㄹㅅㅣㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
s|ㅇㅣㅇㅗㄹㅅㅣㄷㅏ|ㅇㅣㄷㅏ||ida
# -(으)옵
s|ㅇㅡㅇㅗㅂ|ㄷㅏ|euob|v,adj
s|ㅇㅜㅇㅗㅂ|ㅂㄷㅏ|euob|v,adj
s|ㅇㅡㅇㅗㅂ|ㅅㄷㅏ|euob|v,adj
s|ㅇㅗㅂ|ㅎㄷㅏ|euob|adj
s|ㄹㅇㅡㅇㅗㅂ|ㄷㄷㅏ|euob|v,adj
s|ㅇㅗㅂ||euob|eusi
s|ㅇㅡㅇㅗㅂ||euob|p,f
# -(으)옵니까
s|ㅇㅡㅇㅗㅂㄴㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㅂㄴㅣㄲㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅂㄴㅣㄲㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅂㄴㅣㄲㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅇㅗㅂㄴㅣㄲㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅂㄴㅣㄲㅏ|||eusi
s|ㅇㅡㅇㅗㅂㄴㅣㄲㅏ|||p,f
# -(으)옵니다
s|ㅇㅜㅇㅗㅂㄴㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅂㄴㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅂㄴㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅇㅗㅂㄴㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅂㄴㅣㄷㅏ|||eusi
s|ㅇㅡㅇㅗㅂㄴㅣㄷㅏ|||p,f
# -(으)옵디까
s|ㅇㅡㅇㅗㅂㄷㅣㄲㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㅂㄷㅣㄲㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅂㄷㅣㄲㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅂㄷㅣㄲㅏ|ㅎㄷㅏ||adj
s|ㅇㅗㅂㄷㅣㄲㅏ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅇㅗㅂㄷㅣㄲㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅂㄷㅣㄲㅏ|||eusi
s|ㅇㅡㅇㅗㅂㄷㅣㄲㅏ|||p,f
# -(으)옵디다
s|ㅇㅡㅇㅗㅂㄷㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㅂㄷㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅂㄷㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅂㄷㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㅇㅗㅂㄷㅣㄷㅏ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅇㅗㅂㄷㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅂㄷㅣㄷㅏ|||eusi
s|ㅇㅡㅇㅗㅂㄷㅣㄷㅏ|||p,f
# -(으)옵소서
s|ㅇㅜㅇㅗㅂㅅㅗㅅㅓ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅂㅅㅗㅅㅓ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅂㅅㅗㅅㅓ|ㅎㄷㅏ||adj
s|ㅇㅗㅂㅅㅗㅅㅓ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㅇㅗㅂㅅㅗㅅㅓ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅂㅅㅗㅅㅓ|||eusi
s|ㅇㅡㅇㅗㅂㅅㅗㅅㅓ|||p,f
# -(으)와
s|ㅇㅡㅇㅗㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅇㅗㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅏ|||eusi,euo,jao
s|ㅇㅡㅇㅗㅏ|||p,f
# -(으)외다
s|ㅇㅡㅇㅗㅣㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅗㅣㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅗㅣㄷㅏ|ㅅㄷㅏ||v,adj
s|ㅇㅗㅣㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅇㅗㅣㄷㅏ|ㄷㄷㅏ||v,adj
s|ㅇㅗㅣㄷㅏ|||eusi
s|ㅇㅡㅇㅗㅣㄷㅏ|||p,f
# -요
s|ㅇㅏㄴㅣㅇㅛ|ㅇㅏㄴㅣㄷㅏ||ida
# -(으)우
s|ㅇㅡㅇㅜ|ㄷㅏ||v,adj
s|ㅇㅜㅇㅜ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅇㅜ|ㅅㄷㅏ||v,adj
s|ㅇㅜ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅇㅜ|ㄷㄷㅏ||v,adj
s|ㅇㅜ|||eusi
s|ㅇㅡㅇㅜ|||p,f
# -(으)이
s|ㅇㅡㅇㅣ|ㄷㅏ||adj
# -(으)ㄴ들
s|ㅇㅡㄴㄷㅡㄹ|ㄷㅏ||v,adj
s|ㅇㅜㄴㄷㅡㄹ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㄷㅡㄹ|ㅅㄷㅏ||v,adj
s|ㄴㄷㅡㄹ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄴㄷㅡㄹ|ㄷㄷㅏ||v,adj
s|ㄴㄷㅡㄹ|||eusi
# -(으)ㄴ즉
s|ㅇㅡㄴㅈㅡㄱ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅈㅡㄱ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅈㅡㄱ|ㅅㄷㅏ||v,adj
s|ㄴㅈㅡㄱ|ㅎㄷㅏ||adj
s|ㄴㅈㅡㄱ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㄴㅈㅡㄱ|ㄷㄷㅏ||v,adj
s|ㄴㅈㅡㄱ|||eusi
s|ㅇㅡㄴㅈㅡㄱ|||p
# -(으)ㄴ즉슨
s|ㅇㅡㄴㅈㅡㄱㅅㅡㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄴㅈㅡㄱㅅㅡㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄴㅈㅡㄱㅅㅡㄴ|ㅅㄷㅏ||v,adj
s|ㄴㅈㅡㄱㅅㅡㄴ|ㅎㄷㅏ||adj
s|ㄴㅈㅡㄱㅅㅡㄴ|ㄹㄷㅏ||v,adj
s|ㄹㅇㅡㄴㅈㅡㄱㅅㅡㄴ|ㄷㄷㅏ||v,adj
s|ㄴㅈㅡㄱㅅㅡㄴ|||eusi
s|ㅇㅡㄴㅈㅡㄱㅅㅡㄴ|||p
# -(으)ㄹ까
s|ㄹㄲㅏ|||eusi
s|ㅇㅡㄹㄲㅏ|||p
s|ㄹㄲㅏ|ㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅡㄹㄲㅏ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄲㅏ|ㄹㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㄹㄲㅏ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄹㄲㅏ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄹㄲㅏ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄹㄲㅏ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
s|ㄹㄲㅏㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅡㄹㄲㅏㅇㅛ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄲㅏㅇㅛ|ㄹㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㄹㄲㅏㅇㅛ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄹㄲㅏㅇㅛ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄹㄲㅏㅇㅛ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄹㄲㅏㅇㅛ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)ㄹ깝쇼
s|ㄹㄲㅏㅂㅅㅛ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄲㅏㅂㅅㅛ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄲㅏㅂㅅㅛ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄲㅏㅂㅅㅛ|ㅅㄷㅏ||v,adj
s|ㄹㄲㅏㅂㅅㅛ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄲㅏㅂㅅㅛ|ㄷㄷㅏ||v,adj
s|ㄹㄲㅏㅂㅅㅛ|||eusi
s|ㅇㅡㄹㄲㅏㅂㅅㅛ|||p
# -(으)ㄹ꼬
s|ㄹㄲㅗ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄲㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄲㅗ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄲㅗ|ㅅㄷㅏ||v,adj
s|ㄹㄲㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄲㅗ|ㄷㄷㅏ||v,adj
s|ㄹㄲㅗ|||eusi
s|ㅇㅡㄹㄲㅗ|||p
# -(으)ㄹ는지
s|ㄹㄴㅡㄴㅈㅣ|ㄷㅏ||v,adj,ida
s|ㄹㄴㅡㄴㅈㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄴㅡㄴㅈㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄴㅡㄴㅈㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄴㅡㄴㅈㅣ|ㅅㄷㅏ||v,adj
s|ㄹㄴㅡㄴㅈㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄴㅡㄴㅈㅣ|ㄷㄷㅏ||v,adj
s|ㄹㄴㅡㄴㅈㅣ|||eusi
s|ㅇㅡㄹㄴㅡㄴㅈㅣ|||p
# -(으)ㄹ데라니
s|ㄹㄷㅔㄹㅏㄴㅣ|ㄷㅏ||adj
s|ㄹㄷㅔㄹㅏㄴㅣ|ㄹㄷㅏ||adj
s|ㅇㅡㄹㄷㅔㄹㅏㄴㅣ|ㄷㅏ||adj
s|ㅇㅜㄹㄷㅔㄹㅏㄴㅣ|ㅂㄷㅏ||adj
s|ㅇㅡㄹㄷㅔㄹㅏㄴㅣ|ㅅㄷㅏ||adj
s|ㄹㄷㅔㄹㅏㄴㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄷㅔㄹㅏㄴㅣ|ㄷㄷㅏ||adj
s|ㄹㄷㅔㄹㅏㄴㅣ|||eusi
# -(으)ㄹ라
s|ㅇㅡㄹㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅇㅡㄹㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅏ|||eusi
s|ㅇㅡㄹㄹㅏ|||p
# -(으)ㄹ라고
s|ㄹㄹㅏㄱㅗ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅏㄱㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅏㄱㅗ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅏㄱㅗ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅏㄱㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅏㄱㅗ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅏㄱㅗ|||eusi
s|ㅇㅡㄹㄹㅏㄱㅗ|||p
# -(으)ㄹ라치면
s|ㄹㄹㅏㅊㅣㅁㅕㄴ|ㄹㄷㅏ||v
s|ㅇㅡㄹㄹㅏㅊㅣㅁㅕㄴ|ㄷㅏ||v
s|ㅇㅜㄹㄹㅏㅊㅣㅁㅕㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㄹㅏㅊㅣㅁㅕㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㄹㅏㅊㅣㅁㅕㄴ|ㄷㄷㅏ||v
s|ㄹㄹㅏㅊㅣㅁㅕㄴ|||eusi
# -(으)ㄹ락
s|ㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|ㄹㄷㅏ||v
s|ㅇㅡㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|ㄷㅏ||v
s|ㅇㅜㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|ㅂㄷㅏ||v
s|ㅇㅡㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|ㄷㄷㅏ||v
s|ㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|||eusi
s|ㅇㅡㄹㄹㅏㄱ ㅁㅏㄹㄹㅏㄱ|||p
# -(으)ㄹ래
s|ㄹㄹㅐ|||eusi
s|ㄹㄹㅐ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄹㄹㅐ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄹㅐ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄹㄹㅐ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㄹㅐ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㄹㅐ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㄹㅐ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄹㄹㅐㅇㅛ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄹㄹㅐㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄹㅐㅇㅛ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄹㄹㅐㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㄹㅐㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㄹㅐㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㄹㅐㅇㅛ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으)ㄹ러니
s|ㄹㄹㅓㄴㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅓㄴㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㅣ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅓㄴㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅓㄴㅣ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅓㄴㅣ|||eusi
s|ㅇㅡㄹㄹㅓㄴㅣ|||p
# -(으)ㄹ러라
s|ㅇㅡㄹㄹㅓㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅓㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅓㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅓㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅓㄹㅏ|||eusi
s|ㅇㅡㄹㄹㅓㄹㅏ|||p
# -(으)ㄹ런가
s|ㄹㄹㅓㄴㄱㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㄱㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅓㄴㄱㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㄱㅏ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅓㄴㄱㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅓㄴㄱㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅓㄴㄱㅏ|||eusi
s|ㅇㅡㄹㄹㅓㄴㄱㅏ|||p
# -(으)ㄹ런고
s|ㄹㄹㅓㄴㄱㅗ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㄱㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅓㄴㄱㅗ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㄱㅗ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅓㄴㄱㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅓㄴㄱㅗ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅓㄴㄱㅗ|||eusi
s|ㅇㅡㄹㄹㅓㄴㄱㅗ|||p
# -(으)ㄹ런지
s|ㄹㄹㅓㄴㅈㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㅈㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅓㄴㅈㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅓㄴㅈㅣ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅓㄴㅈㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅓㄴㅈㅣ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅓㄴㅈㅣ|||eusi
s|ㅇㅡㄹㄹㅓㄴㅈㅣ|||p
# -(으)ㄹ레
s|ㅇㅡㄹㄹㅔ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅔ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅔ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅔ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅔ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅔ|||eusi
s|ㅇㅡㄹㄹㅔ|||p
# -(으)ㄹ레라
s|ㅇㅡㄹㄹㅔㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㄹㅔㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㄹㅔㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㄹㅔㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㄹㅔㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㄹㅔㄹㅏ|||eusi
s|ㅇㅡㄹㄹㅔㄹㅏ|||p
# -(으)ㄹ려고
s|ㄹㄹㅕㄱㅗ|ㄷㅏ||v
s|ㄹㄹㅕㄱㅗ|ㄹㄷㅏ||v
s|ㅇㅡㄹㄹㅕㄱㅗ|ㄷㅏ||v
s|ㄹㅇㅡㄹㄹㅕㄱㅗ|ㄷㄷㅏ||v
s|ㄹㄹㅕㄱㅗ|||eusi
# -(으)ㄹ망정
s|ㄹㅁㅏㅇㅈㅓㅇ|ㄹㄷㅏ||v,adj
s|ㅇㅜㄹㅁㅏㅇㅈㅓㅇ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅁㅏㅇㅈㅓㅇ|ㅅㄷㅏ||v,adj
s|ㄹㅁㅏㅇㅈㅓㅇ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅁㅏㅇㅈㅓㅇ|ㄷㄷㅏ||v,adj
s|ㄹㅁㅏㅇㅈㅓㅇ|||eusi
s|ㅇㅡㄹㅁㅏㅇㅈㅓㅇ|||p
# -(으)ㄹ밖에
s|ㄹㅂㅏㄲㅇㅔ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅂㅏㄲㅇㅔ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅂㅏㄲㅇㅔ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅂㅏㄲㅇㅔ|ㅅㄷㅏ||v,adj
s|ㄹㅂㅏㄲㅇㅔ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅂㅏㄲㅇㅔ|ㄷㄷㅏ||v,adj
s|ㄹㅂㅏㄲㅇㅔ|||eusi
s|ㅇㅡㄹㅂㅏㄲㅇㅔ|||p
# -(으)ㄹ뿐더러
s|ㄹㅃㅜㄴㄷㅓㄹㅓ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅃㅜㄴㄷㅓㄹㅓ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅃㅜㄴㄷㅓㄹㅓ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅃㅜㄴㄷㅓㄹㅓ|ㅅㄷㅏ||v,adj
s|ㄹㅃㅜㄴㄷㅓㄹㅓ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅃㅜㄴㄷㅓㄹㅓ|ㄷㄷㅏ||v,adj
s|ㄹㅃㅜㄴㄷㅓㄹㅓ|||eusi
s|ㅇㅡㄹㅃㅜㄴㄷㅓㄹㅓ|||p
# -(으)ㄹ사
s|ㄹㅅㅏ|ㄷㅏ||adj
s|ㄹㅅㅏ|ㄹㄷㅏ||adj
s|ㅇㅡㄹㅅㅏ|ㄷㅏ||adj
s|ㅇㅜㄹㅅㅏ|ㅂㄷㅏ||adj
s|ㅇㅡㄹㅅㅏ|ㅅㄷㅏ||adj
s|ㄹㅅㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅏ|ㄷㄷㅏ||adj
# -(으)ㄹ새
s|ㄹㅅㅐ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅐ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅐ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅐ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅐ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅐ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅐ|||eusi
s|ㅇㅡㄹㅅㅐ|||p
# -(으)ㄹ세
s|ㄹㅅㅔ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅔ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅔ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅔ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅔ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅔ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅔ|||eusi
s|ㅇㅡㄹㅅㅔ|||p
# -(으)ㄹ세라
s|ㄹㅅㅔㄹㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅔㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅔㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅔㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅔㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅔㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅔㄹㅏ|||eusi
s|ㅇㅡㄹㅅㅔㄹㅏ|||p
# -(으)ㄹ세말이지
s|ㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|||eusi
s|ㅇㅡㄹㅅㅔㅁㅏㄹㅇㅣㅈㅣ|||p
# -(으)ㄹ소냐
s|ㄹㅅㅗㄴㅑ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅗㄴㅑ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅗㄴㅑ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅗㄴㅑ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅗㄴㅑ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅗㄴㅑ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅗㄴㅑ|||eusi
s|ㅇㅡㄹㅅㅗㄴㅑ|||p
# -(으)ㄹ손가
s|ㄹㅅㅗㄴㄱㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅗㄴㄱㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅗㄴㄱㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅗㄴㄱㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅗㄴㄱㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅗㄴㄱㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅗㄴㄱㅏ|||eusi
s|ㅇㅡㄹㅅㅗㄴㄱㅏ|||p
# -(으)ㄹ수록
s|ㄹㅅㅜㄹㅗㄱ|||eusi
s|ㅇㅡㄹㅅㅜㄹㅗㄱ|||p
s|ㄹㅅㅜㄹㅗㄱ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄹㅅㅜㄹㅗㄱ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㅅㅜㄹㅗㄱ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄹㅅㅜㄹㅗㄱ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㅅㅜㄹㅗㄱ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㅅㅜㄹㅗㄱ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㅅㅜㄹㅗㄱ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -(으)ㄹ시
s|ㄹㅅㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅅㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅅㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅅㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅅㅣ|||eusi
s|ㅇㅡㄹㅅㅣ|||p
# -(으)ㄹ시고
s|ㄹㅅㅣㄱㅗ|ㄷㅏ||adj,ida
s|ㄹㅅㅣㄱㅗ|ㄹㄷㅏ||adj
s|ㅇㅡㄹㅅㅣㄱㅗ|ㄷㅏ||adj
s|ㅇㅜㄹㅅㅣㄱㅗ|ㅂㄷㅏ||adj
s|ㅇㅡㄹㅅㅣㄱㅗ|ㅅㄷㅏ||adj
s|ㄹㅅㅣㄱㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅅㅣㄱㅗ|ㄷㄷㅏ||adj
s|ㄹㅅㅣㄱㅗ|||eusi
s|ㅇㅡㄹㅅㅣㄱㅗ|||p
# -(으)ㄹ싸록
s|ㄹㅆㅏㄹㅗㄱ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅆㅏㄹㅗㄱ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅆㅏㄹㅗㄱ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅆㅏㄹㅗㄱ|ㅅㄷㅏ||v,adj
s|ㄹㅆㅏㄹㅗㄱ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅆㅏㄹㅗㄱ|ㄷㄷㅏ||v,adj
s|ㄹㅆㅏㄹㅗㄱ|||eusi
s|ㅇㅡㄹㅆㅏㄹㅗㄱ|||p
# -(으)ㄹ쏘냐
s|ㄹㅆㅗㄴㅑ|ㄹㄷㅏ||v,adj
s|ㅇㅜㄹㅆㅗㄴㅑ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅆㅗㄴㅑ|ㅅㄷㅏ||v,adj
s|ㄹㅆㅗㄴㅑ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅆㅗㄴㅑ|ㄷㄷㅏ||v,adj
s|ㄹㅆㅗㄴㅑ|||eusi
s|ㅇㅡㄹㅆㅗㄴㅑ|||p
# -(으)ㄹ쏜가
s|ㄹㅆㅗㄴㄱㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅆㅗㄴㄱㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅆㅗㄴㄱㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅆㅗㄴㄱㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅆㅗㄴㄱㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅆㅗㄴㄱㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅆㅗㄴㄱㅏ|||eusi
s|ㅇㅡㄹㅆㅗㄴㄱㅏ|||p
# -(으)ㄹ이만큼
s|ㄹㅇㅣㅁㅏㄴㅋㅡㅁ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅇㅣㅁㅏㄴㅋㅡㅁ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅇㅣㅁㅏㄴㅋㅡㅁ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅇㅣㅁㅏㄴㅋㅡㅁ|ㅅㄷㅏ||v,adj
s|ㄹㅇㅣㅁㅏㄴㅋㅡㅁ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅇㅣㅁㅏㄴㅋㅡㅁ|ㄷㄷㅏ||v,adj
s|ㄹㅇㅣㅁㅏㄴㅋㅡㅁ|||eusi,euo
s|ㅇㅡㄹㅇㅣㅁㅏㄴㅋㅡㅁ|||p
# -(으)ㄹ작시면
s|ㄹㅈㅏㄱㅅㅣㅁㅕㄴ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅈㅏㄱㅅㅣㅁㅕㄴ|ㄷㅏ||v
s|ㅇㅜㄹㅈㅏㄱㅅㅣㅁㅕㄴ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅈㅏㄱㅅㅣㅁㅕㄴ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅈㅏㄱㅅㅣㅁㅕㄴ|ㄷㄷㅏ||v
s|ㄹㅈㅏㄱㅅㅣㅁㅕㄴ|||eusi
# -(으)ㄹ지
s|ㄹㅈㅣ|||eusi
s|ㅇㅡㄹㅈㅣ|||p
s|ㄹㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅡㄹㅈㅣ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㅈㅣ|ㄹㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅇㅜㄹㅈㅣ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㄹㅈㅣ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㄹㅈㅣ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㄹㅈㅣ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)ㄹ지나
s|ㄹㅈㅣㄴㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅏ|||eusi
s|ㅇㅡㄹㅈㅣㄴㅏ|||p
# -(으)ㄹ지니
s|ㄹㅈㅣㄴㅣ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅣ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㅣ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅣ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅣ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㅣ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅣ|||eusi
s|ㅇㅡㄹㅈㅣㄴㅣ|||p
# -(으)ㄹ지니라
s|ㄹㅈㅣㄴㅣㄹㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅣㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㅣㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅣㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅣㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㅣㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅣㄹㅏ|||eusi
s|ㅇㅡㄹㅈㅣㄴㅣㄹㅏ|||p
# -(으)ㄹ지라
s|ㄹㅈㅣㄹㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄹㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄹㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄹㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄹㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄹㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄹㅏ|||eusi
s|ㅇㅡㄹㅈㅣㄹㅏ|||p
# -(으)ㄹ지라도
s|ㄹㅈㅣㄹㅏㄷㅗ|ㄷㅏ||v,adj,ida
s|ㅇㅡㄹㅈㅣㄹㅏㄷㅗ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄹㅏㄷㅗ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄹㅏㄷㅗ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄹㅏㄷㅗ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄹㅏㄷㅗ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄹㅏㄷㅗ|||eusi
s|ㅇㅡㄹㅈㅣㄹㅏㄷㅗ|||p
# -(으)ㄹ지로다
s|ㄹㅈㅣㄹㅗㄷㅏ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄹㅗㄷㅏ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄹㅗㄷㅏ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄹㅗㄷㅏ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄹㅗㄷㅏ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄹㅗㄷㅏ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄹㅗㄷㅏ|||eusi
s|ㅇㅡㄹㅈㅣㄹㅗㄷㅏ|||p
# -(으)ㄹ지며
s|ㄹㅈㅣㅁㅕ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㅁㅕ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㅁㅕ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㅁㅕ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㅁㅕ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㅁㅕ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㅁㅕ|||eusi
s|ㅇㅡㄹㅈㅣㅁㅕ|||p
# -(으)ㄹ지어다
s|ㄹㅈㅣㅇㅓㄷㅏ|ㄹㄷㅏ||v
s|ㅇㅡㄹㅈㅣㅇㅓㄷㅏ|ㄷㅏ||v
s|ㅇㅜㄹㅈㅣㅇㅓㄷㅏ|ㅂㄷㅏ||v
s|ㅇㅡㄹㅈㅣㅇㅓㄷㅏ|ㅅㄷㅏ||v
s|ㄹㅇㅡㄹㅈㅣㅇㅓㄷㅏ|ㄷㄷㅏ||v
s|ㄹㅈㅣㅇㅓㄷㅏ|||eusi
# -(으)ㄹ지언정
s|ㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㄹㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㅇㅓㄴㅈㅓㅇ|||eusi
s|ㅇㅡㄹㅈㅣㅇㅓㄴㅈㅓㅇ|||p
# -(으)ㄹ진대
s|ㄹㅈㅣㄴㄷㅐ|ㄹㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㄷㅐ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㄷㅐ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㄷㅐ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㄷㅐ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㄷㅐ|||eusi
s|ㅇㅡㄹㅈㅣㄴㄷㅐ|||p
# -(으)ㄹ진대는
s|ㄹㅈㅣㄴㄷㅐㄴㅡㄴ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㄷㅐㄴㅡㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㄷㅐㄴㅡㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㄷㅐㄴㅡㄴ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㄷㅐㄴㅡㄴ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㄷㅐㄴㅡㄴ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㄷㅐㄴㅡㄴ|||eusi
s|ㅇㅡㄹㅈㅣㄴㄷㅐㄴㅡㄴ|||p
# -(으)ㄹ진댄
s|ㄹㅈㅣㄴㄷㅐㄴ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㄷㅐㄴ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㄷㅐㄴ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㄷㅐㄴ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㄷㅐㄴ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㄷㅐㄴ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㄷㅐㄴ|||eusi
s|ㅇㅡㄹㅈㅣㄴㄷㅐㄴ|||p
# -(으)ㄹ진저
s|ㄹㅈㅣㄴㅈㅓ|ㄹㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅈㅓ|ㄷㅏ||v,adj
s|ㅇㅜㄹㅈㅣㄴㅈㅓ|ㅂㄷㅏ||v,adj
s|ㅇㅡㄹㅈㅣㄴㅈㅓ|ㅅㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅈㅓ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㄹㅈㅣㄴㅈㅓ|ㄷㄷㅏ||v,adj
s|ㄹㅈㅣㄴㅈㅓ|||eusi
s|ㅇㅡㄹㅈㅣㄴㅈㅓ|||p
# -(으)ㅁ
s|ㄹㅁ|ㄹㄷㅏ||v,adj
s|ㅁ|||eusi
s|ㅇㅡㅁ|||p,f
s|ㅁ|ㄷㅏ||v,adj,ida,-었,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㅁ|ㄷㅏ||v,adj,ida,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㅁ|ㅂㄷㅏ||v,adj,ida,-었,-시|1
s|ㄹㅇㅡㅁ|ㄷㄷㅏ||v,adj,ida,-었,-시
s|ㅇㅡㅁ|ㅅㄷㅏ||v,adj,ida,-었,-시||{vowel}
s|ㅁ|ㅎㄷㅏ||adj,ida,-었,-시||[ㅏㅓㅑㅕ]
# -(으)ㅁ세
s|ㅁㅅㅔ|ㄷㅏ||v
s|ㄹㅁㅅㅔ|ㄹㄷㅏ||v
s|ㅇㅡㅁㅅㅔ|ㄷㅏ||v
s|ㅇㅜㅁㅅㅔ|ㅂㄷㅏ||v
s|ㅇㅡㅁㅅㅔ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅁㅅㅔ|ㄷㄷㅏ||v
# -(으)ㅁ도
s|ㄹㅁㄷㅗ|ㄹㄷㅏ||v,adj
s|ㅁㄷㅗ|ㅎㄷㅏ||adj
s|ㅁㄷㅗ|||eusi
s|ㅇㅡㅁㄷㅗ|||p,f
# -(으)ㅁ에랴
s|ㄹㅁㅇㅔㄹㅑ|ㄹㄷㅏ||v,adj
s|ㅇㅡㅁㅇㅔㄹㅑ|ㄷㅏ||v,adj
s|ㅇㅜㅁㅇㅔㄹㅑ|ㅂㄷㅏ||v,adj
s|ㅇㅡㅁㅇㅔㄹㅑ|ㅅㄷㅏ||v,adj
s|ㅁㅇㅔㄹㅑ|ㅎㄷㅏ||adj
s|ㄹㅇㅡㅁㅇㅔㄹㅑ|ㄷㄷㅏ||v,adj
s|ㅁㅇㅔㄹㅑ|||eusi
s|ㅇㅡㅁㅇㅔㄹㅑ|||p,f
# -(으)ㅂ쇼
s|ㅂㅅㅛ|ㄷㅏ||v
s|ㅂㅅㅛ|ㄹㄷㅏ||v
s|ㅇㅡㅂㅅㅛ|ㄷㅏ||v
s|ㅇㅜㅂㅅㅛ|ㅂㄷㅏ||v
s|ㅇㅡㅂㅅㅛ|ㅅㄷㅏ||v
s|ㄹㅇㅡㅂㅅㅛ|ㄷㄷㅏ||v
# -자
s|ㅈㅏ|ㄷㅏ||v,ida
s|ㅈㅏ|ㄷㅏ||v,-시|2
# -자구
s|ㅈㅏㄱㅜ|ㄷㅏ||v
# -자꾸나
s|ㅈㅏㄲㅜㄴㅏ|ㄷㅏ||v
# -자느니
s|ㅈㅏㄴㅡㄴㅣ|ㄷㅏ||v
# -자니까
s|ㅈㅏㄴㅣㄲㅏ|ㄷㅏ||v
# -자마자
s|ㅈㅏㅁㅏㅈㅏ|||eusi
s|ㅈㅏㅁㅏㅈㅏ|ㄷㅏ||v,-시|2
# -자며
s|ㅈㅏㅁㅕ|ㄷㅏ||v
# -자면
s|ㅈㅏㅁㅕㄴ|ㄷㅏ||v
# -자면서
s|ㅈㅏㅁㅕㄴㅅㅓ|ㄷㅏ||v
# -자손
s|ㅈㅏㅅㅗㄴ|ㄷㅏ||v
# -자오
s|ㅈㅏㅇㅗ|ㄷㅏ|jao|v
# -자옵
s|ㅈㅏㅇㅗㅂ|ㄷㅏ|jaob|v
# -죠
s|ㅈㅛ|||p,f,eusi
s|ㅈㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -지
s|ㅈㅣ|||p,f,eusi
s|ㅈㅣ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㅈㅣㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -지마는
s|ㅈㅣㅁㅏㄴㅡㄴ|ㄷㅏ||v,adj,ida
s|ㅈㅣㅁㅏㄴㅡㄴ|||p,f
# -지만서도
s|ㅈㅣㅁㅏㄴㅅㅓㄷㅗ|ㄷㅏ||v,adj,ida
s|ㅈㅣㅁㅏㄴㅅㅓㄷㅗ|||p,f
# -지요
s|ㅈㅣㅇㅛ|||p,f,eusi
# -(으)ㅂ시오
s|ㅂㅅㅣㅇㅗ|ㄷㅏ||v,-시||{vowel}
s|ㅇㅡㅂㅅㅣㅇㅗ|ㄷㅏ||v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅂㅅㅣㅇㅗ|ㄹㄷㅏ||v,-시||{vowel}
s|ㅇㅜㅂㅅㅣㅇㅗ|ㅂㄷㅏ||v,-시|1
s|ㄹㅇㅡㅂㅅㅣㅇㅗ|ㄷㄷㅏ||v,-시
s|ㅇㅡㅂㅅㅣㅇㅗ|ㅅㄷㅏ||v,-시||{vowel}
# -(으)ㅂ시다
s|ㅂㅅㅣㄷㅏ|ㄷㅏ||v,-시||{vowel}
s|ㅇㅡㅂㅅㅣㄷㅏ|ㄷㅏ||v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅂㅅㅣㄷㅏ|ㄹㄷㅏ||v,-시||{vowel}
s|ㅇㅜㅂㅅㅣㄷㅏ|ㅂㄷㅏ||v,-시|1
s|ㄹㅇㅡㅂㅅㅣㄷㅏ|ㄷㄷㅏ||v,-시
s|ㅇㅡㅂㅅㅣㄷㅏ|ㅅㄷㅏ||v,-시||{vowel}
# -(으)시
s|ㅅㅣㄷㅏ|ㄷㅏ|-시|v,adj,ida||{vowel}
s|ㅇㅡㅅㅣㄷㅏ|ㄷㅏ|-시|v,adj,ida||[\u3131-\u3138\u313A-\u314E]
s|ㅅㅣㄷㅏ|ㄹㄷㅏ|-시|v,adj,ida||{vowel}
s|ㅇㅜㅅㅣㄷㅏ|ㅂㄷㅏ|-시|v,adj,ida|1
s|ㄹㅇㅡㅅㅣㄷㅏ|ㄷㄷㅏ|-시|v,adj,ida
s|ㅇㅡㅅㅣㄷㅏ|ㅅㄷㅏ|-시|v,adj,ida||{vowel}
s|ㅅㅣㄷㅏ|ㅎㄷㅏ|-시|adj,ida||[ㅏㅓㅑㅕ]
s|ㅅㅣ|ㄷㅏ|eusi|v,adj,ida||{vowel}
s|ㅇㅡㅅㅣ|ㄷㅏ|eusi|v,adj,ida||[\u3131-\u3138\u313A-\u314E]
s|ㅅㅣ|ㄹㄷㅏ|eusi|v,adj,ida||{vowel}
s|ㅇㅜㅅㅣ|ㅂㄷㅏ|eusi|v,adj,ida|1
s|ㄹㅇㅡㅅㅣ|ㄷㄷㅏ|eusi|v,adj,ida
s|ㅇㅡㅅㅣ|ㅅㄷㅏ|eusi|v,adj,ida||{vowel}
s|ㅅㅣ|ㅎㄷㅏ|eusi|adj,ida||[ㅏㅓㅑㅕ]
# -거라
s|ㄱㅓㄹㅏ|ㄷㅏ||v|2
s|ㄴㅓㄹㅏ|ㄷㅏ||v|2
# -나요
s|ㄴㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅏ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅏㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄴㅏㅇㅛ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
# -잖아
s|ㅈㅏㄴㅎㅇㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㅈㅏㄴㅎㅇㅏㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -더라
s|ㄷㅓㄹㅏ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄷㅓㄹㅏㄱㅗ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄷㅓㄹㅏㄱㅗㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
s|ㄷㅓㄱㅜㄴㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -(으)ㄹ게
s|ㄹㄱㅔ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄹㄱㅔ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄱㅔ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄹㄱㅔ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㄱㅔ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㄱㅔ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㄱㅔ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
s|ㄹㄱㅔㅇㅛ|ㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅡㄹㄱㅔㅇㅛ|ㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄹㄱㅔㅇㅛ|ㄹㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㄹㄱㅔㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅡㄹㄱㅔㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅡㄹㄱㅔㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㄹㄱㅔㅇㅛ|ㅎㄷㅏ||adj,ida,-시||[ㅏㅓㅑㅕ]
# -고요
s|ㄱㅗㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -니까요
s|ㄴㅣㄲㅏㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅡㄴㅣㄲㅏㅇㅛ|ㄷㅏ||v,adj,ida,-겠,-었,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄴㅣㄲㅏㅇㅛ|ㄹㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㅇㅜㄴㅣㄲㅏㅇㅛ|ㅂㄷㅏ||v,adj,ida,-겠,-었,-시|1
s|ㄹㅇㅡㄴㅣㄲㅏㅇㅛ|ㄷㄷㅏ||v,adj,ida,-겠,-었,-시
s|ㅇㅡㄴㅣㄲㅏㅇㅛ|ㅅㄷㅏ||v,adj,ida,-겠,-었,-시||{vowel}
s|ㄴㅣㄲㅏㅇㅛ|ㅎㄷㅏ||adj,ida,-겠,-었,-시||[ㅏㅓㅑㅕ]
# -어서요
s|ㅇㅓㅅㅓㅇㅛ|ㄷㅏ||v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅅㅓㅇㅛ|ㄷㅏ||v,adj,ida,-시|2||[ㅏㅓㅕㅡ]
s|ㅅㅓㅇㅛ|ㄷㅏ||v,adj,ida,-시||[ㅏㅓㅕㅐㅔ]
s|ㅏㅅㅓㅇㅛ|ㄷㅏ||v,adj,ida,-시||[ㅗ]
s|ㅓㅅㅓㅇㅛ|ㄷㅏ||v,adj,ida,-시||[ㅜ]
s|ㅕㅅㅓㅇㅛ|ㅣㄷㅏ||v,adj,ida,-시
s|ㅐㅅㅓㅇㅛ|ㅣㄷㅏ||v,adj,ida,-시||[ㅗ]
s|ㅓㅅㅓㅇㅛ|ㅡㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅅㅓㅇㅛ|ㅡㄷㅏ||v,adj,ida,-시||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅅㅓㅇㅛ|ㄸㅏㄹㅡㄷㅏ||v,adj,ida,-시
s|ㅊㅣㄹㅓㅅㅓㅇㅛ|ㅊㅣㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄷㅡㄹㄹㅓㅅㅓㅇㅛ|ㄷㅡㄹㄹㅡㄷㅏ||v,adj,ida,-시
s|ㅇㅜㄹㅓㄹㅓㅅㅓㅇㅛ|ㅇㅜㄹㅓㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄷㅏㄷㅏㄹㅏㅅㅓㅇㅛ|ㄷㅏㄷㅏㄹㅡㄷㅏ||v,adj,ida,-시
s|ㄹㄹㅏㅅㅓㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-시||[ㅏㅗㅑ]
s|ㄹㄹㅓㅅㅓㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-시||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅅㅓㅇㅛ|ㄹㅡㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅜㅓㅅㅓㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㅇㅗㅏㅅㅓㅇㅛ|ㅂㄷㅏ||v,adj,ida,-시|1
s|ㄹㅇㅓㅅㅓㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㄹㅇㅏㅅㅓㅇㅛ|ㄷㄷㅏ||v,adj,ida,-시
s|ㅇㅓㅅㅓㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅇㅏㅅㅓㅇㅛ|ㅅㄷㅏ||v,adj,ida,-시||{vowel}
s|ㅐㅅㅓㅇㅛ|ㅓㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㅐㅅㅓㅇㅛ|ㅏㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㅒㅅㅓㅇㅛ|ㅑㅎㄷㅏ||adj,ida,-시
s|ㅖㅅㅓㅇㅛ|ㅕㅎㄷㅏ||adj,ida,-시
s|ㅔㅅㅓㅇㅛ|ㅓㅎㄷㅏ||adj,ida,-시||{consonant}
s|ㄱㅡㄹㅐㅅㅓㅇㅛ|ㄱㅡㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅇㅣㄹㅐㅅㅓㅇㅛ|ㅇㅣㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅈㅓㄹㅐㅅㅓㅇㅛ|ㅈㅓㄹㅓㄷㅏ||v,adj,ida,-시
s|ㅇㅓㅉㅐㅅㅓㅇㅛ|ㅇㅓㅉㅓㄷㅏ||v,adj,ida,-시
s|ㅎㅐㅅㅓㅇㅛ|ㅎㅏㄷㅏ||v,adj,ida,-시
s|ㅎㅏㅇㅕㅅㅓㅇㅛ|ㅎㅏㄷㅏ||v,adj,ida,-시
s|ㄴㅗㅏㅅㅓㅇㅛ|ㄴㅗㅎㄷㅏ||v,adj,ida,-시
s|ㅍㅓㅅㅓㅇㅛ|ㅍㅜㄷㅏ||v,adj,ida,-시
# -고
s|ㄱㅗ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -지만
s|ㅈㅣㅁㅏㄴ|ㄷㅏ||v,adj,ida,-겠,-었,-시|2
# -(으)려 하다
s|ㄹㅕ ㅎㅏㄷㅏ|ㄷㅏ|v|v,-시||[\u314F-\u3163ㄹ]
s|ㅇㅡㄹㅕ ㅎㅏㄷㅏ|ㄷㅏ|v|v,-시||[\u3131-\u3138\u313A-\u314E]
s|ㅇㅜㄹㅕ ㅎㅏㄷㅏ|ㅂㄷㅏ|v|v,-시|1
s|ㄹㅇㅡㄹㅕ ㅎㅏㄷㅏ|ㄷㄷㅏ|v|v,-시
s|ㅇㅡㄹㅕ ㅎㅏㄷㅏ|ㅅㄷㅏ|v|v,-시||{vowel}
# -자고
s|ㅈㅏㄱㅗ|ㄷㅏ||v,-시|2
s|ㅈㅏㄱㅗㅇㅛ|ㄷㅏ||v,-시|2
s|ㅈㅐ|ㄷㅏ||v,-시|2
s|ㅈㅐㅇㅛ|ㄷㅏ||v,-시|2
# -어하다
s|ㅇㅓㅎㅏㄷㅏ|ㄷㅏ|v,adj,ida|adj|2||[ㅏㅓㅕㅡ]
s|ㅇㅏㅎㅏㄷㅏ|ㄷㅏ|v,adj,ida|adj|2||[ㅏㅓㅕㅡ]
s|ㅎㅏㄷㅏ|ㄷㅏ|v,adj,ida|adj||[ㅏㅓㅕㅐㅔ]
s|ㅏㅎㅏㄷㅏ|ㄷㅏ|v,adj,ida|adj||[ㅗ]
s|ㅓㅎㅏㄷㅏ|ㄷㅏ|v,adj,ida|adj||[ㅜ]
s|ㅕㅎㅏㄷㅏ|ㅣㄷㅏ|v,adj,ida|adj
s|ㅐㅎㅏㄷㅏ|ㅣㄷㅏ|v,adj,ida|adj||[ㅗ]
s|ㅓㅎㅏㄷㅏ|ㅡㄷㅏ|v,adj,ida|adj||[\u3131-\u3138\u313A-\u314E]
s|ㅏㅎㅏㄷㅏ|ㅡㄷㅏ|v,adj,ida|adj||[\u3131-\u3138\u313A-\u314E]
s|ㄸㅏㄹㅏㅎㅏㄷㅏ|ㄸㅏㄹㅡㄷㅏ|v,adj,ida|adj
s|ㅊㅣㄹㅓㅎㅏㄷㅏ|ㅊㅣㄹㅡㄷㅏ|v,adj,ida|adj
"""

    private const val BASE_RULES_PART_4 = """
s|ㄷㅡㄹㄹㅓㅎㅏㄷㅏ|ㄷㅡㄹㄹㅡㄷㅏ|v,adj,ida|adj
s|ㅇㅜㄹㅓㄹㅓㅎㅏㄷㅏ|ㅇㅜㄹㅓㄹㅡㄷㅏ|v,adj,ida|adj
s|ㄷㅏㄷㅏㄹㅏㅎㅏㄷㅏ|ㄷㅏㄷㅏㄹㅡㄷㅏ|v,adj,ida|adj
s|ㄹㄹㅏㅎㅏㄷㅏ|ㄹㅡㄷㅏ|v,adj,ida|adj||[ㅏㅗㅑ]
s|ㄹㄹㅓㅎㅏㄷㅏ|ㄹㅡㄷㅏ|v,adj,ida|adj||[ㅓㅕㅜㅠㅡㅣㅐㅔㅒㅖ]
s|ㄹㅡㄹㅓㅎㅏㄷㅏ|ㄹㅡㄷㅏ|v,adj,ida|adj||{vowel}
s|ㅇㅜㅓㅎㅏㄷㅏ|ㅂㄷㅏ|v,adj,ida|adj|1
s|ㅇㅗㅏㅎㅏㄷㅏ|ㅂㄷㅏ|v,adj,ida|adj|1
s|ㄹㅇㅓㅎㅏㄷㅏ|ㄷㄷㅏ|v,adj,ida|adj
s|ㄹㅇㅏㅎㅏㄷㅏ|ㄷㄷㅏ|v,adj,ida|adj
s|ㅇㅓㅎㅏㄷㅏ|ㅅㄷㅏ|v,adj,ida|adj||{vowel}
s|ㅇㅏㅎㅏㄷㅏ|ㅅㄷㅏ|v,adj,ida|adj||{vowel}
s|ㅐㅎㅏㄷㅏ|ㅓㅎㄷㅏ|v,adj,ida|adj||{consonant}
s|ㅐㅎㅏㄷㅏ|ㅏㅎㄷㅏ|v,adj,ida|adj||{consonant}
s|ㅒㅎㅏㄷㅏ|ㅑㅎㄷㅏ|v,adj,ida|adj
s|ㅖㅎㅏㄷㅏ|ㅕㅎㄷㅏ|v,adj,ida|adj
s|ㅔㅎㅏㄷㅏ|ㅓㅎㄷㅏ|v,adj,ida|adj||{consonant}
s|ㄱㅡㄹㅐㅎㅏㄷㅏ|ㄱㅡㄹㅓㄷㅏ|v,adj,ida|adj
s|ㅇㅣㄹㅐㅎㅏㄷㅏ|ㅇㅣㄹㅓㄷㅏ|v,adj,ida|adj
s|ㅈㅓㄹㅐㅎㅏㄷㅏ|ㅈㅓㄹㅓㄷㅏ|v,adj,ida|adj
s|ㅇㅓㅉㅐㅎㅏㄷㅏ|ㅇㅓㅉㅓㄷㅏ|v,adj,ida|adj
s|ㅎㅐㅎㅏㄷㅏ|ㅎㅏㄷㅏ|v,adj,ida|adj
s|ㅎㅏㅇㅕㅎㅏㄷㅏ|ㅎㅏㄷㅏ|v,adj,ida|adj
s|ㄴㅗㅏㅎㅏㄷㅏ|ㄴㅗㅎㄷㅏ|v,adj,ida|adj
s|ㅍㅓㅎㅏㄷㅏ|ㅍㅜㄷㅏ|v,adj,ida|adj
# -이에요
s|ㅇㅔㅇㅛ|ㄷㅏ||adj,particle,ida||[ㅣ]
s|ㅇㅖㅇㅛ|ㅇㅣㄷㅏ||adj,particle,ida
# -이라
s|ㄹㅏ|ㄷㅏ||adj,particle,ida||[ㅣ]
s|ㄹㅏㅁㅕㄴ|ㄷㅏ||adj,particle,ida||[ㅣ]
s|ㄹㅏㄴ|ㄷㅏ||adj,particle,ida||[ㅣ]
# topic
w|ㄴㅏㄴ|ㄴㅏ||n,pron
w|ㄴㅓㄴ|ㄴㅓ||n,pron
w|ㅈㅓㄴ|ㅈㅓ||n,pron
w|ㅇㅜㄹㅣㄴ|ㅇㅜㄹㅣ||n,pron
w|ㅈㅓㅎㅡㅣㄴ|ㅈㅓㅎㅡㅣ||n,pron
w|ㄴㅓㅎㅡㅣㄴ|ㄴㅓㅎㅡㅣ||n,pron
w|ㅇㅣㄱㅓㄴ|ㅇㅣㄱㅓㅅ||n,pron
w|ㄱㅡㄱㅓㄴ|ㄱㅡㄱㅓㅅ||n,pron
w|ㅈㅓㄱㅓㄴ|ㅈㅓㄱㅓㅅ||n,pron
w|ㅇㅕㄱㅣㄴ|ㅇㅕㄱㅣ||n,pron
w|ㄱㅓㄱㅣㄴ|ㄱㅓㄱㅣ||n,pron
w|ㅈㅓㄱㅣㄴ|ㅈㅓㄱㅣ||n,pron
w|ㅇㅒㄴ|ㅇㅒ||n,pron
w|ㄱㅒㄴ|ㄱㅒ||n,pron
w|ㅈㅒㄴ|ㅈㅒ||n,pron
w|ㄱㅓㄴ|ㄱㅓㅅ||n,pron
# object
w|ㄴㅏㄹ|ㄴㅏ||n,pron
w|ㄴㅓㄹ|ㄴㅓ||n,pron
w|ㅈㅓㄹ|ㅈㅓ||n,pron
w|ㅇㅜㄹㅣㄹ|ㅇㅜㄹㅣ||n,pron
w|ㅇㅣㄱㅓㄹ|ㅇㅣㄱㅓㅅ||n,pron
w|ㄱㅡㄱㅓㄹ|ㄱㅡㄱㅓㅅ||n,pron
w|ㅈㅓㄱㅓㄹ|ㅈㅓㄱㅓㅅ||n,pron
w|ㅁㅜㅓㄹ|ㅁㅜㅇㅓㅅ||n,pron
w|ㅁㅜㅓㄹ|ㅁㅜㅓ||n,pron
w|ㅇㅕㄱㅣㄹ|ㅇㅕㄱㅣ||n,pron
w|ㄱㅓㄱㅣㄹ|ㄱㅓㄱㅣ||n,pron
w|ㅈㅓㄱㅣㄹ|ㅈㅓㄱㅣ||n,pron
w|ㅇㅒㄹ|ㅇㅒ||n,pron
w|ㄱㅒㄹ|ㄱㅒ||n,pron
w|ㅈㅒㄹ|ㅈㅒ||n,pron
w|ㄱㅓㄹ|ㄱㅓㅅ||n,pron
# subject
w|ㄴㅐㄱㅏ|ㄴㅏ||n,pron
w|ㄴㅔㄱㅏ|ㄴㅓ||n,pron
w|ㄴㅣㄱㅏ|ㄴㅓ||n,pron
w|ㅈㅔㄱㅏ|ㅈㅓ||n,pron
w|ㄴㅜㄱㅏ|ㄴㅜㄱㅜ||n,pron
w|ㅇㅣㄱㅔ|ㅇㅣㄱㅓㅅ||n,pron
w|ㄱㅡㄱㅔ|ㄱㅡㄱㅓㅅ||n,pron
w|ㅈㅓㄱㅔ|ㅈㅓㄱㅓㅅ||n,pron
w|ㅁㅜㅓㄱㅏ|ㅁㅜㅇㅓㅅ||n,pron
w|ㄱㅔ|ㄱㅓㅅ||n,pron
# possessive
w|ㄴㅐ|ㄴㅏ||n,pron
w|ㄴㅔ|ㄴㅓ||n,pron
w|ㅈㅔ|ㅈㅓ||n,pron
# particle
w|ㄴㅏㄴㅡㄴ|ㄴㅏ||n,pron
w|ㄴㅏㄹㅡㄹ|ㄴㅏ||n,pron
w|ㄴㅏㅇㅡㅣ|ㄴㅏ||n,pron
w|ㄴㅏㄷㅗ|ㄴㅏ||n,pron
w|ㄴㅏㅇㅔㄱㅔ|ㄴㅏ||n,pron
w|ㄴㅏㅎㅏㄴㅌㅔ|ㄴㅏ||n,pron
w|ㄴㅏㄹㅏㅇ|ㄴㅏ||n,pron
w|ㄴㅏㅇㅗㅏ|ㄴㅏ||n,pron
w|ㄴㅓㄴㅡㄴ|ㄴㅓ||n,pron
w|ㄴㅓㄹㅡㄹ|ㄴㅓ||n,pron
w|ㄴㅓㅇㅡㅣ|ㄴㅓ||n,pron
w|ㄴㅓㅇㅔㄱㅔ|ㄴㅓ||n,pron
w|ㄴㅓㅎㅏㄴㅌㅔ|ㄴㅓ||n,pron
w|ㄴㅓㄹㅏㅇ|ㄴㅓ||n,pron
w|ㅈㅓㄴㅡㄴ|ㅈㅓ||n,pron
w|ㅈㅓㄹㅡㄹ|ㅈㅓ||n,pron
w|ㅈㅓㄷㅗ|ㅈㅓ||n,pron
w|ㅈㅓㅎㅏㄴㅌㅔ|ㅈㅓ||n,pron
w|ㅇㅜㄹㅣㄴㅡㄴ|ㅇㅜㄹㅣ||n,pron
w|ㅇㅜㄹㅣㄱㅏ|ㅇㅜㄹㅣ||n,pron
w|ㅇㅜㄹㅣㄹㅡㄹ|ㅇㅜㄹㅣ||n,pron
w|ㅇㅜㄹㅣㅇㅡㅣ|ㅇㅜㄹㅣ||n,pron
w|ㅇㅜㄹㅣㅇㅔㄱㅔ|ㅇㅜㄹㅣ||n,pron
w|ㅇㅜㄹㅣㅎㅏㄴㅌㅔ|ㅇㅜㄹㅣ||n,pron
w|ㄱㅡㄴㅡㄴ|ㄱㅡ||n,pron
w|ㄱㅡㄱㅏ|ㄱㅡ||n,pron
w|ㄱㅡㄹㅡㄹ|ㄱㅡ||n,pron
w|ㄱㅡㅇㅡㅣ|ㄱㅡ||n,pron
w|ㄱㅡㅇㅔㄱㅔ|ㄱㅡ||n,pron
w|ㄱㅡㅁㅏㄴ|ㄱㅡ||n,pron
w|ㄱㅡㄴㅕㄴㅡㄴ|ㄱㅡㄴㅕ||n,pron
w|ㄱㅡㄴㅕㄱㅏ|ㄱㅡㄴㅕ||n,pron
w|ㄱㅡㄴㅕㄹㅡㄹ|ㄱㅡㄴㅕ||n,pron
w|ㄱㅡㄴㅕㅇㅡㅣ|ㄱㅡㄴㅕ||n,pron
w|ㄱㅡㄴㅕㅇㅔㄱㅔ|ㄱㅡㄴㅕ||n,pron
w|ㄷㅏㅇㅅㅣㄴㅇㅡㄴ|ㄷㅏㅇㅅㅣㄴ||n,pron
w|ㄷㅏㅇㅅㅣㄴㅇㅣ|ㄷㅏㅇㅅㅣㄴ||n,pron
w|ㄷㅏㅇㅅㅣㄴㅇㅡㄹ|ㄷㅏㅇㅅㅣㄴ||n,pron
w|ㄷㅏㅇㅅㅣㄴㅇㅡㅣ|ㄷㅏㅇㅅㅣㄴ||n,pron
w|ㄷㅏㅇㅅㅣㄴㅇㅔㄱㅔ|ㄷㅏㅇㅅㅣㄴ||n,pron
w|ㅇㅣㄱㅓㅅㅇㅡㄴ|ㅇㅣㄱㅓㅅ||n,pron
w|ㅇㅣㄱㅓㅅㅇㅡㄹ|ㅇㅣㄱㅓㅅ||n,pron
w|ㄱㅡㄱㅓㅅㅇㅡㄴ|ㄱㅡㄱㅓㅅ||n,pron
w|ㄱㅡㄱㅓㅅㅇㅡㄹ|ㄱㅡㄱㅓㅅ||n,pron
w|ㅁㅜㅇㅓㅅㅇㅣ|ㅁㅜㅇㅓㅅ||n,pron
w|ㅁㅜㅇㅓㅅㅇㅡㄹ|ㅁㅜㅇㅓㅅ||n,pron
w|ㄴㅜㄱㅜㄷㅗ|ㄴㅜㄱㅜ||n,pron
"""

    // Modern, spoken, quotative, copula, and auxiliary extensions (33 groups / 291 rules).
    private const val EXTENDED_RULES = """
# patch-doda
s|ㄷㅗㄷㅏ|ㄷㅏ||v,adj,ida|2
# patch-geoneul
s|ㄱㅓㄴㅡㄹ|ㄷㅏ||v,adj,ida|2
# patch-obsoseo
s|ㅇㅗㅂㅅㅗㅅㅓ|ㄷㅏ||v|2|{vowel}
s|ㅇㅡㅇㅗㅂㅅㅗㅅㅓ|ㄷㅏ||v|2|[\u3131-\u3138\u313A-\u314E]
s|ㅅㅗㅅㅓ|ㄷㅏ||v|2
s|ㅅㅗㅅㅓ|||eusi,euob|2
# patch-obnida
s|ㅇㅗㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㅇㅗㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
s|ㅅㅏㅇㅗㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
s|ㅇㅗㅂㄴㅏㅇㅣㄷㅏ|ㄷㅏ||v,adj|2|{vowel}
s|ㄴㅏㅇㅣㄷㅏ|ㄷㅏ||v,adj,ida|2
s|ㅅㅗㅇㅣㄷㅏ|ㄷㅏ||v,adj,ida|2
# patch-guryeo
s|ㄱㅜㄹㅕ|ㄷㅏ||v,adj,ida|2
# patch-nani-noni
s|ㄴㅏㄴㅣ|ㄷㅏ||v|2
s|ㄴㅏㄴㅣ|ㄹㄷㅏ||v|2|{vowel}
s|ㄴㅗㄴㅣ|ㄷㅏ||v|2
s|ㄴㅗㄴㅣ|ㄹㄷㅏ||v|2|{vowel}
# patch-geondae
s|ㄱㅓㄴㄷㅐ|ㄷㅏ||v|2
# patch-eulssony
s|ㄹㅆㅗㄴㅑ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㄹㅆㅗㄴㅑ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
# patch-eulmangjeong
s|ㄹㅁㅏㅇㅈㅓㅇ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㄹㅁㅏㅇㅈㅓㅇ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
s|ㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㄹㅈㅣㅇㅓㄴㅈㅓㅇ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
# patch-euljindae
s|ㄹㅈㅣㄴㄷㅐ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㄹㅈㅣㄴㄷㅐ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
# patch-eurikka
s|ㄹㅣㄲㅏ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㄹㅣㄲㅏ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
s|ㄹㅑ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㄹㅑ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
# patch-eumae
s|ㅁㅐ|ㄷㅏ||v,adj|2|{vowel}
s|ㅇㅡㅁㅐ|ㄷㅏ||v,adj|2|[\u3131-\u3138\u313A-\u314E]
s|ㄹㅡㅁㅐ|ㄷㄷㅏ||v|2|{vowel}
# patch-quotative-chaining
s|ㄷㅐㄷㅏ|ㄷㅏ|v,adj|v,adj,ida|2
s|ㄷㅐㄷㅏ||v,adj|p,f,eusi|2
s|ㄹㅐㄷㅏ|ㄷㅏ|v|v|2|{vowel}
s|ㅇㅡㄹㅐㄷㅏ|ㄷㅏ|v|v|2|[\u3131-\u3138\u313A-\u314E]
s|ㅈㅐㄷㅏ|ㄷㅏ|v|v|2
s|ㄴㅒㄷㅏ|ㄷㅏ|v,adj|v,adj,ida|2
s|ㄴㅒㄷㅏ||v,adj|p,f,eusi|2
s|ㄷㅓㄹㅐ|||p,f,eusi|2
s|ㄷㅓㄹㅐㅇㅛ|||p,f,eusi|2
s|ㄷㅓㄹㅐㄷㅏ||v,adj|p,f,eusi|2
s|ㄹㅏㄴㅔ|ㄷㅏ||v|2|{vowel}
s|ㅇㅡㄹㅏㄴㅔ|ㄷㅏ||v|2|[\u3131-\u3138\u313A-\u314E]
s|ㅈㅏㄷㅓㄹㅏ|ㄷㅏ||v|2
s|ㄷㅐㄷㅏ|ㄷㅏㄱㅗ|v,adj|chain|2
s|ㄷㅐㅇㅑ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄱㅓㄴㅏ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅡㄴㅈㅣ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅡㄴㄱㅏ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅓㄴㅣ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅓㄱㅜㄴㅇㅛ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅓㄱㅜㄴ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅓㄴㄷㅔ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄷㅓㄴ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㅁㅐ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄴㅣㅇㅛ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄱㅣㅂㅗㄷㅏㄴㅡㄴ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㅂㅅㅣㄱㅗ|ㄷㅏㄱㅗ||chain|2
s|ㅈㅏㄴㅣ|ㄷㅏ||v|2
s|ㄴㅑㄴㅣ|ㄷㅏ||v,adj,ida|2
s|ㄹㅏㄹㄲㅏ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㅂㄴㅣㄷㅏ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㅁㅕㄴㅅㅓ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㅁㅕㄴㅅㅓㅇㅛ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㄴㅣㄲㅏ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㄴㅛ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㄱㅣㅂㅗㄷㅏㄴㅡㄴ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㄷㅡㄴㅈㅣ|ㄹㅏㄱㅗ||chain|2
s|ㄹㅏㄱㅓㄴㅏ|ㄹㅏㄱㅗ||chain|2
# patch-unspaced-ji-motha
s|ㅈㅣㅁㅗㅅㅎㅏㄷㅏ|ㄷㅏ|v,adj|v,adj,ida|2
# patch-unspaced-ji-anh
s|ㅈㅣㅇㅏㄴㅎㄷㅏ|ㄷㅏ|v,adj|v,adj,ida|2
# patch-unspaced-ji-mal
s|ㅈㅣㅁㅏㄹㄷㅏ|ㄷㅏ|v|v|2
s|ㅈㅣㅁㅏ|ㄷㅏ||v|2
s|ㅈㅣㅁㅏㅇㅛ|ㄷㅏ||v|2
# patch-unspaced-aeo-aux
s|ㅂㅗㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅂㅗㅇㅣㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅂㅓㄹㅣㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄴㅗㅎㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅈㅜㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄷㅡㄹㅣㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄷㅜㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄷㅐㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅊㅣㅇㅜㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄴㅐㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄴㅐㄹㅣㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅁㅓㄱㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄱㅏㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅇㅗㄷㅏ||v|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㅇㅣㅆㄷㅏ||v,adj|chain|2|[ㅏㅓㅐㅔㅕ]
s|ㄷㅗㅣㄷㅏ||v|chain|3|[ㅑ]
s|ㅎㅏㄷㅏ||v|chain|3|[ㅑ]
# patch-unspaced-go-ge-aux
s|ㄱㅗㅅㅣㅍㄷㅏ|ㄷㅏ|adj,v|v|2
s|ㄱㅗㅇㅣㅆㄷㅏ|ㄷㅏ|v,adj|v|2
s|ㄱㅗㄱㅖㅅㅣㄷㅏ|ㄷㅏ|v,adj|v|2
s|ㄱㅗㄴㅏㄷㅏ|ㄷㅏ|v|v|2
s|ㄱㅗㅁㅏㄹㄷㅏ|ㄷㅏ|v|v|2
s|ㄱㅗㄴㅎㅏㄷㅏ|ㄷㅏ|v|v|2
s|ㄱㅔㄷㅗㅣㄷㅏ|ㄷㅏ|v|v,adj|2
s|ㄱㅔㅎㅏㄷㅏ|ㄷㅏ|v|v,adj|2
s|ㄱㅗㅍㅡㄷㅏ|ㄷㅏ|adj,v|v|2
s|ㄱㅣㄴㅎㅏㄷㅏ|ㄷㅏ|v|v,adj,ida|2
s|ㄱㅣㄷㅗㅎㅏㄷㅏ|ㄷㅏ|v|v,adj,ida|2
# patch-spaced-go-sipda
s|ㄱㅗ ㅅㅣㅍㄷㅏ|ㄷㅏ|adj,v|v|2
s|ㄱㅜ ㅅㅣㅍㄷㅏ|ㄷㅏ|adj,v|v|2
# patch-unspaced-adnominal-aux
s|ㅌㅔㄷㅏ||v,adj,ida|chain|2|[ㄹ]
s|ㅅㅜㅇㅣㅆㄷㅏ||v,adj|chain|2|[ㄹ]
s|ㅅㅜㅇㅓㅂㅅㄷㅏ||v,adj|chain|2|[ㄹ]
s|ㅅㅜㅂㅏㄲㅇㅔ|||chain|2|[ㄹ]
s|ㅈㅜㄹㅇㅏㄹㄷㅏ||v|chain|2|[ㄹㄴ]
s|ㅈㅜㄹㅁㅗㄹㅡㄷㅏ||v|chain|2|[ㄹㄴ]
s|ㅈㅜㄹㅇㅣㅇㅑ|||chain|2|[ㄹ]
s|ㄱㅓㅅㄱㅏㅌㄷㅏ||v,adj|chain|2|[ㄹㄴ]
s|ㄱㅓㄱㅏㅌㄷㅏ||v,adj|chain|2|[ㄹㄴ]
s|ㅃㅓㄴㅎㅏㄷㅏ||v|chain|2|[ㄹ]
s|ㅁㅏㄴㅎㅏㄷㅏ||v,adj|chain|2|[ㄹ]
s|ㅊㅓㄱㅎㅏㄷㅏ||v|chain|2|[ㄴㄹ]
s|ㅊㅔㅎㅏㄷㅏ||v|chain|2|[ㄴㄹ]
s|ㅈㅣㄷㅗ|||chain|2|[ㄹ]
s|ㄷㅡㅅ|||chain|2|[ㄹㄴ]
# patch-intent-connectives
s|ㄹㅕㄷㅏㄱㅏ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅡㄴ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄷㅓㄴ|ㄹㅕㄱㅗ||chain|2
s|ㄹㄹㅕㄴㅏ|ㄹㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄱㅓㄷㅡㄴ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅡㄴㄷㅔ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅣㄲㅏ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅣ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅡㄴㅈㅣ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㅁ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㅁㅜㄴㅏ|ㄹㅕㄱㅗ||chain|2
# patch-unspaced-eul-geoya
s|ㄱㅓㅇㅑ|||chain|2|[ㄹㄴ]
s|ㄱㅓㅇㅖㅇㅛ|||chain|2|[ㄹㄴ]
s|ㄱㅓㄷㅏ|||chain|2|[ㄹㄴ]
s|ㄲㅓㅇㅑ|||chain|2|[ㄹㄴ]
s|ㄲㅓㅇㅖㅇㅛ|||chain|2|[ㄹㄴ]
s|ㄲㅓㄷㅏ|||chain|2|[ㄹㄴ]
s|ㄲㅔ|||chain|2|[ㄹ]
s|ㄲㅔㅇㅛ|||chain|2|[ㄹ]
# patch-verb-delimiters
s|ㅈㅣㄹ|ㄷㅏ||v,adj,ida|2
s|ㅈㅣㄴ|ㄷㅏ||v,adj,ida|2
s|ㅈㅣㄷㅗ|ㄷㅏ||v,adj,ida|2
s|ㄱㅣㅁㅏㄴ|ㄷㅏ||v,adj,ida|2
s|ㄱㅣㄴ|ㄷㅏ||v,adj,ida|2
s|ㄱㅣㄹ|ㄷㅏ||v,adj,ida|2
s|ㄱㅗㅁㅏㄴ|ㄷㅏ||v,adj,ida|2
s|ㅇㅏㅁㅏㄴ|ㄷㅏ||v,adj,ida|2||[ㅏㅓㅕㅡ]
s|ㅇㅓㅁㅏㄴ|ㄷㅏ||v,adj,ida|2||[ㅏㅓㅕㅡ]
s|ㅎㅐㅁㅏㄴ|ㅎㅏㄷㅏ||v,adj,ida
# patch-noun-copula
s|ㅇㅣㄷㅏ||ida,particle,v,adj|n|2
s|ㅇㅑ|||n|2|{vowel}
s|ㅇㅣㅇㅑ|||n|2|{consonant}
s|ㅇㅖㅇㅛ|||n|2|{vowel}
s|ㅇㅔㅇㅛ|||n|2|{vowel}
s|ㅇㅣㅇㅔㅇㅛ|||n|2|{consonant}
s|ㅇㅣㅇㅖㅇㅛ|||n|2|{consonant}
s|ㄹㅏㄷㅗ|||n|2|{vowel}
s|ㅇㅣㄹㅏㄷㅗ|||n|2|{consonant}
s|ㄹㅏㄱㅗ|||n|2|{vowel}
s|ㅇㅣㄹㅏㄱㅗ|||n|2|{consonant}
s|ㄹㅏㅁㅕㄴ|||n|2|{vowel}
s|ㅇㅣㄹㅏㅁㅕㄴ|||n|2|{consonant}
s|ㄹㅏㅅㅓ|||n|2|{vowel}
s|ㅇㅣㄹㅏㅅㅓ|||n|2|{consonant}
s|ㄹㅏㄴㅣ|||n|2|{vowel}
s|ㅇㅣㄹㅏㄴㅣ|||n|2|{consonant}
s|ㄴㄷㅔ|||n|2|{vowel}
s|ㅇㅣㄴㄷㅔ|||n|2|{consonant}
s|ㅈㅏㄴㅎㅇㅏ|||n|2|{vowel}
s|ㅈㅏㄴㅎㅇㅏㅇㅛ|||n|2|{vowel}
s|ㄱㅓㄷㅡㄴ|||n|2|{vowel}
s|ㄱㅓㄷㅡㄴㅇㅛ|||n|2|{vowel}
s|ㄹㅐ|||n|2|{vowel}
s|ㄹㅐㅇㅛ|||n|2|{vowel}
s|ㄹㄲㅏ|||n|2|{vowel}
s|ㅈㅣ|||n|2|{vowel}
s|ㅈㅛ|||n|2|{vowel}
s|ㅇㅣㅂㄴㅣㄷㅏ|||n|2|{consonant}
s|ㅇㅣㅂㄴㅣㄷㅏㅁㅏㄴ|||n|2|{consonant}
s|ㄹㅏㄴㅡㄴ|||n|4|{vowel}
s|ㅇㅣㄹㅏㄴㅡㄴ|||n|2|{consonant}
s|ㄹㅏㄴ|||n|4|{vowel}
s|ㅇㅣㄹㅏㄴ|||n|2|{consonant}
# patch-noun-derivational
s|ㄷㅏㅂㄷㅏ||adj|n|2
s|ㅅㅡㄹㅓㅂㄷㅏ||adj|n|2
s|ㄹㅗㅂㄷㅏ||adj|n|2
s|ㅅㅡㄹㅓㄴ|||n|2
# patch-colloquial-variants
s|ㄷㅗㅣㅆㄷㅏ|ㄷㅗㅣㄷㅏ|v,adj|v
s|ㄷㅗㅣㅇㅛ|ㄷㅗㅣㄷㅏ||v
w|ㅅㅜㄴ|ㅅㅜ||n
w|ㅅㅜㄹ|ㅅㅜ||n
w|ㄸㅐㄴ|ㄸㅐ||n
w|ㄸㅐㄹ|ㄸㅐ||n
w|ㄷㅔㄴ|ㄷㅔ||n
w|ㄷㅔㄹ|ㄷㅔ||n
w|ㄴㅜㄱㅜㄹ|ㄴㅜㄱㅜ||pron
w|ㄴㅜㄱㅜㄴ|ㄴㅜㄱㅜ||pron
w|ㅇㅓㄷㅣㄹ|ㅇㅓㄷㅣ||pron
w|ㅇㅓㄷㅣㄴ|ㅇㅓㄷㅣ||pron
w|ㅇㅏㅂㅓㅈㅣㄴ|ㅇㅏㅂㅓㅈㅣ||n
w|ㅇㅓㅁㅁㅏㄴ|ㅇㅓㅁㅁㅏ||n
w|ㅇㅏㅃㅏㄴ|ㅇㅏㅃㅏ||n
w|ㅇㅣㅇㅑㄱㅣㄴ|ㅇㅣㅇㅑㄱㅣ||n
w|ㅈㅓㄴㅅㅣㅎㅗㅣㄴ|ㅈㅓㄴㅅㅣㅎㅗㅣ||n
w|ㅈㅓㄴㅅㅣㅎㅗㅣㄹ|ㅈㅓㄴㅅㅣㅎㅗㅣ||n
# patch-anida-variants
w|ㅇㅏㄴㅖㅇㅛ|ㅇㅏㄴㅣㄷㅏ||adj
w|ㅇㅏㄴㅕㅇㅛ|ㅇㅏㄴㅣㄷㅏ||adj
w|ㅇㅏㄴㅣㅇㅖㅇㅛ|ㅇㅏㄴㅣㄷㅏ||adj
w|ㅇㅏㄴㅣㅇㅕㅆㄷㅏ|ㅇㅏㄴㅣㄷㅏ||adj
w|ㅇㅏㄴㅑ|ㅇㅏㄴㅣㄷㅏ||adj
# patch-copula-formal
w|ㅇㅣㅂㄴㅣㄷㅏㅁㅏㄴ|ㅇㅣㄷㅏ||v,ida,particle
w|ㅇㅣㅂㄴㅣㄷㅏ|ㅇㅣㄷㅏ||v,ida,particle
w|ㅇㅣㅇㅔㅇㅛ|ㅇㅣㄷㅏ||v,ida,particle
w|ㅇㅖㅇㅛ|ㅇㅣㄷㅏ||v,ida,particle
w|ㅇㅣㄹㅏㅅㅓ|ㅇㅣㄷㅏ||v,ida,particle
w|ㅇㅣㅇㅑ|ㅇㅣㄷㅏ||v,ida,particle
w|ㅇㅣㄹㅏㅁㅕㄴ|ㅇㅣㄷㅏ||v,ida,particle
# patch-doe-consonant
s|ㄷㅗㅣ|ㄷㅏ||v,adj,ida|2|[\u3131-\u3133\u3135-\u314E]
s|ㄷㅗㅣ|||p,f|2|[\u3131-\u3133\u3135-\u314E]
# patch-ha-contractions
s|ㅈㅣ|ㅎㅏㄷㅏ||v,adj|4|[ㄱㅂㅅ]
s|ㅈㅣㄷㅗ|ㅎㅏㄷㅏ||v,adj|4|[ㄱㅂㅅ]
s|ㄱㅓㄴㄷㅐ|ㅎㅏㄷㅏ||v,adj|4|[ㄱㅂㅅ]
s|ㅊㅣ|ㅎㅏㄷㅏ||v,adj|4|[ㄴㄹㅁㅇㅏ-ㅣ]
w|ㅎㅡㄴㅊㅣ|ㅎㅡㄴㅎㅏㄷㅏ||adj
w|ㅍㅕㄴㅊㅣ|ㅍㅕㄴㅎㅏㄷㅏ||adj
s|ㅋㅔ|ㅎㅏㄷㅏ||v,adj|4
# patch-spoken-extra
s|ㄴㅡㄴㅒ|ㄷㅏ||v|2
s|ㅇㅡㄴㅒ|ㄷㅏ||adj|2|[\u3131-\u3138\u313A-\u314E]
s|ㅈㅏㄴㅎㄴㅣ|ㄷㅏ||v,adj,ida|2
s|ㅈㅏㄴㅎㄴㅣ|||p,f,eusi|2
s|ㄷㅔ|ㄷㅏ||v,adj,ida|2
s|ㄷㅔ|||p,f,eusi|2
s|ㅅㅓㄴ|ㅅㅓ||chain|3
s|ㄹㅕㄱㅜ|ㄹㅕㄱㅗ||chain|2
s|ㄷㅓㄹㅏㄱㅜ|ㄷㅓㄹㅏㄱㅗ||chain|2
s|ㄷㅓㄹㅏㄱㅜㅇㅛ|ㄷㅓㄹㅏㄱㅗㅇㅛ||chain|2
s|ㄷㅏㄱㅜ|ㄷㅏㄱㅗ||chain|2
s|ㄷㅏㄱㅜㅇㅛ|ㄷㅏㄱㅗㅇㅛ||chain|2
s|ㄱㅜㅅㅣㅍㄷㅏ|ㄱㅗㅅㅣㅍㄷㅏ|adj,v|v|2
s|ㅇㅡㅂㄴㅣㄷㅏ|ㄷㅏ||v,adj,ida|2|[\u3131-\u3138\u313A-\u314E]
s|ㅇㅡㅂㄴㅣㄷㅏ|||p,f|2|[\u3131-\u3138\u313A-\u314E]
s|ㅅㅛ|ㅅㅣㄷㅏ||v,adj,ida|2|{vowel}
s|ㅅㅛ|ㄷㅏ||v,adj,ida|2|{vowel}
# patch-written-connectives
s|ㄱㅓㄴㅁㅏㄴㅡㄴ|ㄷㅏ||v,adj,ida|2
s|ㄱㅓㄴㅁㅏㄴㅡㄴ|||p,f,eusi|2
s|ㄷㅓㄴㅂㅏ|ㄷㅏ||v,adj,ida|2
s|ㄷㅓㄴㅂㅏ|||p,f,eusi|2
s|ㄷㅡㄹ|||chain|2|[ㄴ]
s|ㅁㅏㄴㅋㅡㅁ|||chain|3|[ㅣ]
s|ㅁㅏㄴㅊㅣ|||chain|3|[ㅣ]
s|ㅃㅜㄴㄷㅓㄹㅓ|||chain|2|[ㄹ]
s|ㅅㅔㄹㅏ|||chain|2|[ㄹ]
s|ㅂㅏㄲㅇㅔ|||chain|2|[ㄹ]
s|ㅈㅡㄱ|||chain|2|[ㄴ]
s|ㅈㅡㄱㅅㅡㄴ|||chain|2|[ㄴ]
s|ㄴㅏㅁㅏ|ㄴㅏ||chain|2
s|ㄹㅕㄴㅁㅏㄴ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅁㅏㄴㅡㄴ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㅣㅇㅗㅏ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㄴㄷㅏ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㅇㅑ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅕㅅㄷㅏ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅣㅁㅏㄴㅊㅣ|ㄹㅕㄱㅗ||chain|2
s|ㄹㅏㄴㅡㄴㅣ|ㄹㅏㄱㅗ||chain|2
s|ㅂㄷㅣㄷㅏ|ㅂㄴㅣㄷㅏ||chain|2|{vowel}
s|ㅅㅡㅂㄷㅣㄷㅏ|ㅅㅡㅂㄴㅣㄷㅏ||chain|2|[\u3131-\u3138\u313A-\u314E]
s|ㅂㄷㅣㄲㅏ|ㅂㄴㅣㄷㅏ||chain|2|{vowel}
s|ㅅㅡㅂㄷㅣㄲㅏ|ㅅㅡㅂㄴㅣㄷㅏ||chain|2|[\u3131-\u3138\u313A-\u314E]
s|ㅅㅔ|||chain|2|[ㄹ]
s|ㄲㅗ|||chain|2|[ㄹ]
# patch-connective-stacking
s|ㄷㅔㄷㅗ|ㄷㅔ||chain|3|[ㄴ]
s|ㅁㅕㄴㅅㅓㄷㅗ|ㅁㅕㄴㅅㅓ||chain|2
s|ㅁㅕㄴㅅㅓㅂㅜㅌㅓ|ㅁㅕㄴㅅㅓ||chain|2
s|ㄱㅗㅅㅓㅇㅑ|ㄱㅗ||chain|2
s|ㄱㅣㄴㅡㄴ|ㄱㅣ||chain|2
s|ㄱㅣㄴㅡㄴㅇㅛ|ㄱㅣ||chain|2
s|ㄱㅣㄴㅇㅛ|ㄱㅣ||chain|2
s|ㄴㅣㄷㅏㅁㅏㄴ|ㄴㅣㄷㅏ||chain|3
s|ㅈㅣㅇㅛ|ㅈㅣ||chain|3|[ㄴ]
s|ㅈㅣㄹㅏ|ㅈㅣ||chain|3|[ㄴ]
s|ㅈㅣㄹㅏㅅㅓ|ㅈㅣ||chain|3|[ㄴ]
s|ㄷㅓㄴㄱㅏㅇㅛ|ㄷㅓㄴ||chain|2
s|ㄷㅓㄴㅑ|ㄷㅓㄴ||chain|2
s|ㅅㅓㅇㅣㄴㅈㅣ|ㅅㅓ||chain|3
s|ㄱㅜㅁㅓㄴㅇㅛ|ㄱㅜㅁㅓㄴ||chain|2
s|ㄱㅜㅁㅏㄴ|ㄱㅜㅁㅓㄴ||chain|2
s|ㄱㅜㅁㅏㄴㅇㅛ|ㄱㅜㅁㅓㄴ||chain|2
s|ㄷㅏㅁㅏㄷㅏ|ㄷㅏ||v,adj|2
s|ㄴㅗㄹㅏㅁㅕㄴ|ㄷㅏ||v|2
s|ㄴㅡㄹㅏㅁㅕㄴ|ㄷㅏ||v|2
"""
}
