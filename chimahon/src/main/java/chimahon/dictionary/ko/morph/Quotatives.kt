package chimahon.dictionary.ko.morph

// How to edit: GrammarLine.kt.
//
// Indirect quotation. 고 may drop (간다 하지), and 하 may then fuse into the syllable before it (간다고 해도 → 간대도,
// 가려고 한다 → 가련다). The breakdown always shows the full construction.
// They follow anything unless they say otherwise. -(으)려고 하다 quotes nothing, but contracts the same way.
internal val quotatives = listOf(
    Quotative("-(ㄴ/는)다고 하다", "says that …", notAfter = setOf(이다, 아니다, 더, 리)),
    Quotative("-라고 하다", "says that (it is) …; is called …", onlyAfter = setOf(이다, 아니다, 리)),
    Quotative("-노라고 하다", "declares that (I) …", usedWith = VERBS, notAfter = setOf(더, 리)),
    Quotative("-더라고 하다", "says (they saw) that …", onlyAfter = setOf(STEM, 시, 었, 겠)),
    Quotative("-(느/으)냐고 하다", "asks whether …"),
    Quotative("-냐고 하다", "asks whether …"),
    Quotative("-(으)라고 하다", "tells (someone) to …", onlyAfter = setOf(STEM, 시), notAfter = COPULA),
    Quotative("-(으)십사고 하다", "asks (someone respected) to please …", onlyAfter = setOf(STEM)),
    Quotative("-자고 하다", "suggests …ing", usedWith = VERBS, onlyAfter = setOf(STEM)),
    Quotative("-(으)마고 하다", "promises to …", usedWith = VERBS, onlyAfter = setOf(STEM)),
    Quotative("-(으)려고 하다", "intends to; is about to", usedWith = VERBS, onlyAfter = setOf(STEM, 시), colloquialForms = setOf("-(으)ㄹ려고 하다", "-(으)ㄹ라고 하다")),

    // After a whole quoted sentence
    QuoteMarker("(이)라고", "(quoting) …, says / said"),
    QuoteMarker("하고", "(quoting, with a sound or the exact words)"),
    QuoteMarker("(이)라며", "saying, “…”; (at the end) I hear (it is) …, right?"),
)
