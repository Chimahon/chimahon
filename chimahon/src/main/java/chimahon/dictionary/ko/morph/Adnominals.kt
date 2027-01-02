package chimahon.dictionary.ko.morph

// How to edit: GrammarLine.kt.
//
// Adnominal endings (관형사형 어미) make a predicate modify the next noun; nominalizers (명사형 어미) make it a noun,
// which takes particles.
internal val adnominals = listOf(
    Adnominal("-는", "(that) is …ing; (that) …s", usedWith = VERBS + EXIST, notAfter = setOf(더), colloquialAfter = setOf(었)),
    Adnominal("-(으)ㄴ", "(verbs) that …ed; (adjectives) that is …", notAfter = setOf(었, 겠, 더)),
    Adnominal("-(으)ㄹ", "(that) will …; to …"),
    Adnominal("-던", "(that) used to / was …ing"),

    Nominalizer("-기", "…ing (nominalizer)"),
    Nominalizer("-(으)ㅁ", "…ing; the fact of; (at the end of a note) …"),
)
