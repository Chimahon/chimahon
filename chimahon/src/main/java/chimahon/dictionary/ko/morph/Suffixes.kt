package chimahon.dictionary.ko.morph

// How to edit: GrammarLine.kt.
//
// Suffixes that make new words from nouns (파생 접미사). A derived reading is offered only when no dictionary has the
// whole word, and ranks below every headword. It conjugates as its shape usually does: 공주다워요 like other ㅂ stems.
// Unproductive ones (-롭다) are left out: 자유롭다 comes only from the dictionary.
internal val suffixes = listOf(
    Suffix("-하다", "do / be (… 하다)", makes = VERBS + ADJECTIVES),
    Suffix("-되다", "be done; become", makes = VERBS),
    Suffix("-시키다", "make (someone) do", makes = VERBS, expects = "하다"),
    Suffix("-답다", "befitting; like a true …", makes = ADJECTIVES),
    Suffix("-스럽다", "having the air of; -ish", makes = ADJECTIVES),
    Suffix("-껏", "to the full extent of", makes = ADVERBS),
    Suffix("-받다", "receive; be …-ed (관심받다)", makes = VERBS),
    Suffix("-당하다", "suffer; be …-ed (고문당하다)", makes = VERBS),
    Suffix("-만하다", "as big as; as … as: 주먹만한", makes = ADJECTIVES),
    Suffix("-드리다", "do, offer (humble -하다: 부탁드리다)", makes = VERBS),

    // Still a noun, so particles follow: 번씩이나, 원짜리가
    Suffix("-님", "(honorific: 선생님)", makes = NOUNS),
    Suffix("-쯤", "about; around", makes = NOUNS),
    Suffix("-씩", "each; apiece", makes = NOUNS),
    Suffix("-짜리", "worth; costing; aged", makes = NOUNS),
    Suffix("-째", "-th; for (a period): 사흘째; … and all: 병째", makes = NOUNS),
    Suffix("-끼리", "among (themselves)", makes = NOUNS),
    Suffix("-네", "…'s family, home, or people: 철수네", makes = NOUNS),
    Suffix("-이", "(added to a given name: 유진이가)", makes = NOUNS, onlyAfterConsonant = true, takesCopula = false),
    Suffix("-여", "a little over (a number): 십여", makes = NOUNS, takesCopula = false),
    Suffix("-가량", "about: 한 시간가량", makes = NOUNS),
    Suffix("-당", "per: 한 사람당", makes = NOUNS),
    Suffix("-간", "for (a period): 이틀간", makes = NOUNS),
    Suffix("-행", "bound for: 서울행", makes = NOUNS),
    Suffix("-어치", "worth (an amount): 만 원어치", makes = NOUNS),
    Suffix("-경", "around (a time): 세 시경", makes = NOUNS),
    Suffix("-용", "for (a use): 선물용", makes = NOUNS),
    Suffix("-상", "in terms of; for reasons of: 설정상", makes = NOUNS),
    Suffix("-적", "-ic, -al: 소설적", makes = NOUNS),
)
