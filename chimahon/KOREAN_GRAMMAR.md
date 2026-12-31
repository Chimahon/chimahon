# Korean grammar for the morpheme analyzer

The files in `src/main/resources/ko/grammar` are the grammar the Korean "Morpheme analyzer" uses.
They are written in learner notation, and **the pattern is what the breakdown shows**:
`먹어버렸습니다` is shown as `먹다 + -아/어/여 버리다 + -았/었/였- + -(스)ㅂ니다`.

The analyzer never trusts a pattern blindly. It proposes a stem and a chain of lines, realizes the
chain forward with the sound rules in `Phonology.kt`, and keeps the parse only when the result is
exactly the input. A new line therefore cannot make the analyzer accept a misspelling; it can only
add readings for words it produces.

## Adding an ending

1. Add one entry to the right file, under the section it belongs to.
2. Add a row to `chimahon/src/test/resources/ko/cases.tsv` with a word that uses it and the
   expected breakdown.
3. Run `./gradlew :chimahon:testDebugUnitTest --tests "chimahon.dictionary.ko.*"`.
   `GrammarFileTest` checks the entry parses; `RoundTripTest` runs it on every stem class.

## Loosening or tightening an ending

What an ending may follow is written on its own line and nowhere else, so changing it is a one-line
edit with no code:

```
-(으)러      in order to (go / come)  [verbs]  [not after -었- -겠- -더-]
-아/어/여서  so; and then  [colloquial after -었- -겠-]
```

- To allow a combination people have started to use, delete it from `[not after …]` (or delete the
  tag). To allow it but label it colloquial, name it in `[colloquial after …]` instead.
- To forbid one, add `[not after …]`.
- Prefer `[not after …]` to `[after …]`: the first rules out only what it names, the second rules out
  everything else, including archaic and dialect forms nobody thought of.
- When unsure, leave it out. A combination nobody writes does no harm by being accepted; a wrong
  restriction loses real text.

The rejected examples are in `chimahon/src/test/resources/ko/rejects.tsv`; remove the matching row
when you lift a restriction.

## Files

| File | Contents |
|---|---|
| `prefinals.kg` | 선어말 어미: -(으)시-, -았/었/였-, -겠-, -더- … |
| `finals.kg` | 종결 어미, by speech level |
| `connectives.kg` | 연결 어미, including multi-word ones (-기 때문에) |
| `adnominals.kg` | -는, -(으)ㄴ, -(으)ㄹ, -던; nominalizers -기, -(으)ㅁ |
| `copula.kg` | endings only 이다 / 아니다 take (-야, -에요, -라서 …) |
| `particles.kg` | 조사 with their categories |
| `quotatives.kg` | indirect quotation (-(ㄴ/는)다고 하다 …) and direct-quote markers |
| `constructions.kg` | auxiliaries and bound-noun patterns |
| `derivation.kg` | productive derivational suffixes |
| `lexicon.kg` | the few lexical facts no rule predicts |

## File format

```
[final] [해체]                         ← a section: the tags every entry below it has
-(으)ㄹ까          shall (I/we) …?; I wonder
-(으)ㄹ래          want to …; will you …?  [verbs]
-(으)ㄹ{게|께:nonstandard}  I'll … (for you)  [verbs]
  ↑ pattern         ↑ gloss                 ↑ the entry's own tags
```

- A line made only of `[tags]` starts a section. Its tags apply to every entry until the next
  section, which replaces them all.
- An entry is the pattern, at least two spaces (or a tab), the gloss, and then any tags of its own
  in `[brackets]`. An entry's tag replaces a section tag of the same sort: `[no 요]` replaces
  `[takes 요]`, and `[adjectives]` replaces `[verbs]`.
- `#` starts a comment. Columns need not line up.

### Kinds

Every section names one kind.

| Tag | Meaning |
|---|---|
| `[pre-final]` | pre-final ending, written `-X-`; needs `[order N]` |
| `[final]` | sentence-final ending |
| `[connective]` | connective ending |
| `[adnominal]` | adnominal ending (ends the word) |
| `[nominalizer]` | nominalizer (the word continues as a noun) |
| `[particle]` | particle; needs a category |
| `[quote marker]` | direct-quote marker, after a whole sentence |
| `[construction]` | construction ending in a predicate or `(이)다` |
| `[suffix]` | derivational suffix; needs `[makes …]` |

### Pattern marks

