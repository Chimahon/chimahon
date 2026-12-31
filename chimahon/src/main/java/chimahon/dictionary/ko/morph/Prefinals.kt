@file:Suppress("ktlint:standard:property-naming")

package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Register.ARCHAIC

// How to edit: GrammarLine.kt.
//
// Pre-final endings (선어말 어미). They stack in increasing order (시 < 었 < 겠 < 옵/오 < 리 < 더), each at most once.
// A new one needs a name below too, for other endings to use: notAfter = setOf(었, 겠).
internal val prefinals = listOf(
    Prefinal("-(으)시-", "honorific (the subject is respected)", order = 1),
    Prefinal("-았/었/였-", "past; (늙었다, 닮았다) is … now", order = 2),
    Prefinal("-았었/었었/였었-", "past perfect; had …, but no longer", order = 2, countsAs = 었),
    Prefinal("-겠-", "will; must be (conjecture); intention", order = 3),
    Prefinal("-(으)리-", "will (literary)", order = 5, register = ARCHAIC),
    Prefinal("-(으)옵-", "humble (old-fashioned)", order = 4),
    Prefinal("-사옵-", "humble (old-fashioned)", order = 4, onlyAfterConsonant = true),
    Prefinal("-삽-", "humble (old-fashioned)", order = 4, onlyAfterConsonant = true),
    Prefinal("-(으)오-", "humble (old-fashioned; notices: 바라오니)", order = 4),
    Prefinal("-사오-", "humble (old-fashioned; notices: 있사오니)", order = 4, onlyAfterConsonant = true),
    Prefinal("-(으)옵시-", "honorific and humble (prayers: 하옵시고)", order = 4, countsAs = 시),
    Prefinal("-더-", "retrospective: I saw / found that …", order = 6, misspellings = setOf("-드-")),
    Prefinal("-더랬-", "had …; used to … (looking back)", order = 6, countsAs = 었),
    Prefinal("-러-", "(it) was … (literary -더- after 이다: 꿈이런가)", order = 6, onlyAfter = setOf(이다, 아니다, 리), countsAs = 더, register = ARCHAIC),
)

// What onlyAfter, notAfter, alsoAfter and colloquialAfter can name. Another verb or adjective is added here first.
internal const val STEM = "stem" // nothing between the stem and the ending: 먹 + 자
internal const val 시 = "시"
internal const val 었 = "었"
internal const val 었었 = "었었"
internal const val 겠 = "겠"
internal const val 리 = "리"
internal const val 옵 = "옵"
internal const val 오 = "오"
internal const val 사오 = "사오"
internal const val 사옵 = "사옵"
internal const val 삽 = "삽"
internal const val 더 = "더"
internal const val 이다 = "이다"
internal const val 아니다 = "아니다"
internal const val 있다 = "있다"
internal const val 없다 = "없다"
internal const val 오다 = "오다"
internal const val 같다 = "같다"

internal val COPULA = setOf(이다, 아니다)
