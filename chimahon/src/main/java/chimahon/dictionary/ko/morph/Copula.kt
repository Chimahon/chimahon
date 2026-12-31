package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Level.HAE
import chimahon.dictionary.ko.morph.Level.HAERA
import chimahon.dictionary.ko.morph.Level.HAEYO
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
    Final("-올시다", "it is (old-fashioned formal)", HASIPSIO, onlyAfter = COPULA, register = ARCHAIC),

    // No particle: 학생이라는 is -라고 하는, never -라 + 는.
    Connective("-라", "as it is; (아니라) not …, but", onlyAfter = COPULA, takesParticles = false),
    Connective("-라서", "because (it is)", onlyAfter = COPULA),
    Connective("-라도", "even if (it is)", onlyAfter = COPULA),
    Connective("-라면", "if (it is)", onlyAfter = COPULA),
    Connective("-라면서", "saying (it is) …, and yet; (at the end) I hear (it is) …, right?", onlyAfter = COPULA),
    Connective("-라니까", "since (they say it is) …; (at the end) I'm telling you, (it is) …", onlyAfter = COPULA),
    Connective("-라야", "only if (it is)", onlyAfter = COPULA),
    Connective("-자", "and at the same time (is)", onlyAfter = COPULA),
    Connective("-라든지", "whether (it is)", onlyAfter = COPULA, otherForms = setOf("-라든가", "-라든")),
)
