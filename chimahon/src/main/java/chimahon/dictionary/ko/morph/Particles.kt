package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.ParticleCat.ADV
import chimahon.dictionary.ko.morph.ParticleCat.AUX
import chimahon.dictionary.ko.morph.ParticleCat.CASE
import chimahon.dictionary.ko.morph.ParticleCat.CONJ
import chimahon.dictionary.ko.morph.ParticleCat.GEN
import chimahon.dictionary.ko.morph.ParticleCat.VOC
import chimahon.dictionary.ko.morph.ParticleCat.YO
import chimahon.dictionary.ko.morph.Register.COLLOQUIAL

// How to edit: GrammarLine.kt.
//
// Particles (조사). X/Y is X after a consonant and Y after a vowel; (이) is written only after a consonant.
// The third argument decides how they stack:
//   CASE  이/가, 을/를           GEN   의, which ends a stack
//   ADV   adverbial case (부사격)  CONJ  "and", "with" (접속)
//   AUX   보조사                  YO    요, which ends the word
//   VOC   calling someone (호격), directly on a noun
internal val particles = listOf(
    Particle("이/가", "subject", CASE, afterConnectives = setOf("-지")),
    Particle("을/를", "object", CASE, afterConnectives = setOf("-지")),
    Particle("ㄹ", "object (contracted 를)", CASE, shortFor = "을/를", register = COLLOQUIAL),

    Particle("의", "possessive ('s, of)", GEN),

    // 께서 marks the subject but stacks like an adverbial case (께서는, 께서도), so it is filed as one.
    Particle("께서", "subject (honorific)", ADV),
    Particle("에", "at; to; in", ADV),
    Particle("에서", "at; in (action); from", ADV),
    Particle("서", "at; from (short for 에서: 여기서, 어디서)", ADV, onlyAfterVowel = true),
    Particle("에게", "to (a person)", ADV),
    Particle("한테", "to (a person, spoken)", ADV),
    Particle("께", "to (a person, honorific)", ADV),
    Particle("에게서", "from (a person)", ADV),
    Particle("한테서", "from (a person, spoken)", ADV),
    Particle("(으)로", "to; toward; by; as", ADV),
    Particle("(으)로서", "as (a capacity)", ADV),
    Particle("(으)로써", "by means of", ADV),
    Particle("(으)로부터", "from", ADV),
    Particle("보다", "than", ADV),
    Particle("처럼", "like", ADV),
    Particle("같이", "like; as", ADV),
    Particle("만큼", "as … as", ADV),
    Particle("에다가", "onto; in addition to", ADV, otherForms = setOf("에다")),
    Particle("더러", "to (a person, telling)", ADV),
    Particle("보고", "to (a person, telling: 나보고)", ADV),
    Particle("마따나", "as (someone) said: 말마따나", ADV),
    Particle("마냥", "like (colloquial 처럼)", ADV, register = COLLOQUIAL),
    Particle("만치", "as … as (colloquial 만큼)", ADV, register = COLLOQUIAL),

    Particle("와/과", "and; with", CONJ, vowelFirst = true),
    Particle("하고", "and; with (spoken)", CONJ),
    Particle("(이)랑", "and; with (casual)", CONJ),
    Particle("(이)며", "and (listing)", CONJ),

    Particle("은/는", "topic; contrast", AUX),
    Particle("도", "also; even", AUX),
    Particle("만", "only; (after a sentence ender: 했다만) …, but", AUX, afterSentence = true),
    Particle("마는", "…, but (after a sentence ender: 했다마는; written)", AUX, afterSentence = true),
    Particle("까지", "until; up to; even", AUX),
    Particle("부터", "from; starting with", AUX),
    Particle("마저", "even (the last one)", AUX),
    Particle("조차", "even (unexpectedly)", AUX),
    Particle("밖에", "nothing but (with a negative)", AUX),
    Particle("뿐", "only", AUX),
    Particle("마다", "every", AUX),
    Particle("대로", "according to; as", AUX),
    Particle("(이)나", "or; as many as; … or something", AUX),
    Particle("(이)라도", "even if it's just; at least", AUX),
    Particle("(이)야", "only if it's; as for", AUX),
    Particle("(이)든지", "any; whether", AUX, otherForms = setOf("(이)든가", "(이)든")),
    Particle("(이)나마", "even if only", AUX),
    Particle("(이)야말로", "precisely; indeed", AUX),
    Particle("커녕", "far from; let alone", AUX),
    Particle("들", "(plural)", AUX),
    Particle("ㄴ", "topic (contracted 는)", AUX, shortFor = "은/는", register = COLLOQUIAL),
    Particle("치고", "for a …; considering it is …", AUX),
    Particle("토록", "to the extent of; throughout (평생토록)", AUX),
    Particle("따라", "of all (days): 오늘따라", AUX),
    Particle("깨나", "a fair amount of: 돈깨나", AUX),
    Particle("일랑", "as for", AUX),
    Particle("을랑", "as for", AUX, onlyAfterConsonant = true),
    Particle("ㄹ랑", "as for (after a vowel)", AUX),
    Particle("인즉", "as for; speaking of: 말인즉", AUX, onlyAfterConsonant = true, otherForms = setOf("인즉슨")),
    Particle("ㄴ즉", "as for; speaking of (after a vowel): 얘긴즉", AUX, otherForms = setOf("ㄴ즉슨")),
    Particle("두", "also (colloquial 도: 나두)", AUX, register = COLLOQUIAL),

    Particle("요", "polite", YO),

    Particle("아/야", "(calling someone)", VOC, minSyllables = 2),
    Particle("(이)여", "O … (calling, literary)", VOC),
    Particle("(이)시여", "O … (calling, honorific literary)", VOC),
)