| Mark | Meaning | Example |
|---|---|---|
| leading `-` | attaches to what comes before | `-고` |
| `아/어/여`, `았/었/였` | vowel ending; harmony and 하 → 여 are automatic | `-아/어/여서` |
| `(으)` | 으 after a consonant other than ㄹ | `-(으)면` |
| `(스)` | 스 before ㅂ after a consonant | `-(스)ㅂ니다` |
| `(ㄴ/는)` | 는 / ㄴ for a present verb, nothing otherwise | `-(ㄴ/는)다` |
| `(는)`, `(느)` | 는 / 느 for a present verb (or 있다/없다) | `-(는)군` |
| `(느/으)` | 느 for a present verb, (으) otherwise | `-(느/으)냐` |
| `(으)ㄴ/는` | 는 for a present verb, (으)ㄴ otherwise | `-(으)ㄴ/는데` |
| leading `ㄴ ㄹ ㅁ ㅂ` | attaches as the final consonant | `-(으)ㄹ까`, `-ㅂ시오` |
| `(이)` | 이 after a consonant only | `(이)나` |
| `X/Y` (particles) | X after a consonant, Y after a vowel; `[vowel form first]` swaps them | `이/가`, `와/과` |
| `{a\|b}` | alternatives; groups with the same options agree | `-(으)ㄹ{락\|랑} 말{락\|랑} 하다` |
| `{a\|b:tag}` | an alternative with a register; the breakdown shows the first option and notes the other ("께 for 게") | `-(으)ㄹ{게\|께:nonstandard}` |
| `{a\|}` | optional text | `-(으)ㄴ 후{에\|}` |
| space | junction: the space may be dropped, and particles may stand in it | `-(으)ㄹ 수 {있다\|없다}` |
| `~` | a junction the standard spelling writes together: shown without a space, still accepts one (and particles, unless it follows the ending directly) | `-아/어/여~지다`, `-(으)ㄹ 만~하다` |
| last word `…다` | the construction inflects like that predicate | `-고 싶다` |
| last word `X(이)다` | the construction ends in the copula | `-고 난리(이)다` |

"Present verb" means the predicate is a verb (or, except for `(ㄴ/는)`, an existential such as
있다) and no -았/었-, -겠-, -더- or -리- stands right before the ending.

### Junctions

A space in a pattern is a junction. The writer may leave the space out (`먹을수있다`), and may put
particles in it. Which particles depends on what is to the left:

- after a connective (`-아/어/여`, `-고`, `-지`, `-게`): 보조사 only — 잊어만 가다, 먹지는 않다 —
  and any particle whose `[also after …]` names the connective (이/가 and 을/를 after `-지`: 먹지를
  않다, 먹지가 않다);
- after a noun or nominalizer (`수`, `적`, `-기`): any particle — 갈 수도 있다, 먹은 적이 없다;
- after an adnominal (`-(으)ㄴ`, `-(으)ㄹ`): none.

Nothing lists the combinations. Write `~` instead of a space where the standard spelling joins the
words (`-는 척~하다`): the breakdown shows 척하다, and 척 하다 and 척을 하다 are still recognized. A `~`
right after the ending (`-아/어/여~지다`, `-아/어/여~하다`) takes a space (예뻐 지다) but no particle.

A connective tagged `[ends in a noun]` (`-(으)ㄹ 때`, `-(으)ㄴ 후{에|}`) may also go on as that
noun: with particles (갈 때도), with the copula (갈 때다, 갈때임), spaced or not (먹은후에). An
ending tagged `[used as a noun]` lets the whole clause go on that way: 하는지에, 가느냐가, 좋아서다.

After a space, a reading ends with a whole word: 먹는 한약 is not `-는 한`, and 스쳐 지나갔다 is not
-아/어/여지다 + -(으)나. Only a noun written onto an adnominal ending may follow (먹고 싶은것).

### Tags

