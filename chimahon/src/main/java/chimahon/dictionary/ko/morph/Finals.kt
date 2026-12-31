package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Level.HAE
import chimahon.dictionary.ko.morph.Level.HAERA
import chimahon.dictionary.ko.morph.Level.HAEYO
import chimahon.dictionary.ko.morph.Level.HAGE
import chimahon.dictionary.ko.morph.Level.HAO
import chimahon.dictionary.ko.morph.Level.HASIPSIO
import chimahon.dictionary.ko.morph.Register.ARCHAIC
import chimahon.dictionary.ko.morph.Register.COLLOQUIAL

// How to edit: GrammarLine.kt.
//
// Sentence-final endings (종결 어미), by speech level. 요 may follow the 해체 ones (먹지 → 먹지요); takesYo says so for
// another level (먹나요) or takes it away. The ones only 이다 and 아니다 take are in Copula.kt.
internal val finals = listOf(
    // 해라체: plain, written
    Final("-(ㄴ/는)다", "plain statement", HAERA),
    Final("-(느/으)냐", "plain question (written)", HAERA, actsAsNoun = true),
    Final("-냐", "plain question", HAERA),
    Final("-니", "question (to a friend or child)", HAERA, notAfter = setOf(더)),
    Final("-디", "did …? (asking what someone saw; like -더냐)", HAERA, notAfter = setOf(더)),
    Final("-아/어/여라", "plain command; (adjectives) how …!", HAERA, onlyAfter = setOf(STEM, 시)),
    Final("-(으)라", "command (written, indirect)", HAERA, usedWith = VERBS, onlyAfter = setOf(STEM, 시)),
    Final("-자", "let's …", HAERA, usedWith = VERBS, onlyAfter = setOf(STEM, 시)),
    Final("-자꾸나", "let's … (warmly)", HAERA, usedWith = VERBS),
    Final("-(는)구나", "I see that …; oh, …!", HAERA),
    Final("-라", "(after -더-) I saw that …; (after -리-) will", HAERA, onlyAfter = setOf(더, 리)),
    Final("-(느/으)니라", "it is so (literary: a truth or rule)", HAERA),
    Final("-노라", "I (hereby) …; solemn statement (literary)", HAERA, usedWith = VERBS, notAfter = setOf(더, 리)),
    Final("-(으)ㄹ지어다", "shall …; let it be so (literary command)", HAERA, usedWith = VERBS),
    Final("-(으)렷다", "surely …; …, mind you (old-fashioned)", HAERA),
    Final("-(으)ㄹ꼬", "I wonder …? (literary: 어찌할꼬)", HAERA),
    Final("-(으)ㄴ/는고", "…? (literary, with a question word: 누구인고)", HAERA),
    Final("-(으)마", "I promise to …", HAERA, usedWith = VERBS),
    Final("-(으)렴", "why don't you … (gentle)", HAERA, usedWith = VERBS),
    Final("-(으)려무나", "why don't you … (gentle)", HAERA, usedWith = VERBS),
    Final("-거라", "do …! (old-fashioned)", HAERA, usedWith = VERBS),
    Final("-너라", "come …! (with 오다)", HAERA, onlyAfter = setOf(오다)),
    Final("-잖니", "isn't it …? (from -지 않니)", HAERA, colloquialForms = setOf("-잖냐")),

    // 해체: casual
    Final("-다니", "how surprising that …!", HAE),
    Final("-아/어/여", "casual", HAE, notAfter = COPULA, takesYo = false),
    Final("-지", "…, right?; surely", HAE),
    Final("-(는)군", "I see that …", HAE),
    Final("-(으)ㄹ까", "shall (I/we) …?; I wonder", HAE, actsAsNoun = true),
    Final("-(으)ㄹ게", "I'll … (for you)", HAE, usedWith = VERBS, misspellings = setOf("-(으)ㄹ께")),
    Final("-(으)ㄹ래", "want to …; will you …?", HAE, usedWith = VERBS),
    Final("-(으)ㄹ걸", "I bet …; should have …", HAE, misspellings = setOf("-(으)ㄹ껄")),
    Final("-(으)ㄹ라", "(I'm afraid) it might …", HAE, usedWith = VERBS),
    Final("-(으)려나", "I wonder if …", HAE),
    Final("-잖아", "…, you know (from -지 않아)", HAE),
    Final("-아/어/여야지", "should …; must …", HAE),
    Final("-고말고", "of course; certainly", HAE),
    Final("-(으)ㄴ/는걸", "…, you know; actually …", HAE),
    Final("-데", "(I saw / found that) …", HAE),
    Final("-(으)ㄹ밖에", "there is nothing for it but …", HAE),
    Final("-남", "I wonder …? (casual)", HAE, register = COLLOQUIAL),
    Final("-(으)ㄴ/는감", "is it that …? (casual)", HAE, notAfter = setOf(더), register = COLLOQUIAL),
    Final("-던감", "was it that …? (casual)", HAE, register = COLLOQUIAL),

    // 해요체: polite
    Final("-아/어/여요", "polite", HAEYO),

    // 하게체: to a junior, older style
    Final("-네", "oh, … (discovery); (하게) statement", HAGE, takesYo = true),
    Final("-나", "question (soft)", HAGE, takesYo = true),
    Final("-(으)ㄴ/는가", "question (soft, written)", HAGE, takesYo = true, actsAsNoun = true),
    Final("-(는)구먼", "I see that …", HAGE, takesYo = true, colloquialForms = setOf("-(는)구만"), misspellings = setOf("-(는)구면")),
    Final("-게", "do … (to a junior)", HAGE, usedWith = VERBS),
    Final("-(으)세", "let's … (to a junior)", HAGE, usedWith = VERBS),
    Final("-(으)ㅁ세", "I will … (하게)", HAGE, usedWith = VERBS),
    Final("-(으)ㄹ세", "it is … (하게): 나일세", HAGE),

    // 하오체: old-fashioned formal
    Final("-(으)오", "하오 style", HAO, notAfter = setOf(었, 겠)),
    Final("-소", "하오 style (after a consonant, -았/었-, -겠-)", HAO, onlyAfterConsonant = true),
    Final("-(는)구려", "I see that … (하오)", HAO, misspellings = setOf("-(는)구료")),

    // 하십시오체: formal polite
    Final("-(스)ㅂ니다", "formal polite statement", HASIPSIO),
    Final("-(스)ㅂ니까", "formal polite question", HASIPSIO),
    Final("-(스)ㅂ디다", "I saw that … (formal)", HASIPSIO),
    Final("-(스)ㅂ디까", "did you see that …? (formal)", HASIPSIO),
    Final("-(으)ㅂ시다", "let's … (formal)", HASIPSIO, usedWith = VERBS, notAfter = setOf(었, 겠, 더)),
    Final("-ㅂ시오", "please do … (with -(으)시-)", HASIPSIO, onlyAfter = setOf(시)),
    Final("-(스)ㅂ지요", "…, sir (deferential; often 갑죠)", HASIPSIO, register = COLLOQUIAL),
    Final("-(으)소서", "please … (prayer, 하소서; literary)", HASIPSIO),
    Final("-소서", "please … (after -(으)옵-: 하시옵소서)", HASIPSIO, onlyAfter = setOf(옵)),
    Final("-읍니다", "formal polite (pre-1988 spelling of -습니다)", HASIPSIO, onlyAfterConsonant = true, register = ARCHAIC, otherForms = setOf("-읍디다")),
    Final("-읍니까", "formal polite question (pre-1988 spelling)", HASIPSIO, onlyAfterConsonant = true, register = ARCHAIC, otherForms = setOf("-읍디까")),
)
