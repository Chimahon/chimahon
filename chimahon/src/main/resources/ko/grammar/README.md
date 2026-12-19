# Korean grammar for the morpheme analyzer

These files are the grammar the Korean "Morpheme analyzer" uses. They are written in learner
notation, and **the pattern is what the breakdown shows**: `먹어버렸습니다` is shown as
`먹다 + -아/어/여 버리다 + -았/었/였- + -(스)ㅂ니다`.

The analyzer never trusts a pattern blindly. It proposes a stem and a chain of lines, realizes the
chain forward with the sound rules in `Phonology.kt`, and keeps the parse only when the result is
exactly the input. A new line therefore cannot make the analyzer accept a misspelling; it can only
add readings for words it produces.

## Adding an ending

1. Add one line to the right file.
2. Add a row to `chimahon/src/test/resources/ko/cases.tsv` with a word that uses it and the
   expected breakdown.
3. Run `./gradlew :chimahon:testDebugUnitTest --tests "chimahon.dictionary.ko.*"`.
   `GrammarFileTest` checks the line parses; `RoundTripTest` runs it on every stem class.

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

## Line format

```
<pattern>   <kind> [attributes…]   "gloss"
```

`#` starts a comment. Columns need not line up.

### Kinds

| Kind | Meaning |
|---|---|
| `prefinal` | pre-final ending, written `-X-` |
| `final` | sentence-final ending |
| `conn` | connective ending |
| `adn` | adnominal ending (ends the word) |
| `nom` | nominalizer (the word continues as a noun) |
| `particle` | particle; needs a category |
| `quote` | direct-quote marker, after a whole sentence |
| `cons` | construction ending in a predicate or `(이)다` |
| `deriv` | derivational suffix |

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
| `X/Y` (particles) | X after a consonant, Y after a vowel | `이/가`, `와/과 … vc` |
| `{a\|b}` | alternatives; groups with the same options agree | `-(으)ㄹ{락\|랑} 말{락\|랑} 하다` |
| `{a\|b:tag}` | an alternative with a register | `-(으)ㄹ{게\|께:nonstd}` |
| `{a\|}` | optional text | `-(으)ㄴ 후{에\|}` |
| space | junction: the space may be dropped, and particles may stand in it | `-(으)ㄹ 수 {있다\|없다}` |
| `~` | a junction the standard spelling writes together: shown without a space, still accepts one and particles | `-(으)ㄹ 만~하다` |
| last word `…다` | the construction inflects like that predicate | `-고 싶다` |
| last word `X(이)다` | the construction ends in the copula | `-고 난리(이)다` |

"Present verb" means the predicate is a verb (or, except for `(ㄴ/는)`, an existential such as
있다) and no -았/었-, -겠-, -더- or -리- stands right before the ending.

### Junctions

A space in a pattern is a junction. The writer may leave the space out (`먹을수있다`), and may put
particles in it. Which particles depends on what is to the left:

- after a connective (`-아/어/여`, `-고`, `-지`, `-게`): 보조사 only — 잊어만 가다, 먹지는 않다 —
  and after `-지` also 을/를 (먹지를 않다);
- after a noun or nominalizer (`수`, `적`, `-기`): any particle — 갈 수도 있다, 먹은 적이 없다;
- after an adnominal (`-(으)ㄴ`, `-(으)ㄹ`): none.

Nothing lists the combinations. Write `~` instead of a space where the standard spelling joins the
words (`-는 척~하다`): the breakdown shows 척하다, and 척 하다 and 척을 하다 are still recognized.

### Attributes

