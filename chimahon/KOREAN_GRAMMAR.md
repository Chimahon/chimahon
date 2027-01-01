# Korean grammar for the morpheme analyzer

The endings, particles and constructions the Korean "Morpheme analyzer" knows are Kotlin lists in
`src/main/java/chimahon/dictionary/ko/morph`, one line each. **The pattern is what the breakdown
shows**: `먹어버렸습니다` is shown as `먹다 + -아/어/여 버리다 + -았/었/였- + -(스)ㅂ니다`.

```kotlin
Connective("-고", "and; and then"),
Connective("-(으)러", "in order to (go / come)", usedWith = VERBS, notAfter = setOf(었, 겠, 더)),
Construction("-(으)ㄹ 수 있다", "can; may (have …ed)", alsoAfter = setOf(었)),
```

The analyzer never trusts a pattern blindly. It proposes a stem and a chain of lines, realizes the
chain forward with the sound rules in `Phonology.kt`, and keeps the parse only when the result is
exactly the input. A new line therefore cannot make the analyzer accept a misspelling; it can only
add readings for words it produces.

| File | Contents |
|---|---|
| `Prefinals.kt` | 선어말 어미: -(으)시-, -았/었/였-, -겠-, -더- …, and the names conditions use |
| `Finals.kt` | 종결 어미, by speech level |
| `Connectives.kt` | 연결 어미, including multi-word ones (-기 때문에) |
| `Adnominals.kt` | -는, -(으)ㄴ, -(으)ㄹ, -던; nominalizers -기, -(으)ㅁ |
| `Copula.kt` | endings only 이다 / 아니다 take (-야, -에요, -라서 …) |
| `Particles.kt` | 조사, by category |
| `Quotatives.kt` | indirect quotation (-(ㄴ/는)다고 하다 …) and direct-quote markers |
| `Constructions.kt` | auxiliaries and bound-noun patterns |
| `Phrases.kt` | grammar that starts with a particle: 에 대하다, 을/를 위하다, 에도 불구하고 |
| `Suffixes.kt` | productive derivational suffixes |
| `LexicalFacts.kt` | the few facts about words that no rule predicts |
| `GrammarLine.kt` | what each argument means |
| `Pattern.kt` | what the marks in a pattern mean: (으), 아/어/여, ~ |

## Adding an ending

1. Copy a line in the right file and change it. The order does not matter.
2. Add a row to `src/test/resources/ko/cases.tsv` with a word that uses it and the expected
   breakdown. Only this catches a pattern that is valid but wrong, such as `-면` for `-(으)면`.
3. Run `./gradlew :chimahon:testDebugUnitTest --tests "chimahon.dictionary.ko.*"`. A pattern that
   cannot be read fails `GrammarTest`, which names every one. `RoundTripTest` runs the ending on
   every stem class.

## Loosening or tightening an ending

What an ending may follow is written on its own line and nowhere else.

- To allow a combination people have started to use, delete it from `notAfter`, or delete the whole
  argument. To allow it but label it colloquial, name it in `colloquialAfter` instead.
- To forbid one, add `notAfter = setOf(겠)`.
- Prefer `notAfter` to `onlyAfter`: the first rules out only what it names, the second rules out
  everything else, including archaic and dialect forms nobody thought of.
- `usedWith` forbids nothing: with another kind of word the ending is flagged and ranked lower.
- `sameCategory` is for a construction whose verb is an adjective after an adjective: 예쁘지 않다고, but
  먹지 않는다고.
- A few lines say what they take instead: `takesOnly` on -아/어/여 달다 (해 달라고, 해 다오), `takesCopula`
  on a suffix that 이다 does not follow, `endsWord` on a particle that nothing follows ((이)란), and
  `onlyAfterSentence` on one that follows only a finished sentence (그려).
- When unsure, leave it out. A combination nobody writes does no harm by being accepted; a wrong
  restriction loses real text.

The rejected examples are in `src/test/resources/ko/rejects.tsv`; remove the matching row when you
lift a restriction.

## Why is a word not read?

Set `KO_WHY` to the word, or to several with spaces between them, and run `WhyTest`:

```
KO_WHY="먹었으러" ./gradlew :chimahon:testDebugUnitTest --tests "*WhyTest"

먹었으러
    `notAfter` of connective ending -(으)러 refuses it: 먹다 + -았/었/였- + -(으)러
```

