package chimahon.dictionary.ko.morph

// How to edit: GrammarLine.kt.
//
// Set phrases that start with a particle, on a noun: 학교에 대해, 너를 위해. They end in a predicate, in (이)다, or in a fixed word.
internal val phrases = listOf(
    Phrase("에 대하다", "about; toward (대해서, 대한)"),
    Phrase("에 관하다", "about; concerning"),
    Phrase("에 의하다", "by; because of; (의하면) according to"),
    Phrase("에 따르다", "according to; depending on"),
    Phrase("에 비하다", "compared with"),
    Phrase("에 반하다", "contrary to; (반해) whereas"),
    Phrase("에 한하다", "be limited to; only for"),
    Phrase("에 앞서다", "before; ahead of", otherForms = setOf("에 앞서")),
    Phrase("에 불과하다", "be no more than", otherForms = setOf("에 지나지 않다")),
    Phrase("에도 불구하고", "in spite of"),
    Phrase("에 있어서", "in; as for (formal)", otherForms = setOf("에 있어", "에게 있어서", "에게 있어")),
    Phrase("(으)로 인하다", "because of; due to", otherForms = setOf("(으)로 말미암다")),
    Phrase("(으)로 하여금", "making, letting (someone do)"),
    Phrase("을/를 위하다", "for (the sake of)"),
    Phrase("을/를 통하다", "through; by way of"),
    Phrase("을/를 향하다", "toward; facing"),
    Phrase("을/를 비롯하다", "including; starting with"),
    Phrase("을/를 막론하고", "regardless of"),
    Phrase("을/를 가지고", "with; using; about"),
    Phrase("을/를 두고", "about; over; leaving … behind"),
    Phrase("와/과 함께", "together with", vowelFirst = true),
    Phrase("와/과 달리", "unlike", vowelFirst = true),
    Phrase("와/과 마찬가지로", "just like", vowelFirst = true),
    Phrase("와/과 같다", "be the same as; be like", vowelFirst = true),
    Phrase("은/는 물론(이)다", "of course; not to mention"),
    Phrase("은/는 물론", "not only …, but"),
    Phrase("은/는 고사하고", "let alone; far from", otherForms = setOf("은/는 둘째 치고")),
    Phrase("만 못하다", "not as good as"),
    Phrase("만 해도", "just (to take one example); as recently as"),
    Phrase("(이)나 다름없다", "be as good as; be no different from"),
)