| Tag | Meaning |
|---|---|
| `[해라체]` `[해체]` `[해요체]` `[하게체]` `[하오체]` `[하십시오체]` | speech level (finals) |
| `[verbs]` `[adjectives]` `[있다/없다]` | soft host condition, combinable: another category is allowed but flagged "cross-category" and ranked lower |
| `[copula only]` | only directly after 이다 / 아니다 |
| `[after …]` | only directly after these, separated by spaces: `stem`, a pre-final in its short form (`-시-` `-었-` `-었었-` `-겠-` `-리-` `-더-` …) or a predicate (`있다`, `이다` for the copula). Constructions default to `[after stem -시-]` |
| `[after anything]` | lifts that default |
| `[after a consonant]` / `[after a vowel]` | the host must end in a consonant / a vowel |
| `[not after …]` | never directly after these |
| `[colloquial after …]` | allowed after these too, whatever the other conditions say, and labelled colloquial (먹었어서) |
| `[like -었-]` | pre-final: every condition that names -었- covers this one as well (-었었-) |
| `[는 form after …]` | use the 는 / 느 form after these pre-finals too (`먹었는데`) |
| `[colloquial]` `[North Korean]` `[archaic]` `[nonstandard]` | register: accepted, labelled, ranked lower (see below) |
| `[takes 요]` / `[no 요]` | allow / forbid 요 after it (default: 해체 finals and connectives take 요) |
| `[quotative]` | construction: 고 may drop and 하 may fuse (간다고 해도 → 간대도) |
| `[하 may contract]` | after a 하다 word, 하 may contract before it: 생각지 않다, 흔치 않다, 간편케 (only these endings, so 정치 stays a noun) |
| `[ends in a noun]` | connective: its last word is a noun the word may go on as (see Junctions) |
| `[used as a noun]` | connective or final: the clause may take case particles and the copula (하는지를, 좋아서였다) |
| `[no particles]` | connective: no 보조사 follows it (학생이라는 is -라고 하는, not -라 + 는) |
| `[show contracted]` | construction: show the contracted form as one part instead of the full construction |
| `[order N]` | pre-final order |
| `[case]` `[possessive]` `[adverbial]` `[conjunctive]` `[보조사]` `[요]` `[vocative]` | particle category |
| `[also after …]` | particle: may stand after these connectives inside a construction (먹지가 않다) |
| `[after sentence enders]` | particle: may also follow a sentence ender other than a 해 / 해요 form (했다만, 합니다만) |
| `[vowel form first]` | particle pair written vowel form first (와/과) |
| `[nouns of N+ syllables]` | particle: the host noun needs at least N syllables |
| `[short for 은/는]` | particle: a contracted form of these (ㄴ, ㄹ); it also counts as them inside constructions (먹질 않다) |
| `[makes verbs]` `[makes adjectives]` `[makes verbs or adjectives]` `[makes adverbs]` `[makes nouns]` | suffix: what the derived word is |
| `[expects X하다]` | suffix: flag the derived word when the base lacks this form (X시키다 with no X하다) |

A derived predicate conjugates as its suffix's shape usually does: -답다 and -스럽다 like ㅂ stems
(공주다워요), -하다 like 하다.

## Registers

A register says a form is outside today's standard. `archaic` is for obsolete forms and spellings:
-읍니다, -옵-, and -(으)리-, whose tag also keeps -리- from beating a modern reading before a vowel
ending (먹으려야). Written, literary and formal forms that are still in use carry no tag: -노라,
-노니, -(느/으)니라, -(으)소서, (이)여, -거늘, -으되, -(으)ㄹ진대, -(으)ㄹ지어다, -로구나.
`colloquial` is for spoken spellings (ㄹ려고, 서는 → 선), `North Korean` for the North Korean
standard (되여), and `nonstandard` for common misspellings (되요, 할께, 할꺼야). Inside `{a|b}` a
register follows the option: `{게|께:nonstandard}`.

Two spoken respellings apply to every ending and particle, so no line lists them: a final ㅇ, ㅋ or
ㅎ added to the last syllable (했습니당, 좋앜ㅋㅋ, 가랗ㅎㅎ), and the `[colloquial spellings]` of
`lexicon.kg` (고 → 구: 가려구, 먹구 싶어). Both are flagged colloquial and are a last resort: a
reading with one is kept only when it reaches further than every reading without (강 stays the
noun, and so does 가구).

## Particle stacking

At most three particles stack. A possessive (의), 요 and a vocative end the word. A case or
conjunctive particle may start a stack or follow an adverbial or a 보조사; an adverbial may follow
an adverbial or a 보조사 (에서처럼, 에게로); a 보조사 may follow anything but case or the possessive
(에서도, 만으로는; never 책을도); the possessive may follow an adverbial, a 보조사 or a conjunctive
particle (에서의, 너와의). After a vowel 는 and 를 may contract to ㄴ and ㄹ (에겐, 뭘, 먹곤, 먹질),
flagged colloquial, and end the word (눈에 is not 누 + ㄴ + 에); after an ending, never where another
ending is spelled the same (가면 is -(으)면, not -(으)며 + 는).

## lexicon.kg

Sections of words separated by spaces, or of one fact per line. A listed word conjugates only in
its listed class (도와, never 돕아; 그러면, never 그렇으면):