In PowerShell, set it first: `$env:KO_WHY = "먹었으러"`.

It knows only the words in `src/test/resources/ko/lexicon.tsv`, so add the verb or noun there first.

## Junctions

A space in a pattern is a junction. The writer may leave the space out (`먹을수있다`), and may put
particles in it. Which particles depends on what is to the left:

- after a connective (`-아/어/여`, `-고`, `-지`, `-게`): 보조사 only — 잊어만 가다, 먹지는 않다 —
  and any particle whose `afterConnectives` names the connective (이/가 and 을/를 after `-지`: 먹지를
  않다, 먹지가 않다);
- after a noun or nominalizer (`수`, `적`, `-기`): any particle — 갈 수도 있다, 먹은 적이 없다;
- after an adnominal (`-(으)ㄴ`, `-(으)ㄹ`) or an ending in 다: none;
- after the particle that starts a phrase: 보조사 only — 학교에는 대해.

Nothing lists the combinations. Write `~` instead of a space where the standard spelling joins the
words (`-는 척~하다`): the breakdown shows 척하다, and 척 하다 and 척을 하다 are still recognized. A `~`
right after the ending (`-아/어/여~지다`, `-아/어/여~하다`) takes a space (예뻐 지다) but no particle.

A connective that `endsInNoun` (`-(으)ㄹ 때`, `-(으)ㄴ 후에`) may also go on as that noun: with
particles (갈 때도), with the copula (갈 때다, 갈때임), spaced or not (먹은후에). An ending that
`actsAsNoun` lets the whole clause go on that way: 하는지에, 가느냐가, 좋아서다.

After a space, a reading ends with a whole word: 먹는 한약 is not `-는 한`, and 스쳐 지나갔다 is not
-아/어/여지다 + -(으)나. Only a noun written onto an adnominal ending may follow (먹고 싶은것).

## Registers

A register says a form is outside today's standard. `ARCHAIC` is for obsolete forms and spellings:
-읍니다, -옵-, and -(으)리-, where it also keeps -리- from beating a modern reading before a vowel
ending (먹으려야). Written, literary and formal forms that are still in use have none: -노라, -노니,
-(느/으)니라, -(으)소서, (이)여, -거늘, -으되, -(으)ㄹ진대, -(으)ㄹ지어다, -로구나. `COLLOQUIAL` is for
spoken spellings (서는 → 선), `NORTH` for the North Korean standard (되여), and `NONSTANDARD` for
common misspellings (되요). When only one spelling of an ending is outside the standard, list it in
the ending's `colloquialForms` (ㄹ려고) or `misspellings` (할께) instead.

Two spoken respellings apply to every ending and particle, so no line lists them: a final ㅇ, ㅋ or
ㅎ added to the last syllable (했습니당, 좋앜ㅋㅋ, 가랗ㅎㅎ), and the `spellings` of `LexicalFacts.kt`
(고 → 구: 가려구, 먹구 싶어). Both are flagged colloquial and are a last resort: a reading with one is
kept only when it reaches further than every reading without (강 stays the noun, and so does 가구).

A colloquial or archaic reading that stops inside a word is dropped, and so is an archaic ending on a
copula that is not written.

## Particle stacking

At most three particles stack. A possessive (의), 요 and a vocative end the word. A case or
conjunctive particle may start a stack or follow an adverbial or a 보조사; an adverbial may follow
an adverbial or a 보조사 (에서처럼, 에게로); a 보조사 may follow anything but case or the possessive
(에서도, 만으로는; never 책을도); the possessive may follow an adverbial, a 보조사 or a conjunctive
particle (에서의, 너와의). After a vowel 는 and 를 may contract to ㄴ and ㄹ (에겐, 뭘, 먹곤, 먹질),
flagged colloquial, and end the word (눈에 is not 누 + ㄴ + 에); after an ending, never where another
ending is spelled the same (가면 is -(으)면, not -(으)며 + 는).

거 and its compounds (이거, 그거, 저거, 아무거) are read as they are written, never as 것:

