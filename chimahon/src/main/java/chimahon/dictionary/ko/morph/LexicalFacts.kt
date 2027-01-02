package chimahon.dictionary.ko.morph

// The few facts about words that no sound rule predicts and no dictionary field marks. Every list is closed, and each
// word in it has a test. Most irregular verbs are not here: every class a stem's shape allows is tried, the usual one
// first. `*곱다` is 곱다 and every word that ends in it.
internal val lexicalFacts = LexicalFacts(
    // Their final 시 is the honorific -(으)시-, so 시 + 어요 may become 세요 (계세요, 주무세요); 마시다 gives only 마셔요.
    // Every 시다 verb glossed as the 높임말 of another word is here, but for 모시다 (모세요 is wrong) and 자시다 (regular).
    honSi = setOf("계시다", "주무시다", "잡수시다", "곕시다", "드시다", "편찮으시다", "돌아가시다"),

    // They take the verb forms of -는, -(는)군, -(으)ㄴ/는데 (있는, 없는데) though dictionaries often class them as
    // adjectives. Compounds do too: 재미있다, 맛없다.
    exist = setOf("있다", "없다"),

    // They take the endings in Copula.kt.
    copula = COPULA,

    // No 갖어, 머물어, 서둘어: short for 가지다, 머무르다, 서두르다, 서투르다.
    defective = setOf("갖다", "머물다", "서둘다", "서툴다"),

    // A listed word conjugates only in its class: 도와, never 돕아; 그러면, never 그렇으면.
    classes = mapOf(
        // ㅂ becomes 오 before 아 (도와, 고와, 곱디고와). Every other ㅂ stem takes 우.
        StemClass.B_O to listOf("*돕다", "*곱다"),
        // 놓아 / 놔, 놓았다 / 놨다 (내놔, 털어놨다). Its stem 노- before ㄴ and (으) endings (논다, 노는, 노니) is
        // colloquial; never 노고, 노자. No other ㅎ stem in ㅗ changes: 좋아, not 좌.
        StemClass.NOH to listOf("*놓다"),
        // 이러 + 어 → 이래 (이래서, 그랬다, 어째서). Other stems in ㅓ keep it: 건너다 → 건너.
        StemClass.IREO to listOf("*이러다", "*그러다", "*저러다", "*어쩌다"),
        // ㅎ + 어 → ㅐ (이래, 어때), where other ㅎ stems in ㅓ take ㅔ (누레). Whole words only: 둥그렇다 ends in
        // 그렇다 but takes 둥그레.
        StemClass.H_AE to listOf("이렇다", "그렇다", "저렇다", "요렇다", "고렇다", "조렇다", "어떻다", "아무렇다"),
    ),

    // Words listed above with a regular homonym: 곱다 "numb" (곱아).
    alsoRegular = setOf("곱다"),

    // Standard stems in ㄹ르 or ㄹ라. Any other comes after the 르 verb it respells, if the dictionary has that verb
    // (불르다, 부르다).
    doubledReu = setOf("들르다", "놀라다"),

    // Nouns that a verb with an ending is also spelled like. With only particles after it, the noun comes first:
    // 그는 is 그 + 는, not 그느다.
    beforeParticles = setOf("나", "너", "저", "우리", "누구", "그", "이", "여기", "저기", "때", "데", "것", "거", "이거", "그거", "저거", "요거", "고거", "조거", "아무거"),

    // Nouns ending in one of these may take ㄹ or ㄴ for 를 or 는 before a set phrase: 이걸 가지고, 날 위해. No others,
    // because 말 가지고 is 말, not 마 + ㄹ.
    contractedBeforePhrases = setOf("거", "뭐", "무어", "나", "너", "누구"),

    // Words that a verb's -아/어/여 form is spelled like. Alone in the word, they come first: 세 가지 is not 세다, and
    // 뭐 하는 is not 무다. Left out are words as often the verb: 나 (화가 나 있다), 내, 해, 서, 차.
    standAlone = setOf("너", "저", "제", "네", "세", "왜", "뭐", "게", "거", "때", "채"),

    // Whole forms no rule makes: the word, its dictionary form, and the endings or particles it stands for.
    forms = listOf(
        FormFact("마", "말다", listOf("-아/어/여")),
        FormFact("마라", "말다", listOf("-아/어/여라")),
        FormFact("마요", "말다", listOf("-아/어/여요")),
        FormFact("말라", "말다", listOf("-(으)라")),
        FormFact("내가", "나", listOf("이/가")),
        FormFact("네가", "너", listOf("이/가")),
        FormFact("제가", "저", listOf("이/가")),
        FormFact("누가", "누구", listOf("이/가")),
        FormFact("니가", "너", listOf("이/가")),
        FormFact("지가", "저", listOf("이/가")),
        FormFact("날더러", "나", listOf("더러")),
        FormFact("널더러", "너", listOf("더러")),
        FormFact("내게", "나", listOf("에게")),
        FormFact("네게", "너", listOf("에게")),
        FormFact("제게", "저", listOf("에게")),
        FormFact("내", "나", listOf("의")),
        FormFact("네", "너", listOf("의")),
        FormFact("제", "저", listOf("의")),
    ),

    // Contractions across two parts, full then short. The breakdown shows the full one with a note.
    contractions = listOf(
        Contraction("지요", "죠"),
        // 게, 이게, 그게 are 거, 이거, 그거 + 이/가. 건 and 걸 need no line: they are 거 + ㄴ and 거 + ㄹ.
        Contraction("것이", "게", noun = "거", remark = "special contraction of 것이"),
        Contraction("거로", "걸로", form = "ㄹ로", remark = "form of 로 after 거, 뭐, 무어"),
        Contraction("뭐로", "뭘로", form = "ㄹ로", remark = "form of 로 after 거, 뭐, 무어"),
        Contraction("무어로", "무얼로", form = "ㄹ로", remark = "form of 로 after 거, 뭐, 무어"),
        // 거 + 이다 + an ending, before 걸다 (겁니다, 걸까) and before the noun 건지.
        Contraction("거인데", "건데", preferred = true),
        Contraction("거인지", "건지", preferred = true),
        Contraction("거인가", "건가", preferred = true),
        Contraction("거일까", "걸까", preferred = true),
        Contraction("거일지", "걸지", preferred = true),
        Contraction("거일세", "걸세", preferred = true),
        Contraction("거입니", "겁니", preferred = true),
        Contraction("야 하겠", "야겠"),
        Contraction("시오", "쇼"),
        Contraction("터이", "테"),
        Contraction("터인", "텐"),
        Contraction("터이야", "테야"),
        Contraction("말이야", "말야"),
    ),

    // How any ending or particle may be written in speech-like text, standard then written: 먹구 싶어, 간다구요, 나두요,
    // 진짜루. Tried only when no standard reading reaches as far, so 가구 stays the noun.
    spellings = listOf(
        Respelling("고", "구", Register.COLLOQUIAL),
        Respelling("도", "두", Register.COLLOQUIAL),
        Respelling("로", "루", Register.COLLOQUIAL),
    ),
)
