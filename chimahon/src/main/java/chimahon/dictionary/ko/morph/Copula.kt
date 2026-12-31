package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Level.HAE
import chimahon.dictionary.ko.morph.Level.HAERA
import chimahon.dictionary.ko.morph.Level.HAEYO
import chimahon.dictionary.ko.morph.Level.HAGE
import chimahon.dictionary.ko.morph.Level.HAO
import chimahon.dictionary.ko.morph.Level.HASIPSIO
import chimahon.dictionary.ko.morph.Register.ARCHAIC

// How to edit: GrammarLine.kt.
//
// Endings only 이다 and 아니다 take. Every other ending they take is the ordinary one (학생이다, 학생인데, 학생이었어요).
// After a vowel the 이 may fuse or go unwritten (의사예요, 의사였다, 의사다); the breakdown still shows it.
internal val copulaEndings = listOf(
    Final("-야", "casual (is)", HAE, onlyAfter = COPULA, takesYo = false),
    Final("-에요", "polite (is)", HAEYO, onlyAfter = COPULA),
    Final("-로구나", "oh, it is …! (old-fashioned)", HAERA, onlyAfter = COPULA),
    Final("-란다", "it is …, you know (telling warmly); they say it is …", HAERA, onlyAfter = COPULA),
    Final("-랍니다", "it is …, you know (telling warmly, polite); they say it is …", HASIPSIO, onlyAfter = COPULA),
    Final("-라네", "it is …, you know (telling; 하게); they say it is …", HAGE, onlyAfter = COPULA),
    Final("-라오", "it is …, you know (telling; 하오); they say it is …", HAO, onlyAfter = COPULA, colloquialForms = setOf("-라우")),
    Final("-라니", "…, you say?!; what do you mean, …?", HAE, onlyAfter = COPULA),
    Final("-람", "what on earth is …? (grumbling: 뭐람)", HAE, onlyAfter = COPULA, takesYo = false),
    Final("-라나", "it is …, or so they say (doubting)", HAE, onlyAfter = COPULA),
    Final("-라지", "I hear it is …, right?", HAE, onlyAfter = COPULA),
    Final("-랄까", "should I call it …?; … or something like it", HAE, onlyAfter = COPULA, actsAsNoun = true),
    Final("-라야지", "it has to be …; if only it were …", HAE, onlyAfter = COPULA),
    Final("-로군", "I see it is …; oh, it's …", HAE, onlyAfter = COPULA),
    Final("-로구먼", "I see it is …", HAGE, onlyAfter = COPULA, takesYo = true, colloquialForms = setOf("-로구만"), misspellings = setOf("-로구면")),
    Final("-로구려", "I see it is … (하오)", HAO, onlyAfter = COPULA),
    Final("-로다", "it is indeed …! (literary); (after -리-) shall", HAERA, onlyAfter = setOf(이다, 아니다, 리)),
    Final("-로세", "it is …, indeed (하게)", HAGE, onlyAfter = COPULA),
    Final("-로소이다", "it is … (humble, old-fashioned)", HASIPSIO, onlyAfter = COPULA),
    Final("-로소이까", "is it …? (humble, old-fashioned)", HASIPSIO, onlyAfter = COPULA),
    Final("-올시다", "it is (old-fashioned formal)", HASIPSIO, onlyAfter = COPULA, register = ARCHAIC),

    // No particle: 학생이라는 is -라고 하는, never -라 + 는.
    Connective("-라", "as it is; (아니라) not …, but", onlyAfter = COPULA, takesParticles = false),
    Connective("-라서", "because (it is)", onlyAfter = COPULA),
    Connective("-라도", "even if (it is)", onlyAfter = COPULA),
    Connective("-라면", "if (it is); when it comes to", onlyAfter = COPULA),
    Connective("-라면야", "if it is …, then of course", onlyAfter = COPULA),
    Connective("-라면서", "saying (it is) …, and yet; (at the end) I hear (it is) …, right?", onlyAfter = COPULA, otherForms = setOf("-라며")),
    Connective("-라니까", "since (they say it is) …; (at the end) I'm telling you, (it is) …", onlyAfter = COPULA, colloquialForms = setOf("-라니깐")),
    Connective("-라야", "only if (it is); such as it is", onlyAfter = COPULA),
    Connective("-자", "and at the same time (is)", onlyAfter = COPULA, takesParticles = false),
    Connective("-라든지", "such as …, or …; whether (it is) …", onlyAfter = COPULA, otherForms = setOf("-라든가", "-라든")),
    Connective("-언정", "even if it is …; rather … than (literary)", onlyAfter = COPULA),
    Connective("-라고 해서", "just because (it is) …", onlyAfter = COPULA),
    Connective("-라서인지", "perhaps because (it is) …", onlyAfter = COPULA, otherForms = setOf("-라서 그런지", "-라 그런지")),
    Connective("-랬자", "even if (it is) …, it is only …", onlyAfter = COPULA),
    Connective("-로되", "it is …, but (literary)", onlyAfter = COPULA),
    Connective("-로서니", "even granted it is … (literary)", onlyAfter = COPULA),
    Connective("-언마는", "although it is … (literary)", onlyAfter = COPULA, otherForms = setOf("-언만")),
    Connective("-요", "it is …, and … (listing: 산이요 물이요)", onlyAfter = COPULA, register = ARCHAIC, takesParticles = false, takesYo = false),
)