| Section | Contents |
|---|---|
| `[honorific 시]` | stems whose final 시 is honorific (계세요) |
| `[existential]` | existential predicates (있는, 없는데) |
| `[copula]` | 이다, 아니다 |
| `[consonant endings only]` | defective stems (갖다: no 갖어) |
| `[conjugates like 돕다]` | ㅂ becomes 오 (도와) |
| `[also regular]` | listed words that also have a regular homonym (곱다 "numb": 곱아) |
| `[conjugates like 놓다]` | 놓아 / 놔; colloquially a stem 노- before ㄴ and (으) endings (논다, 노니) |
| `[conjugates like 이렇다]` | ㅎ + 어 becomes ㅐ (이래) |
| `[conjugates like 이러다]` | ㅓ + 어 becomes ㅐ (이래, 어째); other stems in ㅓ keep it (건너) |
| `[forms]` | `<form> = <lemma> <patterns…>`: whole forms no rule makes (마 = 말다 -아/어/여) |
| `[words before particles]` | nouns a verb is also spelled like: with only particles after it, the noun comes first (그는, not 그느다) |
| `[words on their own]` | words a verb's -아/어/여 form is spelled like: as the whole first word, the word comes first (세 가지, not 세다) |
| `[standard stems in ㄹ르]` | standard verbs in ㄹ르 or ㄹ라 (들르다, 놀라다); any other comes after the 르 verb it respells, if the dictionary has that verb (불르다, 부르다) |
| `[contractions]` | `<full> → <short>`: spelling contractions across morphemes (지요 → 죠, 야 하겠 → 야겠) |
| `[colloquial spellings]` | `<standard> → <written>`: how an ending may be written in speech-like text (고 → 구; see Registers) |

In the `[conjugates like …]` lists, `*X` is X and every word that ends in it (`*곱다`: 곱디곱다).

## Phrases

A headword may be a phrase (정신을 차리다, 눈에 띄다). It inflects as its last word does, so 정신을
차렸다 shows that entry. Exact headwords are looked up in the first 40 characters of the text; words
are parsed in the first three words, or 24 characters.

## Ranking

Parses are kept only if they reproduce the input. They are then ordered by: longer match; exact
headword; what the first word says (below); fewest penalties (cross-category 1; vocative 1;
colloquial / North Korean 2; derived 2; a derivation whose preferred form is missing 2; archaic 3;
nonstandard 4); any other reading before a noun with only particles and 요 (가세요); for a word with
no part of speech, a predicate before a noun when it is shaped like one (있다, 아프다, 착하다; not
바다); fewer morphemes, so a compound comes before its parts (높아지다 before 높다 +
-아/어/여지다); confirmed part of speech; more of the lemma written, then less of the stem rewritten
by its own sound change (들다 before 듣다 in 들어); the stem shape's usual class before a rarer one; fewer 하게체 and 하오체 endings (먹게 is
the connective first); a predicate before a noun with an unwritten copula, then before any noun; a
stem written as is before one whose vowel fused; then the lemma, the breakdown and the kinds of its
parts, so the order never depends on the search.

A reading that needs the next word can be an accident of spelling, so the first word is also read by
itself (`FirstWord.kt`). These readings rank as if they covered the first word only, after the others
that do:

| Text | Doubtful reading | Because |
|---|---|---|
| 비가 오는 | 비가다 + -아/어/여 오다 | the -아/어/여 leaves no letter, and 비가 is 비 + 가 (올라가 있다 stays: 올라 is itself a verb form) |
| 때도 있고 | 때다 + -아/어/여도 있다 | 때도 is 때 + 도 |
| 세 가지, 나는 한 번도 | 세다 + -아/어/여 가다, 나다 + -는 한 | the word is in a list of `lexicon.kg` |
| 막걸리가 없다 | 막걸다 + -(으)ㄹ 리가 없다 | the bound noun is not spaced, and 막걸리가 is 막걸리 + 가 |
| 얘기 시작해 | 얘 + -이- + -기 시작하다 | the copula is not written, and 얘기 is a word |
| 보러 왔다 | 보르다 + -아/어/여 오다 | 보러 is nonstandard for 보르다, standard for 보다 |

The installed dictionaries are asked only whether a word exists and, through the standard Yomitan
`rules` field (`v`, `adj`, `n`), what part of speech it is. Nothing else in them is read, so every
conjugation class a stem's shape allows is tried: 물어 is both 물다 and 묻다.

A stem in ㅡ takes 아 after ㅏ or ㅗ (아파, 고파) whatever else the dictionary holds. The other vowel
(아퍼, 손써) is read too, and is nonstandard unless the stem ends in a one-syllable verb the dictionary
has: 쓰다 in 손쓰다.

The `[conjugates like …]` lists in `lexicon.kg` are the exception: a listed word takes only its
listed class (돕다 is 도와, never 돕아 or 도워), plus the regular one where `[also regular]` says so.

## Opt-in tests

Some tests need a file or a quiet machine, so they run only when an environment variable is set:

| Variable | Test | What it does |
|---|---|---|
| `KO_PERF=1` | `PerformanceTest` | JVM time budget per case and for a long sentence |
| `KO_AUDIT=<endings.tsv>` | `CoverageAuditTest` | dictionary ending headwords the grammar cannot produce, minus `coverage_waivers.tsv`; report in `build/reports/ko-audit.txt` |
| `KO_CORPUS=<book.epub>` and `KO_DICT=<dictionary.zip>` | `CorpusTest` | words of a book the analyzer leaves unparsed, over a real dictionary; report in `build/reports/` |