| Written | Read as | Where |
|---|---|---|
| 건, 이건 | 거 + ㄴ | the contracted particle |
| 걸, 이걸 | 거 + ㄹ | the contracted particle |
| 게, 이게 | 거 + 이/가, noted "special contraction of 것이" | `contractions` in `LexicalFacts.kt` |
| 걸로, 뭘로, 무얼로 | 거, 뭐, 무어 + ㄹ로, a form of 로 | `contractions` |
| 겁니다, 건지 | 거 + 이다 + the ending | `contractions`, `preferred` |

A construction follows the writing too: 하는 게 아니다 shows -는 게 아니다.

거 and 것 are two words. Each of these needs 거 (이거, 그거 …) in the dictionary, and 것 does not stand in for it;
only 게, which is 것이 too, falls back to 이것 + 이/가.

## Spellings

`spellings` in `LexicalFacts.kt` lists how any ending or particle may be written in speech-like text: 구 for
고 (먹구, 간다구요), 두 for 도 (나두요), 루 for 로 (진짜루). They are tried only where no standard reading reaches as
far, and never inside the word itself: 입구에 is not 입고 + 에, though 입구는 is 입다 + -고 + 은/는 where the dictionary
has no 입구. The breakdown shows the standard form and notes the spelling.

## Text that starts inside an ending

Where no word is found, the text may start inside one (았어요, 으면, 습니다). That reading must reach the
end of the written word, so a word the dictionary lacks (여전히) is not read as an ending.

## Phrases

A headword may be a phrase (정신을 차리다, 눈에 띄다). It inflects as its last word does, so 정신을
차렸다 shows that entry. Exact headwords are looked up in the first 40 characters of the text; words
are parsed in the first five words, or 24 characters.

A line of `Phrases.kt` is something else: grammar after any noun. 학교에 대해 is 학교 + 에 대하다 + -아/어/여.
After the nouns of `contractedBeforePhrases` its 를 or 는 may be contracted (이걸 가지고, 날 위해); after others it
may not, because 말 가지고 is no 마 + ㄹ.

## Ranking

Parses are kept only if they reproduce the input. They are then ordered by:

1. longer match;
2. exact headword;
3. what the first word says (below);
4. any other reading before a noun with only particles and 요 (가세요, and the misspelled 할께요; 어머니께요
   has no other);
5. fewest penalties: cross-category 1, vocative 1, colloquial / North Korean 2, derived 2, a derivation
   whose preferred form is missing 2, archaic 3, nonstandard 4;
6. for a word with no part of speech, a predicate before a noun when it is shaped like one (있다,
   아프다, 착하다; not 바다);
7. a plain reading before a humble one (-(으)오-);
8. a construction written with its spaces before one without;
9. a verb the dictionary marks as one before a word it does not, if it marks any (거 + 이다 before 거다
   in 거라고); a phrase (어쩔 수 없다) needs no mark;
10. fewer morphemes, so a compound comes before its parts (높아지다 before 높다 + -아/어/여지다).

Readings that are still equal explain the text equally well, and which one is meant depends on how
common the words are. **The installed frequency lists decide that**, in the user's order: 묻다 before 물다 in
물었다, 살다 before 사다 in 사는. They choose only between verbs (and adjectives), or between nouns: many lists
count words as written, so they have 해 and 가 far above 하다 and 가다. A list whose `index.json` says
`"frequencyMode": "occurrence-based"` counts up; any other is taken as ranks.

Without a list, or where it has neither word, the order is:

1. a noun the dictionary marks as one before a word it does not, if it marks any (안 + 에서 before 안에 + 서);
2. an ending that only asks (-니) last where no question mark follows;
3. more of the lemma written (들어서다 before 들다 in 들어서). A stem written whole counts one more, for its 다,
   and so does a marked verb that only lost its ㄹ (알다 in 아는);
4. a predicate before a noun;
5. less of the stem rewritten by its own sound change (들다 before 듣다 in 들어);
6. fewer 하게체 and 하오체 endings (먹게 is the connective first);
7. a final where the sentence ends, a connective where it goes on;
8. the lemma, the breakdown and the kinds of its parts, so the order never depends on the search.

The popup keeps this order. The order of the dictionaries only sorts the entries of one word.

A reading that needs the next word can be an accident of spelling, so the first word is also read by
itself (`FirstWord.kt`). These readings rank as if they covered the first word only, after the others
that do:

