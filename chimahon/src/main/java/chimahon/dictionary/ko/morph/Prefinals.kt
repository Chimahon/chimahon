@file:Suppress("ktlint:standard:property-naming")

package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Register.ARCHAIC

// How to edit: GrammarLine.kt.
//
// Pre-final endings (선어말 어미). They stack in increasing order (시 < 었 < 겠/리 < 옵 < 더), each at most once.
// A new one needs a name below too, for other endings to use: notAfter = setOf(었, 겠).
internal val prefinals = listOf(
    Prefinal("-(으)시-", "honorific (the subject is respected)", order = 1),
    Prefinal("-았/었/였-", "past", order = 2),
    Prefinal("-았었/었었/였었-", "past perfect; had …, but no longer", order = 2, countsAs = 었),
    Prefinal("-겠-", "will; must be (conjecture); intention", order = 3),
    Prefinal("-(으)리-", "will (literary)", order = 3, register = ARCHAIC),
    Prefinal("-(으)옵-", "humble (archaic)", order = 4, register = ARCHAIC),
    Prefinal("-사옵-", "humble (archaic)", order = 4, onlyAfterConsonant = true, register = ARCHAIC),
    Prefinal("-삽-", "humble (archaic)", order = 4, onlyAfterConsonant = true, register = ARCHAIC),
    Prefinal("-더-", "retrospective: I saw / found that …", order = 5),
)

// What onlyAfter, notAfter, alsoAfter and colloquialAfter can name. Another verb or adjective is added here first.
internal const val STEM = "stem" // nothing between the stem and the ending: 먹 + 자
internal const val 시 = "시"
internal const val 었 = "었"
internal const val 었었 = "었었"
internal const val 겠 = "겠"
internal const val 리 = "리"
internal const val 옵 = "옵"
internal const val 사옵 = "사옵"
internal const val 삽 = "삽"
internal const val 더 = "더"
internal const val 이다 = "이다"
internal const val 아니다 = "아니다"
internal const val 있다 = "있다"
internal const val 없다 = "없다"
internal const val 오다 = "오다"

internal val COPULA = setOf(이다, 아니다)