| Attribute | Meaning |
|---|---|
| `해라` `해` `해요` `하게` `하오` `하십시오` | speech level |
| `decl` `q` `imp` `prop` `excl` `promise` `warn` | moods, joined with `\|` |
| `verb` `adj` `exist` | soft host condition: another category is allowed but flagged "cross-category" and ranked lower |
| `cop` | only directly after 이다 / 아니다 |
| `after:a,b` | only directly after these: pre-final keys (`시` `었` `었었` `겠` `리` `더`), `stem`, a lemma (`있다`, `이다` for the copula), `C` / `V` (host ends in a consonant / vowel), or `any`. Constructions default to `after:stem,시` |
| `not:a,b` | never directly after these |
| `는+:a,b` | use the 는 / 느 form after these pre-finals too (`먹었는데`) |
| `reg:colloq` `reg:north` `reg:archaic` `reg:nonstd` | register: accepted, labelled, ranked lower (see below) |
| `+요` / `-요` | allow / forbid 요 after it (default: 해-level finals and connectives take 요) |
| `contract:고하` | quotative: 고 may drop and 하 may fuse (간다고 해도 → 간대도) |
| `show:contracted` | show the contracted form as one part instead of the full construction |
| `ender` | particle: may also follow a sentence ender other than a 해 / 해요 form (했다만, 합니다만) |
| `order:N` | pre-final order |
| `case` `gen` `adv` `conj` `aux` `yo` `voc` | particle category |
| `vc` | particle pair written vowel form first |
| `min:N` | the host noun needs at least N syllables |
| `noun→verb\|adj\|adv`, `class=…`, `prefer:…` | derivation: result, conjugation class, a form that should also exist |

## Registers

A register says a form is outside today's standard. `archaic` is for obsolete forms and spellings:
-읍니다, -옵-, and -(으)리-, whose tag also keeps -리- from beating a modern reading before a vowel
ending (먹으려야). Written and literary forms that are still in use carry no tag: -노라, -노니,
-(느/으)니라, -(으)소서, (이)여, -거늘. `colloq` is for spoken spellings (-다구, ㄹ려고), `north`
for the North Korean standard (되여), and `nonstd` for common misspellings (되요, 할께).

## Particle stacking

At most three particles stack. `gen` (의), `yo` and `voc` end the word. A case or conjunctive
particle may start a stack or follow `adv` / `aux`; `adv` may follow `adv` or `aux` (에서처럼,
에게로); `aux` may follow anything but `gen` (에서도, 만으로는). After a vowel 는 and 를 may
contract to ㄴ and ㄹ (에겐, 뭘), flagged colloquial.

## lexicon.kg

```
hon-si    <lemmas>              stems whose final 시 is honorific (계세요)
exist     <lemmas>              existential predicates
copula    <lemmas>              이다, 아니다
defective <lemmas>              consonant endings only
class <class> <lemmas…>         a class no shape predicts: ㅂ오 (도와), 놓 (놔), ㅎ애 (이래);
                                *X is X and every word that ends in it (*곱다: 곱디곱다)
form <surface> = <lemma> <patterns…>    whole forms no rule makes (마 = 말다 -아/어/여)
contract <full> → <short>       spelling contractions across morphemes (지요 → 죠)
```

## Ranking

Parses are kept only if they reproduce the input. They are then ordered by: longer match; exact
headword; fewest penalties (cross-category 1; vocative 1; colloquial / North Korean 2; derived 2; a
derivation whose preferred form is missing 2; archaic 3; nonstandard 4); fewer morphemes, so a
compound comes before its parts (높아지다 before 높다 + -아/어/여지다); confirmed part of speech;
more of the lemma written, then less of the stem rewritten by its own sound change (들다 before 듣다
in 들어); the stem shape's usual class before a rarer one; a predicate before a noun with an
unwritten copula; then the lemma, so the order never depends on the search.

The installed dictionaries are asked only whether a word exists and, through the standard Yomitan
`rules` field (`v`, `adj`, `n`), what part of speech it is. Nothing else in them is read, so every
conjugation class a stem's shape allows is tried: 물어 is both 물다 and 묻다. The `class` facts in
`lexicon.kg` are the exception: a listed word takes its listed class and the regular one, never the
others its shape allows (돕다 is 도와, never 도워).

## Opt-in tests

Some tests need a file or a quiet machine, so they run only when an environment variable is set:

| Variable | Test | What it does |
|---|---|---|
| `KO_PERF=1` | `PerformanceTest` | JVM time budget per case and for a long sentence |
| `KO_AUDIT=<endings.tsv>` | `CoverageAuditTest` | dictionary ending headwords the grammar cannot produce, minus `coverage_waivers.tsv`; report in `build/reports/ko-audit.txt` |
| `KO_CORPUS=<book.epub>` and `KO_DICT=<dictionary.zip>` | `CorpusTest` | words of a book the analyzer leaves unparsed, over a real dictionary; report in `build/reports/` |