| Text | Doubtful reading | Because |
|---|---|---|
| 비가 오는 | 비가다 + -아/어/여 오다 | the -아/어/여 leaves no letter, and 비가 is 비 + 가 (올라가 있다 stays: 올라 is itself a verb form) |
| 때도 있고 | 때다 + -아/어/여도 있다 | 때도 is 때 + 도 |
| 세 가지, 나는 한 번도 | 세다 + -아/어/여 가다, 나다 + -는 한 | the word is in a list of `LexicalFacts.kt` |
| 막걸리가 없다 | 막걸다 + -(으)ㄹ 리가 없다 | the bound noun is not spaced, and 막걸리가 is 막걸리 + 가 |
| 얘기 시작해 | 얘 + -이- + -기 시작하다 | the copula is not written, and 얘기 is a word |
| 보러 왔다 | 보르다 + -아/어/여 오다 | 보러 is nonstandard for 보르다, standard for 보다 |
| 절대 먹지 | 절다 + -(ㄴ/는)다고 하다 + -아/어/여 먹다 | the quotation is contracted, and 절대 is a word |
| 여기까지 하자 | 여다 + -기까지 하다 | 여기까지 is 여기 + 까지 |
| 그러다 한 번 | 그러다 + -(ㄴ/는)다고 하다 + -(으)ㄴ | 그러다 is a word, and the quotation would be 그런다고 한 |

A contraction marked `preferred` in `LexicalFacts.kt` ranks first when the text starts with it, before a headword too:
겁니다 is 거 + -이- + -(스)ㅂ니다, then 걸다 + -(스)ㅂ니다; 건지 is 거 + -이- + -(으)ㄴ/는지, then the noun 건지.

Some whole words have a second reading that is hardly ever meant. It ranks after the others of the
same length:

| Text | Doubtful reading | Meant |
|---|---|---|
| 비밀이야. | 비밀 + (이)야 | 비밀 + -이- + -야, at the end of a sentence |
| 집어서 | 집어 + 서 | 집다 + -아/어/여서 |
| 모여든 | 모여 + (이)든 | 모여들다 + -(으)ㄴ |
| 아니란 | 아니 + (이)란 | 아니다 + -라고 하다 + -(으)ㄴ |
| 뼈라도 | 삐다 + -아/어/여라도 | 뼈 + (이)라도 |
| 가는 | 가느다 + -(으)ㄴ | 가다 + -는 |
| 하오니 | 하오 + -이- + -(으)니 | 하다 + -(으)오- + -(으)니 |

The installed dictionaries are asked only whether a word exists and, through the standard Yomitan
`rules` field (`v`, `adj`, `n`), what part of speech it is; the frequency lists only how common a word
is. Nothing else in them is read, so every conjugation class a stem's shape allows is tried: 물어 is both 물다 and 묻다. The shape rules some out: ㅎ drops
only from a longer stem whose last syllable starts like 갛, 렇, 맣 or 얗 (파랗다 → 파란, 파래), so 내 is no form of 낳다.

A stem in ㅡ takes 아 after ㅏ or ㅗ (아파, 고파) whatever else the dictionary holds. The other vowel
(아퍼, 손써) is read too, and is nonstandard unless the stem ends in a one-syllable verb the dictionary
has: 쓰다 in 손쓰다.

The `classes` of `LexicalFacts.kt` are the exception: a listed word takes only its listed class (돕다 is
도와, never 돕아 or 도워), plus the regular one where `alsoRegular` says so.

## Opt-in tests

Some tests need a file or a quiet machine, so they run only when an environment variable is set:

| Variable | Test | What it does |
|---|---|---|
| `KO_WHY=<words>` | `WhyTest` | prints why each word is not read (see above) |
| `KO_PERF=1` | `PerformanceTest` | JVM time budget per case and for a long sentence |
| `KO_AUDIT=<endings.tsv>` | `CoverageAuditTest` | dictionary ending headwords the grammar cannot produce, minus `coverage_waivers.tsv`; report in `build/reports/ko-audit.txt` |
| `KO_CORPUS=<book.epub>` and `KO_DICT=<dictionary.zip>` | `CorpusTest` | words of a book the analyzer leaves unparsed, over a real dictionary; report in `build/reports/` |
