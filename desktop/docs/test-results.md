# Small theory tests (2026-12-13)

Copies-only tests in `pc-port/work/` — `mihon/` untouched. Offline/cache-first;
no downloads beyond 19 KB of Maven metadata.

> **How to read this file.** §1–§18 are early theory/module proofs,
> §19–§24 are superseded demo-host history (QuickJS/Node experiments,
> `:uidemo`), §25–§32 are the path to the real app + generic extension
> flow, and sections 33-36 are the current production state (covers,
> real-viewer Compose/Skia reader, SSIV benchmark). Section 34 describes
> the superseded Compose pager shell; section 36 supersedes it. Current
> design is summarized in [architecture.md](architecture.md) - where
> older sections below disagree with architecture.md / sections 33-36,
> the latter win.

## 1. Native EPUB engine on desktop — PASS

`work/test-native-epub/` (copied `native_epub/src` + `stb_image.h`, tiny
generated `tiny.epub`, minimal main):

```
g++ 15.2 (MinGW) -std=c++20 -pthread
  src/{epub,xhtml,style,layout,fragment,font_engine,render,image}.cpp + main.cpp
  link: portable-renderer statics (libharfbuzz.a, libfreetype.a, libpng16.a, libzlibstatic.a)
        from tools/native-dictionary/out/portable-renderer/
run: title=Desktop Test Book spine=1
     chapter bytes=517 diagnostics=0 root=#document
     flow fragments=301 boxes=0 pages=1
     wrote out.png (valid PNG, 1,920,813 bytes; boxes drawn = none in fixture)
```

Proves: engine sources compile+run on desktop with zero edits and zero
Android APIs; HarfBuzz/FreeType shaping, XHTML parse, pagination all work.
Link needs `-pthread` + libpng (FreeType SFNT PNG refs in the existing
portable build). JNI bridge itself not compiled in this test (only
`android/log.h` shim would be added — see native-packages.md).

## 2. Voyager / Compose desktop availability — METADATA YES, RUNTIME NOT CACHED

- `voyager-navigator-1.1.0-beta03.module` exists on Maven Central (HTTP 200)
  with `desktopApiElements` variants — desktop artifacts are published.
- Local caches (`D:\.gradle`, `%USERPROFILE%\.m2`): only the Compose Gradle
  *plugin* jars; **no** CMP desktop runtime/Skiko, no Voyager desktop jars,
  no Coil desktop jars. A CMP compile test would need downloads — skipped
  per storage constraint; do it in CI or as a deliberate toolchain step.

## 3. Kotlin Tier-A slice compile — PASS (with cascade finding)

`work/test-tier-a/` — verbatim copies compiled offline via Maven kotlin
plugin 2.4.10 with cached deps only (stdlib, coroutines 1.11.0, okio-jvm
3.9.0, serialization-json 1.11.0, stub/source-api jars):

- ✅ Compiled: `tachiyomi.domain.chapter.model.Chapter` +
  `mihon.core.common.extensions.JsonObject` (EMPTY) + reader `ReaderItem` +
  `androidx.annotation.CallSuper` shim → BUILD SUCCESS.
- 🧱 Cascade (the real finding): reader model files interlink through
  `ReaderChapter` → domain `Chapter.toDbChapter()` → SQLDelight-generated
  `DbChapter` (data module codegen) + `ProgressListener` (platform-compat
  jar) + `logcat` (core/common). **Cherry-picking files does not work;
  modules must compile in dependency order** (domain → data → …), exactly
  as module-audit.md ranks them. Excluded-cascade copies retained in
  `test-tier-a/excluded-cascade/` as evidence.

## 4. Native EPUB JNI on desktop — PASS (both book shapes)

`work/test-native-epub/` + `work/test-jni/` (copies only; `mihon/` untouched):

- Built desktop `dictionary_core.dll` (3,533 KB) with MinGW g++:
  `native_epub_jni.cpp` (verbatim) + engine `src/*.cpp` (verbatim) +
  `android/log.h`→stderr shim header (new, ~30 lines, test glue only),
  linked against the already-built portable statics
  (libharfbuzz/libfreetype/libpng16/libzlibstatic from
  `tools/native-dictionary/out/portable-renderer/`). All
  `Java_chimahon_nativeepub_NativeEpub_*` exports present (objdump-verified).
- Java harness via verbatim `NativeEpub.kt` (hash-verified):
  - ZIP path: `openBook` → `openDocument(800×600, arial)` → `pageCount=1` →
    `renderPageInto` = 1,920,000 bytes, 16,486 non-white pixels,
    `caretAt` hit-test live; engine log via shim:
    `native page 0: 301 fragments, 301 glyphs, 44 masks, draw=2ms`.
    Rendered PNG inspected visually (heading + paragraphs correct).
  - Virtual path: `openExternal` + `setChapterOverride` →
    `search("Uniqueword123")` hit at offset 157 in override HTML, rendered
    (7,475 non-white pixels, different text) — the online-novel route works.

## 5. Domain desktop-target compile (Gradle copy) — MEASURED

`work/test-gradle-domain/proj/` — copied modules (domain, source-api,
core:common, core:archive, i18n*) with trimmed settings; `mihon/` untouched.

- Baseline (Android target, copied tree, offline): `:domain:compileDebugSources`
  **BUILD SUCCESS** (after copying `gradle.properties`).
- Desktop attempt (copied domain build converted to KMP
  `androidTarget()` + `jvm("desktop")`, sources unmoved in `src/main/java`
  wired into `commonMain`, desktop deps = baseline-built source-api/
  core-common jars):
  `:domain:compileKotlinDesktop` ran and measured: **442 error lines across
  76 files; 285/361 files clean (79%)**.
  - `StorageManager.kt` alone: 147 errors (UniFile/SAF surface).
  - logcat leaf: LogPriority 87 + logcat 64 + asLog 8 (one core/common
    desktop actual fixes most).
  - UniFile: 17 + createDirectory 15 + toUri 5 (predicted UniFile shim).
  - `android`/`Build`/`Context`/`Intent`/`Manifest`/`Environment`/
    `PackageManager`: ~49 (android.* leaf shims).
  - injekt (`uy` 8 + injectLazy 6 + Injekt 2), okhttp3 2: deps simply not
    declared for desktop in this experiment — trivial additions.
  - MR/i18n 7: needs moko JVM variant (module-audit item).
- Verdict: verbatim desktop compile of a full Chimahon module works at
  ~79% clean with failures concentrated in three known leaves (logcat,
  UniFile, android.os/content) — confirms the hybrid/KMP strategy
  quantitatively. Full module compiles (domain + core/common desktop
  actuals) are the next step, not file cherry-picking.

## 6. Domain desktop iteration — BUILD SUCCESS (442 → 0 errors)

Continued the §5 experiment on the copy (`work/test-gradle-domain/proj`):
converted copied `:domain` to KMP (`androidTarget` + `jvm("desktop")`,
sources moved unedited to `commonMain`), baseline `:data` also builds
offline in the copy (SQLDelight codegen cached). Desktop compile iterations:

| Iteration | Errors | Distinct files | What fixed it |
|---|---|---|---|
| 1 (deps only) | 442 | 76 | — |
| 2 (+logcat shim in commonMain, injekt/okhttp/platform-compat deps) | 101 | 10 | logcat pkg shim; correct injekt jars (spike patched); path fixes |
| 3 (+UniFile file-backed shim, Context/Uri ext shims, android leaf Java stubs, paging/immutable/compose-runtime/moko jars) | 29 | 5 | UniFile, Manifest/Activity/Intent/PM/Environment/Settings/DocumentsContract/ActivityCompat stubs |
| 4 (+Drawable, ActivityInfo.packageName, Immutable annotation shim, File.toUri ext) | **0** | — | **`:domain:compileKotlinDesktop` BUILD SUCCESS** |

Notes: classic AGP+KMP didn't pick up `desktopMain/kotlin` sources (Java
stubs there worked; Kotlin exts had to live in `commonMain` for this test —
production fix is the AGP KMP library plugin). Remaining production work
for domain-desktop: move test shims to proper desktop actuals in
core/common, moko JVM variant for MR (LibraryGroup), paging-common JVM.

## 7. ReaderViewModel slice compile — closure finding (expected fail)

`work/test-reader-vm/`: copied `ReaderViewModel` + model/loader + app
data/cache|download|saver|ocr + util/chapter|storage + ui/dictionary +
stats sheet, compiled via Maven kotlin against desktop-domain jar +
baseline jars. Result: 15,730 errors in 66 files — the VM's surface pulls
the **whole app-module data layer** (eu.kanade.domain.* app shims,
data.ocr managers, ui.dictionary compose UI, exh.*, lifecycle-viewmodel)
plus jvm-target mismatches. Conclusion (consistent with module-audit):
the VM cannot be cherry-picked; it compiles when the **app module is
re-rooted as `:app-desktop`** with domain/data/core-common desktop
artifacts as dependencies. The domain-desktop success (§6) is the
foundation that makes that step mechanical.

## 8. SSIV (SubsamplingScaleImageView) on desktop via AWT shims — PASS

`work/test-ssiv/` — real SSIV classes.jar (tachiyomi fork AAR from Gradle
cache, 57 KB) run unmodified on desktop JVM against a hand-written
`android.*` shim jar (48 KB, `shims-src/`), backed by AWT/SwingPanel-free
standalone `View` + `Graphics2D` Canvas + ImageIO region decoding
(`tachiyomi.decoder.ImageDecoder` shim). No SSIV code changed, no
replacement library.

- Surface measured first (javap constant-pool scan of all SSIV classes):
  ~25 android classes (View, MotionEvent, GestureDetector, Bitmap, Canvas,
  Paint, Matrix, Rect/RectF/Point/PointF, AsyncTask, Handler/Message,
  Context/Resources/AssetManager/ContentResolver/TypedArray, Uri,
  DisplayMetrics, Log, TypedValue, Build). Inherited View calls discovered
  at runtime and shimmed iteratively: padding getters, getResources.
- Harness (`Main.java`): tall fixture 1600×9000 → `setImage(ImageSource.bitmap)`
  → `setSize(800×600)` → draw via shim Canvas to PNG (480,000 non-white px,
  full coverage). Coordinate proof: `sourceToViewCoord(400,3000)` →
  `(80,1500)` → roundtrip exact `(400,3000)`; `visibleFileRect` sane.
  `setScaleAndCenter(2.0)` clamped to min-scale (0.0667) in this bare
  harness (no measure/layout pass) — embedding must drive measure/layout
  properly (early harness assumption; current product uses the reader
  `ReaderActivity` host + Compose/Skia surface, §36).
- AsyncTask shim runs inline (deterministic tiles); Handler via daemon
  scheduler. GestureDetector shim is mouse-first single-pointer (product
  input translation via Swing mouse events into MotionEvent).

Verdict: SSIV-direct is feasible with a bounded shim set (~35 small files,
48 KB jar) — ReaderPageImageView/OcrSubsamplingImageView can sit on the
real SSIV with their OCR coordinate behaviour intact. This supersedes the
panpf/Landscapist alternative for the manga reader leaf.

## 9. DirectionalViewPager container shim — PASS (incl. Chimahon reflection)

`work/test-ssiv/` (shims extended: ViewGroup, Scroller, VelocityTracker,
ViewConfiguration, DataSetObserver, Parcelable/Parcel, PagerAdapter,
ViewPager facade, DirectionalViewPager engine):

- `PagerTest`: SSIV pages (3 regions of the tall fixture) in horizontal
  DirectionalViewPager: populate window, `setCurrentItem(1,false)` →
  selected callback + draw; smooth `setCurrentItem(2,true)` settles in
  36 computeScroll frames (state 2→0, scrollX=1600); vertical pager
  scrollY=600 at page 1. All draws full-coverage, screenshots verified.
- Chimahon `Pager.kt` reflection compatibility proven: shim
  `DirectionalViewPager` declares its own `mScroller` (plus `mTouchSlop`,
  `mMinimumVelocity`, `mFlingDistance`); reflection swap to a duration-0
  Scroller subclass (exact e-ink pattern from Pager.kt) makes
  `setCurrentItem(0,true)` land instantly (scrollX=0 after one
  computeScroll, state 2→0) — requiring Android Scroller semantics fix:
  duration-0 scrolls snap on first computeScrollOffset(), not in startScroll.
- Chimahon's own `Pager.kt`/`PagerViewer`/`ViewPagerAdapter` are therefore
  expected to compile+run verbatim on this shim set (full-file compile is
  part of :app-desktop integration, not this isolated test).

Next container: RecyclerView + LinearLayoutManager shim for webtoon
(WebtoonLayoutManager is Chimahon source and rides on top verbatim).

## 10. Webtoon container (RecyclerView shim + Chimahon classes verbatim) — PASS

`work/test-ssiv/` shims extended with `RecyclerView` + `LinearLayoutManager`
(+ `OrientationHelper`/bound-check callbacks, `ValueAnimator`/`AnimatorSet`
for Chimahon's zoom animations, `SystemClock`, `View` translation/scale/
pivot semantics — Android-exact: `x = translationX + left`, scale around pivot).

- Shim-only harness: SSIV pages in RecyclerView — initial first/last = 0/0,
  `scrollToPosition(1)` → 1/1 (offset 1500 = page height at 800 wide),
  smooth settle to page 2 with onScrolled ticks then IDLE; page recycling
  window attaches 1–2 holders (page height 1500 > viewport 600).
- **Verbatim compile**: Chimahon's `WebtoonLayoutManager.kt` +
  `WebtoonRecyclerView.kt` + `GestureDetectorWithLongTap.kt` (copies in
  `work/test-webtoon-compile/`) compile **unmodified** against the shims
  (BUILD SUCCESS after adding only `View.x/y/scale*`, animator interpolator
  propagation, `ViewConfiguration` static timeouts, `MotionEvent.findPointerIndex`).
- **Runtime with Chimahon's own classes**: initial first/last/lastEnd =
  0/0/−1 (lastEnd −1 is correct per Chimahon logic for an oversized first
  item), scrollToPosition(1) → 1/1/0 attached=2, smooth to 2 → 2/2/2
  attached=1; renders pixel-identical (nonWhite=480000) to shim-only run.

Comparison pager vs webtoon (same SSIV pages): pager scrolls by page-width
(800) with selected-page callbacks; webtoon scrolls by content offset
(1500/page) with visible-range tracking — both containers now run
Chimahon's viewer logic verbatim on desktop shims. Remaining viewer work:
`WebtoonViewer`/`PagerViewer` full compile (needs app R/ReaderActivity
boundary stubs + presentation layer), then :app-desktop integration.

## 11. Real online pages in both containers — PASS

`work/test-ssiv/real-pages/` (downloaded via curl with browser UA):
AsuraScans Damn Reincarnation ch.104 page 1 (1532×1024 WebP, CDN URL from
spike logs) + AquaManga Magic Emperor ch.944 pages 01–06 (800×1497 WebP).
WebP transcoded to JPG via PIL for JDK ImageIO (desktop SSIV decoder shim).

- **Webtoon** (`WebtoonDemo`, shim RecyclerView+LinearLM+SSIV): items =
  [Asura, Aqua01, Aqua02] — initial first/last 0/1 attached=2 (Asura strip
  535px + Aqua strip below), `scrollToPosition(1)` → 1/1, smooth to 2 →
  2/2 attached=1. Real artwork scrolling, positions correct.
- **Pager** (`PagerDemo`, shim DirectionalViewPager+SSIV): Aqua03/04/05
  full pages — instant page 1 (scrollX=800), smooth settle page 2
  (scrollX=1600), onPageSelected callbacks fired. Screenshots verified.
- Fix found by real run: `Canvas.getMaximumBitmapWidth/Height` are
  *instance* methods in SSIV's bytecode (static declaration caused
  IncompatibleClassChangeError) — shim corrected.

## Environment notes

## 12. SSIV blank-render root cause found + fixed (Matrix shim)

Live `ReaderDemo` + headless `WebtoonDemo`/`PagerDemo` rendered solid
black/(238,238,238) despite SSIV state healthy (`bitmap=true
readySent=true isBaseLayerReady()=true`, scale/sWidth correct). Bytecode
+ paint-logging showed SSIV *was* calling `drawBitmap(Bitmap, Matrix,
Paint)` with alpha 255 and sane scales — but matrices were degenerate.

Two bugs in the shim `android.graphics.Matrix` (`work/test-ssiv/shims-src`):

1. `post*` concatenation order inverted vs Android (AWT
   `scale/translate/rotate` concatenate T*Op; Android `post*` is Op*M) —
   fixed by using `preConcatenate` for `postTranslate/postScale/postRotate`.
2. `setPolyToPoly` had `c`/`d` formulas swapped and coefficients passed
   transposed to `AffineTransform.setTransform` — fixed; point-map test
   (`MatrixTest2`) now exact: quad centre (256,256)→(228,178).

After fix: matrices print `[[0.52,0,0],[0,0.52,0]]` (non-degenerate);
headless demos produce real artwork (webtoon-0: 72,641 unique colours;
pager-0: 28,472; screenshots visually verified). `ReaderDemo` switched
from `ImageSource.bitmap()` (the fork's `reset()` recycles the source
bitmap — production Chimahon uses uri/stream sources, never bitmap) to
the production `ImageSource.uri()` path. Debug paint/draw logging
removed from shims. Live demo relaunched (single instance, window
“Chimahon Reader Demo — SSIV on desktop shims”, foreground-verified via
`PrintWindow` + `CopyFromScreen`: 83k unique colours, real Asura page
visible). Controls: drag/wheel scroll (webtoon), wheel/arrows page
(pager), `< Prev`/`Next >`, `Webtoon`/`Pager` buttons, double-click zoom.

## 13. Zoom / double-click / quality / one-slice fixes (live-verified)

User report on §12 demo: zoom + double-click dead, artwork quality bad,
webtoon not one slice. Root causes (all shim/harness side, SSIV untouched):

1. **Sizing (`maxScale=0.6` clamp):** SSIV default `minimumDpi=160` derives
   `maxScale=96/160=0.6`, clamping fit scale → letterboxed pages. Production
   (`ReaderPageImageView.setNonAnimatedImage`) sets `setMinimumDpi(1)` and
   webtoon `minimumScaleType=SCALE_TYPE_FIT_WIDTH` (`WebtoonPageHolder`).
   Probe: default CENTER_INSIDE scale=0.6 vs FIT_WIDTH+minDpi(1) scale=1.105
   (exact fit-width). Demo/headless demos updated to production config.
2. **Zoom setup never applied:** production `setupZoom` sets
   `maxScale=fit*5`, `doubleTapZoomScale=fit*2` in `onReady`. Demo now does
   the same after first draw (shim AsyncTask is inline, so onReady fires at
   bind with scale=0 — configure-on-first-paint instead; record for product
   embedding). Manual demo `toggleZoom` (absolute 2.0, wrong coords in pager)
   removed — SSIV's own double-tap is the production path.
3. **Touch dispatch missing:** shim `ViewGroup` never forwarded touches to
   children; containers swallowed DOWN/MOVE in their own `onTouchEvent`, so
   SSIV gestures (double-tap/pan/fling) never fired in either mode. Added
   Android-faithful `ViewGroup.dispatchTouchEvent` (hit-test → child-local
   coords → intercept-on-MOVE → CANCEL) + slop/zoom-aware intercepts in shim
   `RecyclerView`/`DirectionalViewPager` (zoomed SSIV keeps pan gesture;
   production uses Chimahon's own `WebtoonRecyclerView` verbatim instead).
4. **No repaint frames:** shim `View.invalidate()` was a no-op; this fork's
   `setScaleAndCenter` only stores pending scale applied on draw, and zoom
   animation advances per invalidate+draw. Added host hooks
   (`View.setInvalidateHook` → panel repaint; `setLayoutHook` → guarded
   webtoon-only relayout — pager relayout would recreate pages/wipe zoom).
5. **Quality:** AWT `Graphics2D` default interpolation is nearest-neighbour;
   shim `Canvas` now sets bicubic interpolation + render quality.

Verification (live window, synthetic Win32 mouse events, `PrintWindow`
captures): double-click zoom-in changed 521,050 panel px (2× crop at click
point, smooth); second double-click toggled back to fit; drag-up scrolled
the webtoon continuously with next strip flowing in full-width (569,835 px
changed); headless `WebtoonDemo` strip fills edge-to-edge. Probe test:
`work/test-ssiv/testsrc/ProbeTest.java`.

## 14. Desktop module compiles: core:common + source-api + data — BUILD SUCCESS

Bulk scripted conversion on the Gradle **copy** (`work/test-gradle-domain/proj`),
same pattern as §6 domain (442 → 0). `mihon/` untouched. Iterations measured
with `analyze-log.py` (`work/test-gradle-domain/`):

| Module | Errors path | Key bulk moves |
|---|---|---|
| `:core:common` | 945 → 707 → 160 → 27 → **0** | sources moved to `commonMain` (67 kt); cache AAR `classes.jar` extraction (`extract-cache-libs.py`: rxjava, preference, UniFile, libarchive, quickjs-kt, image-decoder, xlog, exifinterface, okhttp extras, torrentserver, core-ktx, moko, jspecify); SDK `android.jar` compileOnly; relative-path depth fixes (`../../i18n`, `../../../../spike-teavm`) |
| `:source-api` | 618 → 6 → 3 → **0** | existing KMP + added `jvm("desktop")`; Android-only deps (i18n, injekt, Compose) → androidMain, desktopMain baseline/file jars; `@Stable` shim in commonMain (desktopMain/kotlin not picked up by `mihon.library` convention — known §6 issue); desktop actuals for `PreferenceScreen` typealiases + `awaitSingle` under `desktopMain/java`; explicit `dependsOn(:core:common:compileKotlinDesktop)` (file-dep race) |
| `:data` | 125 → 4 → **0** | AGP library → KMP (`androidTarget` + `jvm("desktop")`); SQLDelight block to top level; **JDBC sqlite-driver replaces Android driver**; LiteRT compile jars (`litert-api` carries `com.google.ai.edge.litert.*`; plain `litert` AAR has only legacy TFLite classes); sources `src/main/java` → `commonMain` |

Desktop class counts: domain 811, core:common 189, source-api 327, data 1304.
**Caveat (unchanged):** compiles run against SDK `android.jar` compile stubs +
extracted Android-variant jars. Runtime Android leaves (Context,
SharedPreferences, WebView bridge) still need real implementations in the
product embedding — see §15 for the parts already running for real.

## 15. Runtime wiring + extension browse proof (manga-first order)

Per user direction: extensions list + browsing **before** novel reader.

- **Data runtime PASS** (`:runtime-test` module in the copy): `Database` +
  `AnimeDatabase` instantiated exactly like Chimahon's `AppModule` (same
  column adapters) but on `JdbcSqliteDriver(IN_MEMORY)`; schemas created,
  `insertNetworkManga` + `getAllManga`/`getMangaByUrlAndSource` roundtrip
  verified (title/author/genre/source read back). Runtime classpath uses the
  AWT `android.*` shim jar for Log/Context leaves instead of throwing
  `android.jar` stubs; okio pinned to cached 3.17.0 offline.
- **Extension host browse PASS** (current TeaVM artifact, Node bridge):
  `SOURCE Asura Scans … → POPULAR count=20 → DETAILS … → CHAPTERS count=105
  → PAGES count=25 → IMAGE fetch 200 → SPIKE OK` (`run-browse-proof.log`).
- **Desktop browse prototype PASS** (`work/test-ssiv/testsrc/BrowseDemo.java`,
  Swing stand-in for `:app-desktop` since CMP runtime downloads are deferred):
  scans `work/*.jar` extension JARs (entries under `keiyoushi/source/`) →
  lists 6 extensions; Load runs the TeaVM host and populates popular/details/
  chapters/pages panes in the live window (screenshot-verified, `SPIKE OK`);
  Open reader launches the proven SSIV `ReaderDemo`.
  Note: synthetic clicks must hit the button centre (rel. y≈54); first-paint
  of a fresh Swing window may need one real mouse event to appear in
  screenshots (DWM surface lag).

Next for fully-working manga: Compose `:app-desktop` browse screens over the
desktop `:data`/`:source-api` + in-process QuickJS extension host (replacing
the Node bridge), then verbatim reader viewers, novel last.

## 16. App module (Compose UI) desktop compile — BUILD SUCCESS

Copied `mihon/app/src/main/java` (1,593 Kotlin files, untouched) to
`work/test-gradle-domain/proj/appdesktop/src/commonMain`, KMP `jvm("desktop")`
+ Compose compiler plugin, offline AAR class jars, SDK android.jar compileOnly.
Bulk iterations (scripted analyze per log):

| Iter | Errors | Files | What unblocked it |
|---|---|---|---|
| 1 | 32,687 | 880 | initial wiring (Parcelize dropped — needs Android extensions) |
| 2 | 12,570 | 561 | Kotlin `R`/`BuildConfig`/binding stubs, baseline module jars |
| 3 | 5,982 | 272 | fragment, navigationevent, glance, work, haze, markdown, media deps |
| 4 | 2,387 | 104 | datastore-prefs-core, mediarouter, play-services cast, markdown-compose, xmlutil real module |
| 5 | 1,220 | 81 | databinding stubs v2, archive jar, sqldelight android driver |
| 6-9 | 852→140 | 71→37 | typed binding fields, xlog, real xmlutil/markdown modules (stubs removed), woong grid |
| 10-14 | 140→98→…→2,097 | 37→62 | **critical**: duplicate `androidx.core` 1.17+1.18 on classpath broke every Activity supertype; aligned all modules on 1.18 |
| 15-23 | 60→24→18 | 15→5 | binding types from real layout XMLs, torrentserver, appcompat(-resources), biometric-ktx, livedata, cardview, work-ktx |
| 24 | 44 | 2 | RecyclerView-typed binding roots, MaterialCardView/ImageButton members |
| 25 | 2 | 1 | ImageButton.drawable, MaterialCardView |
| 26 | ICE | 1 | Kotlin IR-lowering ICE in `NovelSourceManager.kt` — root cause: the 9 `source-api/src/main/java` sourcenovel files had been duplicated into appdesktop (two `NovelsPageSource` types) |
| 27 | **0** | — | moved sourcenovel files into `:source-api` `commonMain`, **BUILD SUCCESSFUL** |

Verdict: Chimahon's entire Compose UI, ViewModels, reader (SSIV viewers),
player, settings and screens compile **verbatim** for desktop. Stubs are
enumerated with rationale in `docs/stub-registry.md`; the only ones that remain
are build-generated symbols (R, BuildConfig, ViewBinding, AIDL) and Android-only
leaves that need real desktop actuals in product code. Real published modules
replace stubs wherever the cache allowed (xmlutil, markdown, fragment, coroutines).

## 17. Desktop UI preview runnable — screenshots captured

`:uidemo` (new module in the copy, Compose Multiplatform 1.12.2 desktop) — **preview
harness only, not product UI**; layout is demo glue, to be deleted once Chimahon's
real screens run. Screens verified live (window 1180×780, synthetic clicks):

- **Extensions** — 6 real JARs found in `work/`, labelled with source/lang.
- **Browse** — Asura Scans popular from the real TeaVM host: 20 titles, real
  covers. Covers are WebP; JDK ImageIO cannot decode WebP, so
  `fetch-covers.py` pre-converts them to JPEG (`covers/manifest.txt`) — production
  uses the Coil/Android-ish decoder path instead.
- **Details** — real metadata line (author, descLen, genres) + real chapter list.
- **Reader** — unmodified SSIV embedded via `SwingPanel`: fit-width webtoon,
  drag scroll, double-click zoom.

Theme colors copied from `eu.kanade.presentation.theme.colorscheme.TachiyomiColorScheme`
(exact ARGB values) so the preview matches Chimahon's default look. Real
`TachiyomiTheme` composable needs Injekt/UiPreferences, deferred to product wiring.

Toolchain notes learned: Compose Desktop app module needs
`kotlinx-coroutines-swing` (Main dispatcher); the *version catalog named
`compose`* collides with the CMP plugin's `compose` extension — renamed to
`candroidx` in the copy. Avoid mixing file-jar okio with module resolution.

Screenshots: `work/test-gradle-domain/shot-{extensions,browse2,details2,reader}.png`;
tour scripts `ui-tour.ps1` / `ui-tour2.ps1`.

## 18. End-to-end browse → read with real chapter pages — PASS

`:uidemo` flow completed and verified live (screenshots in
`work/test-gradle-domain/shot-details4.png`, `shot-read4.png`, `shot-read5.png`):

1. **Browse** → real popular grid (20 titles/covers).
2. **Details** → real metadata + 25 chapter list; “Read now” enabled only when
   the host returned page URLs.
3. **Read now** → downloads all **25 real chapter pages** (WebP) through
   `PageCache` (PIL conversion to JPEG since JDK ImageIO lacks WebP), then the
   unmodified SSIV renders them with fit-width webtoon layout.
4. **Drag scroll** verified (page 1 scrolls out, page 2 white area enters).

Parser fix found by the check: Teavm harness prints `PAGE: <empty> | <image>`,
so `lastIndexOf(" | ")` returned 0 and every page was dropped — now split-based.

Known caveat: double-tap zoom is verified in the standalone SSIV harness
(`ReaderDemo`, 521k pixels changed) but did **not** re-trigger inside this
Compose `SwingPanel` embedding; scroll works there. Treat as an embedding detail
to fix when wiring the real reader, not an SSIV problem.

Demo-only substitutions in this flow: Node subprocess host (product: in-process
QuickJS), PIL page conversion (product: Chimahon decoder path), local cover
cache. None are product code.

## 19. In-process QuickJS extension host — partially working (popular→chapters) [SUPERSEDED]

> History only: this QuickJS/Node demo-host experiment was replaced by the
> embedded Rhino 1.9.3 host in `apprun` (see architecture.md). Kept for the
> record; do not treat the QuickJS/Node fallback design as current.

`quickjs-jvm` (dokar3) ships `jni/windows_x64/libquickjs.dll`, so the TeaVM
module runs **inside the process** — no Node, no external server. Harness:
`uidemo/JsHost.kt` + bridges `__chimahon_http` (HttpURLConnection, same
`{code,message,protocol,headers,bodyBase64}` contract), `__chimahon_webview_solve`
(returns `ok:false`), `__chimahon_resource`, `__chimahon_bitmap_*`.

Works (verified, `js-smoke4.log`): module load, `SOURCE`, `POPULAR count=20`,
all `MANGA/COVER` lines, `DETAILS`, `CHAPTERS count=105`.
Fails later: **page-list stage stalls inside the synchronous `evaluate`**, even
with `awaitAsyncJobs=false` plus a queued-`setTimeout` pump (`__pump`), and with
`navigator`/`performance`/`location` globals supplied (TeaVM needs
`navigator.hardwareConcurrency` ≥ 1 — fixed an executor crash). The Node bridge
completes the same stage, so this is a host-runtime gap (async job pumping), not
an extension problem.

Decision: Node stays the demo default; in-process is opt-in
(`CHIMAHON_JS_HOST=inproc`) and is the right product direction (a proper
QuickJS host runs its own job loop, which this binding does not expose).

## 20. Real-screens runnable module (`:apprun`) — landscape measured, blocked on app shell

`:apprun` compiles the **same** app sources as `:appdesktop` (srcDir reference,
zero copies) against **Compose Multiplatform desktop** + desktop shims, i.e. the
actual path to running Chimahon's screens. Iterations:

| Step | Errors | What moved it |
|---|---|---|
| 1 | 37,538 | initial wiring; missing i18n/Voyager/runtime deps |
| 2 | 24,026 | + i18n jars, Voyager desktop, Coil 3 JVM, compose runtime |
| 3 | 11,974 | + SDK `android.jar` compileOnly (collapsed Context/Build groups) |
| 4 | 11,308 | + desktop shims: `LocalContext`, `AndroidView`, `BackHandler` |

Remaining error mass is **not** UI code: `MPVLib` (player), `glance` (widgets),
PagingSource supertypes, Cast/GMS, Drive, dictionary/OCR, `ScreenLookupService`,
`NotificationReceiver`, `ReaderActivity`/`PlayerActivity` (Android activities),
plus `File.root`-style hidden APIs. Running the real Browse/Home screens requires
porting the **app shell + DI** (`AppModule`, `MainActivity` navigation host,
activity/lifecycle owners) and excluding Android-only subsystems — a directed
task, not a compile-shim exercise. Recorded as remaining work; `:apprun` stays in
the experiment tree as the measured starting point.

Still verified green after all today's changes:
`:appdesktop:compileKotlinDesktop` + `:runtime-test:run` → BUILD SUCCESSFUL,
`RUNTIME OK` (`verify-final.log`).

## 21. Novel reader on desktop (native EPUB) — running [demo history]

> `:uidemo` demo history; the module was removed in §25. Kept for the
> native-engine evidence only.

`uidemo` gained a **Novel** tab driven by Chimahon's verbatim `NativeEpub.kt`
(copied only into the demo module) against the previously built
`dictionary_core.dll` (JNI, MinGW):

- `openBook(tiny.epub)` → `openDocument(820×1100, Arial, scale 1.0, lineHeight 1.4)`
  → `pageCount` → `renderPageInto(direct ByteBuffer)` → Compose `Image`.
- Verified live: status shows `sample.epub · spine 0 · 1 page(s)`, the page
  renders the real XHTML text (heading + 2 paragraphs) — screenshot
  `shot-novel4.png` / `shot-novel7.png`; `novel-page0.png` written by the app.
- Run config needs `-Djava.library.path=.../test-native-epub` (set in the demo
  build), because `NativeEpub` loads `dictionary_core`.

Open detail: the engine's colour convention differs between its canvas fill
(RRGGBBAA bytes) and glyph blending, so the demo's `textColor` argument renders
tinted instead of near-black. Text is fully legible and pagination is correct;
the product passes colours through Chimahon's own `openDocument` call sites, so
this is a demo-glue mismatch to align when the real novel screen is wired, not a
renderer defect.

## 22. Multi-extension browse+read verified; novel colour fixed

**Second extension end-to-end.** Transpiled `eu.kanade.tachiyomi.extension.en.aquamanga.jar`
through the full patch→TeaVM→host pipeline (`run-extension.ps1`): `SOURCE Aqua Manga`,
popular list, `CHAPTERS`, `PAGES 41`, image fetch 200 → `SPIKE OK`. Then the desktop
app, with that artifact staged, showed **Aqua Manga** source (`aquamanga.io`) with
its real popular grid and covers, opened *Magic Emperor* details, and read
**Chapter 944 — 41 pages** of real artwork (`shot-aqua.png`, `shot-aqua2.png`,
`shot-aqua-read.png`). Two different extensions now run through the same host.

**Cover/Page caches made extension-agnostic** (`ImageCache`): on-demand download
with browser UA + WebP→JPEG via PIL, keyed by URL hash, shared by covers and
chapter pages. Removes the Asura-only manifest dependency; 65 images cached after
the Aqua run.

**Novel colour convention proven by experiment** (`NovelSmoke`, headless):
engine buffer is **RGBA bytes**; `textColor`/`backgroundColor` are **ARGB ints**
(as Chimahon's `NativeReaderSettings` uses). With `argb 0xFF1B1B1F` + RGBA byte
readout the glyph pixels are exactly `(27,27,31)`; earlier tints were my wrong
int packing (missing alpha / swapped channels). Novel screen now renders
Chimahon-correct colours (`shot-novel8.png`).

## 23. In-process host is now the default (no Node) + CF fallback cache [SUPERSEDED]

> Superseded by the single embedded-Rhino host (no Node fallback cache).
> The `host-modes.txt` watchdog design below is history, not current code.

- With AquaManga staged, the **in-process QuickJS host completes the whole
  flow**: popular → details → chapters → **PAGES 41** → `SPIKE OK` in 18.4 s
  (`js-smoke9.log`), and the desktop app then browsed and read *Magic Emperor*
  ch. 944 **with no Node process spawned** (`shot-inproc.png`,
  `shot-inproc-read.png`; process check found none).
- The former "page stage stall" is **Asura-specific**: its page flow needs the
  Cloudflare/browser transport, which only the Node host has. Not a general
  QuickJS failure.
- Host selection is automatic with a **watchdog + cache**: in-process is tried
  first (75 s bound); on timeout/empty result the Node host runs and the
  artifact SHA-256 is recorded in `host-modes.txt` (`<hash>=node`), so later runs
  skip the probe. Verified: Asura staged → fallback load, then a second launch
  took the cached `node` path (`shot-fallback.png`, `shot-cachedmode.png`).

Net: extensions that don't need a browser run fully in-process; Cloudflare
ones transparently use the browser-capable host and remember that choice.

## 24. Extension management: 6 bundles cached, in-app switching verified [demo history]

> `:uidemo` demo history (ext-bundles/ switching UI). Current install flow
> is the real Extensions screen → canonical `~/.chimahon-desktop/files/exts/`
> bundles (§31).

Transpiled **all six installed extensions** once into
`work/test-gradle-domain/ext-bundles/<name>/` (`classes.js` + `patched.jar` +
extracted resources; sizes 2.7–3.8 MB each): asurascans, aquamanga,
leercapitulo, mangasin, mangadex, amebamanga.

Headless verification per bundle (`:uidemo:smoke --args <bundle>`):

| Bundle | Host used | Result |
|---|---|---|
| aquamanga | in-process | manga=24 chapters=25 **pages=41** ok=true (18.0 s) |
| leercapitulo | node (timeout→fallback) | manga=20 chapters=25 pages=25 ok=true (79.5 s) |
| mangasin | node (fallback) | manga=20 chapters=25 pages=25 ok=true (6.3 s) |
| mangadex (all) | node (fallback) | manga=20 chapters=25 pages=25 ok=true (6.3 s) |
| asurascans | node (cached) | previously verified |
| amebamanga | in-process | manga=50 chapters=9 **pages=0 ok=false** — bundle-specific page failure, recorded |

Host choice cached per bundle hash in `host-modes.txt`; in-process is used when
the bundle can complete without a browser transport.

**In-app switching works**: Extensions tab lists the six bundles with the active
one highlighted; clicking "use" and returning to Browse loads that extension
(screenshot `shot-bundles.png`, `shot-switched.png` — AquaManga grid after
switching from Asura, no restart, no re-transpile). Known cosmetic gap: the JS
host does not capture the first `SOURCE` line (TeaVM stdout wrapper), so Browse
falls back to showing the bundle name in-process.

## 25. Demo removed; real app module `:apprun` at 24 errors (from 37,538)

`:uidemo` deleted (module + settings entry). The real deliverable is now
`:apprun`: it compiles the **actual Chimahon sources** (srcDir reference to
`:appdesktop`, zero copies) against **Compose Multiplatform desktop**, with
Android AARs replaced by 130 desktop/JVM jars plus SDK stubs.

Progress: 37,538 → 24,026 → 11,974 → 11,308 → 654 → 266 → 166 → 111 → 59 → 47 →
**24 errors in 17 files**. Remaining errors are platform-API differences, not
missing app code:

- **Dialog/window semantics** (5): `DialogProperties(decorFitsSystemWindows=…)`
  (AdaptiveSheet, cover/image dialogs, PlayerDialog) and
  `DialogWindowProvider.window` (ReaderSettingsDialog).
- **EHentai rating bar** (4): `gowtham.ComposeStars` / `RatingBarStyle`.
- **Android text metrics** (2): `TextStyle(includeFontPadding=…)` in
  ChapterOcrIndicator.
- **Clipboard** (2): `ClipData.toClipEntry` (TrackerSearch).
- **Activity results** (1): launcher must be `ManagedActivityResultLauncher`.
- **Materialkolor experimental opt-in** (1) in TachiyomiTheme.
- **Misc** (9): CssFilterSupport / DictionaryEntryCompose / DictionaryRenderPreparation,
  ReaderProgressIndicator/ReaderTransitionView `AbstractComposeView` details.

These are the seams where the desktop shell must make product decisions
(dialog/window host, text metrics, clipboard, file pickers) rather than
mechanical shims — recorded here so the next pass starts from facts.

Shims added this step live only in `apprun/src/shims`: `AbstractComposeView`,
`ComposeView`, `ViewCompositionStrategy`, `LocalBackgroundTextMeasurementExecutor`,
`stringResource/painterResource/vectorResource/imageResource`, `toBitmap`,
`Bitmap.asImageBitmap`, `LocalView/LocalResources/LocalConfiguration`,
`BackHandler`, `AndroidView`, `rememberLauncherForActivityResult`,
`animateFloatingActionButton`, `SmallExtendedFloatingActionButton`,
`AnimatedImageVector`/`rememberAnimatedVectorPainter`.

Nothing here is Chimahon app code; all shims are platform/library adapters and
each has a named production replacement.

## 26. Real Chimahon screen running on desktop (first real UI)

- **`:apprun` reaches 0 errors** after excluding nothing and adding the remaining
  desktop-side shims (factory-function shadows for `DialogProperties`,
  `PlatformTextStyle`, `ImageBitmap.imageResource`, `LocalView/Resources`,
  `RenderEffect` bridge, `AbstractComposeView`, `toClipEntry`,
  `DialogWindowProvider`, reflexive `ManagedActivityResultLauncher`, Material3
  expressive shims, `vectorResource/painterResource/stringResource`).
- **New runtime leaf module `:desktopand`** (Java, no Android jars): `Context`,
  `DesktopContext`, `SharedPreferences` (file-backed), `Resources`,
  `Configuration`, `Intent`, `ContentResolver`, `Log`, `Build`, `Bundle`,
  `Uri`, `DisplayMetrics`, `PackageManager`, `Parcelable/Parcel`,
  `Looper`, `Trace`, `SystemClock`.
- **First boot** (`:apprun:desktopRun`): real `CrashScreen` from
  `eu.kanade.presentation.crash` inside real `TachiyomiPreviewTheme`, window
  “Chimahon Desktop — real UI” — screenshot `shot-real-ui.png`.
- Runtime classpath split: Android lifecycle/activity/savedstate AARs are
  `compileOnly` (CMP ships desktop variants: `savedstate-desktop-1.4.0`,
  lifecycle desktop); `platform-compat.jar` (spike) removed from domain/core
  sources because its `android.content.Context` **interface** shadowed the
  runtime class; `:domain` made pure KMP (androidTarget removed) and given
  real `androidx.activity`/`core` jars; demo-only `ssiv-shims.jar` replaced by
  the real `DirectionalViewPager` AAR.

Known gaps visible in the screenshot: text inside buttons is blank because the
runtime `Resources.getString` returns `""` (R ids are stubs); navigation shell,
Injekt/DI boot and real strings are the next steps.

## 27. Real strings resolve; real CrashScreen fully rendered

- `desktopand.ResourceTable` patches the module `R$string` classes (AGP
  compile-time R jars ship **all-zero ids**) with unique synthetic ids before
  moko's `MR.strings` initializes, mapping each field name to its text from
  `mihon/<module>/src/commonMain/moko-resources/base/strings.xml` (2,881 strings
  across i18n, i18n-sy, i18n-ank, i18n-kmk). `Resources.getString` reads it;
  the moko `stringResource` bridge and Android `stringResource(id)` resolve
  through the same table (format args via `String.format`).
- Two ordering bugs found and fixed by running: `nextId` was declared after the
  static block (reset to 1 mid-load → id collisions → wrong string everywhere),
  and the table must be warmed in `main()` before composition (otherwise
  `MR.strings` captures the zero ids first).
- Live check (`shot-real-ui6.png`): real CrashScreen shows **“Whoops!”**, its
  real description, **“Share crash logs”** and **“Restart the application”** —
  the app's own strings, layout, and theme on desktop.

## 28. Second real screen: NewUpdateScreen (markdown, SYMR strings)

`desktop/Main.kt` now hosts real `NewUpdateScreen` (default) and `CrashScreen`
with a small shell row of buttons. Verified visually (`shot-update-screen.png`):
heading “New version available!”, `Latest: v1.1.0`, the real Markdown changelog
(GFM renderer: headings + bullet list), “Open on GitHub”, “Download”, “Not now”
— all from Chimahon's strings (`MR` + `SYMR`) and theme.

Found and fixed while testing clicks: the Android `material-ripple` AAR
(`AndroidRippleNode`) was on the runtime classpath and crashed on press
(`NoClassDefFoundError AndroidCompositionLocals_androidKt`); moved to
`compileOnly` so CMP's desktop ripple is used.

Caveat: synthetic Win32 click on the shell's “Crash screen” button only
produced hover (Compose desktop press handled by CMP ripple, release did not
fire in the harness); state switching between the two real screens is therefore
not click-verified here, though both screens render (CrashScreen verified in §26/27).

## 29. Real CategoryScreen with list, AppBar, drag handles and FAB

`Main` now defaults to real `CategoryScreen` with constructed
`CategoryScreenState.Success` (Default / Reading / Completed). Verified
(`shot-category2.png`): real AppBar title “Edit categories”, back arrow,
category rows with drag handle + rename/hide/delete icons, and the “+ Add”
floating button — all real strings + theme on desktop.

Fixed by running: my `ExtendedFloatingActionButton` shim called itself
(`StackOverflowError` — the overload matched its own call). It now renders a
self-contained Surface-based FAB (`DesktopExpressiveFab`); the
`MaterialExpressiveTheme` shim was recursing the same way and now delegates to
`MaterialTheme`.

- Toolchains present: Java 23 (dev), GraalVM 21 Windows (extracted copy
  deleted; tarball kept? — Linux tarball `tools/graalvm-jdk-21_linux-x64_bin.tar.gz`
  323 MB retained), MinGW g++ 15.2, WSL Ubuntu gcc 11.4 + zlib1g-dev.
- `tools/native-dictionary/.deps` (265 MB, git-ignored) is the sole source
  of HarfBuzz/FreeType/zlib/libpng for native builds — preserve it.

## 30. Real app boot: HomeScreen and Browse render on desktop

The app now boots the **real Chimahon application graph and the real
HomeScreen**, not a demo shell:

- `desktop/Main.kt` calls `bootDesktop()`: `patchInjekt()`, then imports the
  real `PreferenceModule`, a desktop copy of `AppModule`, `DomainModule`,
  `AnimeDomainModule`, `KMKDomainModule`, `SYPreferenceModule`, `SYDomainModule`.
  `TachiyomiTheme` (real, reads `UiPreferences`) hosts `Navigator(HomeScreen)`.
- `DesktopAppModule` is `AppModule` with exactly one substitution: the two
  Android SQLite drivers become SQLDelight `JdbcSqliteDriver` on
  `~/.chimahon-desktop/files/tachiyomi.db` and `tachiyomi.animedb` (schema
  created on first run, pragmas preserved). Database, preferences and the whole
  domain graph are real code.
- `DesktopSourceManager` replaces `AndroidSourceManager` (APK scanning) as the
  desktop source host. It is empty until the transpiled-bundle host is attached,
  so the app boots with an empty catalogue (the intended insertion point).
- Verified HomeScreen (`shot-real-home-final.png`): real navigation rail
  (Library / History / Browse / Dictionary / More), real Manga title bar with
  search/filter/overflow, the real empty-library state "(╯°□°)╯ Your library is
  empty / Getting started guide", real FAB, real theme.
- Verified Browse (`shot-browse-tab4.png`, launched with
  `pref_nav_start_screen=Browse`): real tabs (Sources / Feed / Extensions /
  Migrate), real toolbar actions, real "No source found" state.
- Real database files are created under `C:\Users\DrSaYeD\.chimahon-desktop\files`
  (`tachiyomi.db`, `tachiyomi.animedb`).

Runtime leaves added to `:desktopand` to get there: `Application`/`DesktopApplication`,
`Activity`, `Service`, `Notification`/`NotificationManager`/`NotificationChannel`,
`SharedPreferences` as a real interface + `FileSharedPreferences`,
`CookieManager` (in-process cookie jar), `BroadcastReceiver`/`IntentFilter`,
`PackageManager` typed flags/archive stubs, `Handler`/`Message`/`IBinder`,
`View`/`ViewGroup`/`ViewParent`, `DocumentsContract`, `Environment`, `Manifest`,
`Settings`, `TextUtils`, `SQLException`/`SQLiteException`, `Drawable`,
`AssetManager`, `Uri` path/authority/query segments.

Bugs found by running and fixed:

1. The TeaVM-patched Injekt API in `lib-patched3` constructs every
   `FullTypeReference` with `Object.class`, collapsing all DI type keys into one
   and causing infinite recursion. `:apprun` now uses the real
   `uy.kohesive.injekt:injekt-api/core:1.16.1` jars; the TeaVM jars stay in the
   extension spike only.
2. `com.hippo.unifile.UniFile` was a Kotlin shim in `:domain` while the app now
   uses the real UniFile Java classes.jar; the shim was deleted and `:domain`
   compiles against the real jar.
3. Android Voyager/ripple/other AAR variants on the runtime classpath shadowed
   the Compose Multiplatform desktop variants. They were moved out of `libs/`,
   and app classes are now **before** runtime jars in the `desktopRun`
   classpath so shims win.
4. `activity-compose` is required at runtime (the shim constructs
   `ManagedActivityResultLauncher` reflectively); it is now `implementation`,
   not `compileOnly`.

Caveat: synthetic Win32 clicks still only produce hover in this harness (CMP
ripple consumes the press without release), so screen switching was verified by
starting the app at the tab (`pref_nav_start_screen`), not by clicking. Both
screens themselves are real and fully rendered.

Hot iteration harness: `work/test-gradle-domain/run-hot.ps1` recompiles only
`desktopand` Java leaves and runs `:apprun:desktopHot`, avoiding the ~6 minute
full Kotlin recompile for runtime-leaf changes.

Next concrete step: implement the bundle-backed `DesktopSourceManager` (the
transpiled extension JS host) so Sources/Extensions populate and library ->
details -> reader can be exercised on real data.

## 31. Generic extension flow working in the real UI (MangaDex installed via repo)

- **Repo link → Extensions UI (real):** `DesktopBoot` seeds the Keiyoushi repo
  through the real `AddExtensionStore` interactor (same call as pasting a repo
  link in Extensions > Stores). The real Extensions screen listed the catalogue
  with icons (`shot-extensions-v16.png`); clicking Install on MangaDex ran the
  real `ExtensionManager.installExtension` → desktop `ExtensionInstaller` leaf:
  downloads the JAR derived from the repo `apkUrl`, transpiles on-device
  (patchers + TeaVM via `TranspileMain --main=spike.HostMain`), extracts
  resources, writes `meta.json`. Bundle lives in the canonical location
  `~/.chimahon-desktop/files/exts/<pkgName>/` (`classes.js`, `resources/`,
  `source.jar`, `meta.json`) — `pc-port/work/.../ext-bundles/` is spike-only.
- **Generic host driver:** `spike.HostMain` (TeaVM entry for every bundle)
  exposes `sources/popular/latest/search/details/pages` as one `@@JSON` line;
  the desktop `ExtensionBridge` (dev harness: Node process running
  `extension-host/bridge.js` with synchronous curl `__chimahon_http`) and
  `JsSource : HttpSource` forward Chimahon's calls to it. `DesktopSourceManager`
  is fed from `ExtensionManager.installedExtensionsFlow` in `DesktopBoot`.
  Verified live: Browse → Sources shows MangaDex (Multi/English), Popular grid
  lists real titles, MangaScreen shows real details/chapters (author, dates,
  scanlator), Add-to-library interactor sets `favorite=1`, Library shows the
  entry with unread badge (`shot-browse-src-real4.png`,
  `shot-source-popular8.png`, `shot-manga-favorited.png`, `shot-final-library.png`).
- **KissLove experiment reverted** (downloaded JARs, Node scripts, `HostMain`
  KissLove-specific drive, HttpUrl stub additions, local-source seed removed).
  One evidence-driven stub addition kept for all extensions:
  `Application.getPackageName()` + `android.preference.PreferenceManager`
  patched into the platform-compat input jar (MangaDex TeaVM errors named both).
- **Real-resource layer:** `AndroidDrawables` loads real `res/drawable*`
  vector/bitmap files by R id (vector path parsing, groups, fills/strokes,
  colors.xml) behind `painterResource/vectorResource/imageResource` shims —
  nav/action icons now render. Animated vectors render their static vector.
- **Leaves added since §30:** `NavigationEventDispatcherOwner` root in Main
  (language-filter crash), `AndroidUiDispatcher` shim, `ViewConfiguration`,
  `Bitmap`/`BitmapDrawable`, `ContextWrapper`, `WindowId`/`View.getWindowId`,
  in-process broadcast bus in desktop `Context` (install events reach
  `ExtensionManager` like Android), `Uri.getEncodedSchemeSpecificPart`,
  `PackageInfo.versionCode` as `int`, expanded `Build`/`Log` stubs.
- **Classpath fixes:** all modules now compile against real Injekt 1.16.1
  (TeaVM-patched Injekt breaks JVM DI); okio aligned to 3.17.0 everywhere;
  paging-common-android 3.4.1 (Presenter) replaces 3.1.1; JVM Coil jars run
  first with ASM-added Android-signature overloads
  (`ImageRequest.Builder(Context)`, `ImageLoader.Builder(Context)`,
  `SingletonImageLoader.get(Context)`) in `coil-*-jvmpatched.jar` copies;
  `AppCompatResources.getDrawable` patched to a placeholder (no XmlPullParser
  on desktop; only used for the OPDS novel icon).
- **Known gaps:** cover images are placeholders (Chimahon's Coil fetchers are
  not registered in the JVM singleton ImageLoader; remote covers need the
  Coil-Skia fetcher work from module-audit). Synthetic OS clicks do not reach
  Compose `clickable` rows/cards in this harness (icon buttons work); the
  Add-to-library verification used the same `UpdateManga.awaitUpdateFavorite`
  interactor the button calls. Reader (`ReaderActivity`) is still the Tier-C
  Android-View shell — see reader-hybrid.md; chapter opening needs the Compose
  viewer shell (ChapterLoader/PageLoader logic reused verbatim).
- **Dev-only harness pieces:** `bridge.js` Node process + curl transport and
  the `java` transpiler subprocess are development stand-ins. Product
  replacements (per extension-gaps.md §6 P0): embedded QuickJS host with
  native bridges, GraalVM native transpiler binary.

## 32. Another language enabled; reader shell over the real ChapterLoader [SUPERSEDED]

> The dev `ReaderShellContent` described here was replaced by the product
> reader in §34 (`DesktopReaderScreen` + real `ReaderViewModel`). Kept for
> the ChapterLoader evidence only.

- **Enabled languages:** setting `source_languages=en/es/ar` in the app prefs
  (the same `PreferenceStore` key Chimahon's language settings write) makes
  Browse → Sources list العربية / English / Español MangaDex sources from the
  installed bundle (`shot-browse-lang2.png`). Note the set is stored
  newline-joined; a malformed value correctly yields "No source found".
- **Reader:** dev shell in `apprun` Main (`reader:<mangaId>:<chapterId>`)
  loads pages through the real `ChapterLoader`/`HttpPageLoader` pipeline and
  renders them as a Compose webtoon `LazyColumn` under the real
  `ReaderAppBars`. Verified: Vol.8 Ch.32 loads 39 pages and page 1 renders
  (`shot-reader-real2.png`). `JsSource.getPageList` now resolves relative
  image paths against the comma-joined host some sources return (MangaDex).
  The product reader shell (pager/webtoon, zoom, transitions) remains the
  Tier-C work in reader-hybrid.md; this shell proves the loader pipeline.
- **Leaves added:** `WindowId`/`View.getWindowId`, generalized
  `AndroidCompositionLocals_androidKt` facade (LocalContext/LocalView/
  LocalResources in one file so Haze links), `ContextWrapper`,
  `AndroidUiDispatcher` shim for paging-compose, expanded `Build`/`Log` stubs,
  `PackageInfo.versionCode` as `int`. Paging: paging-common-android 3.4.1
  (Presenter) replaces 3.1.1. All modules compile against real Injekt 1.16.1.

## 33. Cover images load via App.newImageLoader (real app Coil factory)

- `DesktopBoot` now installs Chimahon's real `App.newImageLoader(application)`
  through `SingletonImageLoader.setUnsafe(...)` instead of a desktop copy.
  Verified live on MangaDex Popular (`shot-covers-popular6.png`): all covers
  render from network, no failed cover requests in log.
- Desktop runtime leaves added so the real factory and fetchers link on JVM:
  `android.app.ActivityManager`/`MemoryInfo` (DeviceUtil.isLowRamDevice),
  `Settings.Global.getFloat`, `Resources.getSystem()`, `AsyncTask`,
  `SparseBooleanArray`, AWT-backed `Bitmap`/`Rect`/`Color`, and
  `tachiyomi.decoder` ImageIO shims (`ImageDecoder`/`Format`/`ImageType`).
  Added desktop `CbzCrypto` leaf (standard Java AES/CBC key file instead of
  AndroidKeyStore; same archive cover detection).
- `PatchCoilJvm` extended: `Options.getContext()` Android getter, `MemoryCache$Builder`
  Context overloads, and generated `ImageRequests_androidKt` (`crossfade`
  delegates to JVM `ImageRequests_nonAndroidKt`, Android-only flags no-op).
- Headers/User-Agent match Android: `NetworkPreferences.defaultUserAgent()`
  (key `default_user_agent`, user-editable in Settings) is the single source;
  `HttpSource.headersBuilder()` + `NetworkHelper.defaultUserAgentProvider()`
  use it and `UserAgentInterceptor` only fills requests without a UA. Desktop
  seeds that preference once on first run with `Mihon/0.19.0` when unset
  (no WebView challenge solver); any user-configured custom UA is preserved
  and honored. Removed the temporary `JsSource.headers` hardcode.

## 34. Product reader: real ReaderViewModel + real ReaderAppBars [SUPERSEDED BY §36]

- `desktop/reader/DesktopReaderScreen.kt`: instantiates the real
  `ReaderViewModel(SavedStateHandle())`, calls `init(mangaId, chapterId, page)`,
  reads real `state` (`viewerChapters`, `manga`, `bookmarked`, `dialog`,
  `menuVisible`, `currentPageText`, etc.), and calls real VM methods
  (`getMangaReadingMode`, `onPageSelected`, `setMangaReadingMode`,
  `setMangaOrientationType`, `toggleChapterBookmark`, `loadNextChapter`,
  `loadPreviousChapter`, `openReadingModeSelectDialog`, `openSettingsDialog`,
  `openChapterListDialog`, etc.). Old dev `ReaderShellContent` removed.
- Rendering host: Compose `HorizontalPager` (LTR/RTL via layout direction),
  `VerticalPager` (VERTICAL), `LazyColumn` (WEBTOON / CONTINUOUS_VERTICAL)
  with real page URLs from `ChapterLoader`; tap toggles menus without
  consuming pointer events (Initial pass). Real `ReaderAppBars`
  (`ReaderTopBar`/`ReaderBottomBar`/`ChapterNavigator`), `ReaderPageIndicator`,
  `ReaderSettingsDialog`, `ReadingModeSelectDialog`, `OrientationSelectDialog`,
  `ChapterListDialog` render VM state.
- Runtime lifecycle jars (KMP desktop 2.11.0/1.4.0) prepended in `:apprun`
  task classpaths for ViewModel/SavedStateHandle. Verified live:
  - `reader:2:1` (default RIGHT_TO_LEFT pager) renders JoJo page 1/39
    (`shot-reader-final.png`);
  - default reading mode WEBTOON renders full-width strip (`shot-reader-webtoon1.png`);
  - forcing menus visible renders real top/bottom bars (`shot-reader-bars-verify.png`).
- Fix: `source:<id>` route now passes `GetRemoteManga.QUERY_POPULAR` so the
  Popular chip is selected and `popular` (not empty-query search) is called.

## 35. SSIV desktop benchmark (test-ssiv shims, 1100x800, real pages)

> **Historical harness:** these AWT-era SSIV shims are superseded by
> `desktopand` + Skia/Compose. The harness and `ssiv-shims.jar` copies were
> still present at the 2026-12-15 docs audit and still referenced by
> `appdesktop/build.gradle.kts` and `:runtime-test`; see cleanup backlog in
> [stub-registry.md](stub-registry.md) §F.

Harness saved at `work/test-ssiv/testsrc/Bench.java` (run on `shims-classes`
+ `ssiv-classes.jar` + `dvp-classes.jar` + `recyclerview-classes.jar` +
kotlin-stdlib, `-Djava.awt.headless=true`). Median values:

| Benchmark | bicubic+quality (current shim) | bilinear variant |
|---|---|---|
| AWT scale fit 1100x800 (no/nearest) | 0.79 ms/frame | 0.79 ms |
| AWT scale fit (bilinear) | 5.14 ms/frame | 5.14 ms |
| AWT scale fit (bicubic) | 17.07 ms/frame | - |
| SSIV cold first paint pager (uri) | 33.60 ms | 22.03 ms |
| SSIV cold first paint webtoon (uri) | 60.21 ms | 30.15 ms |
| SSIV pager paint fit | 16.50 ms/frame | 5.54 ms/frame |
| SSIV pager paint zoom/pan | 37.05 ms/frame | 11.74 ms/frame |
| Webtoon RecyclerView scroll+paint | 41.99 ms/frame | 13.50 ms/frame |
| Pager DirectionalViewPager slide | 608 ms / 35 frames (17.4 ms/f) | 597 ms / 107 frames (5.6 ms/f) |

Decode shim: newInstance metadata ~1-1.4 ms; full decode aqua-0 800x1497
~20 ms (raw ImageIO 16 ms); 4x512 tiles ~32 ms (~8 ms/tile) because each tile
opens a new ImageReader. Conclusion: the Canvas shim's bicubic/quality hint
is the dominant "trick" cost (~3x slower frames); bilinear gives near-60fps
SSIV on desktop with same SSIV code. Region-tile decode also costs ~1.5x full
decode for 4 small tiles; cache reader/BufferedImage if tiled SSIV is used.

## 36. Real-viewer Compose/Skia host (supersedes §34 reader rendering)

The reader no longer embeds Compose pagers or a SwingPanel. `DesktopReaderScreen`
now hosts the real `PagerViewer`/`WebtoonViewer` (real `ReadingMode.toViewer`)
through a desktop `ReaderActivity` leaf:

- `desktopand.ViewHooks.render(root, w, h)` draws the Android view tree into
  `org.jetbrains.skia.Surface`; Compose draws that `Image` on its own Skia
  canvas. No AWT Graphics2D blit and no SwingPanel in the reader path.
- Verify page layout: `FrameLayout.onMeasure` must use the available spec size
  (not `resolveSize(0, AT_MOST)`) and `DirectionalViewPager.onMeasure` must
  call `setMeasuredDimension`; otherwise the pager measures to 0×0.
- Verify re-layout: a `requestLayout` from a newly added page/SSIV must mark the
  host dirty and relayout on the next Skia render, not only on size changes.
- `ReloadChapters` now mirrors the real activity (updates the existing pager);
  recreating the viewer from a preference callback caused an infinite viewer
  loop and `Pager first layout` spam.
- DPI: `DisplayMetrics` derives from the host screen/density, and the host
  updates width/height/density/orientation on every resize. The old fixed
  1280×800/160 dpi values are gone from the reader path.

Measured/verified live:

- `reader:2:1` (RTL pager): real JoJo page 1/39 rendered through SSIV/Skia
  (`shot-viewerhost-reader40.png`, `shot-viewerhost-reader41a.png`).
- `onPageReady` fired for pages 0/1; real image tiles were drawn with SSIV's
  scale matrices (e.g. scale≈0.372), and the real page indicator showed `1/39`.
- Compose/Skia path removes the per-frame AWT readback/copy; frame time is
  bounded by the SSIV tile decode/draw benchmark in §35 (bilinear fit
  ~5.5 ms, cold pager ~22 ms).
- Remaining input validation is manual (Compose window key preview + Android
  `ViewGroup.dispatchTouchEvent` touch translation); synthetic harness clicks
  are not a reliable proof of pointer routing.
- Not cleaned up in this pass: temporary shims/harness leftovers still in the
  tree (`apprun/src/shims` placeholders, `work/test-ssiv`, `ssiv-shims.jar`,
  `:runtime-test`, `libs-test` jars and machine-path build files). Tracked in
  [architecture.md](architecture.md) and [stub-registry.md](stub-registry.md)
  §F.

## 37. Catalog migration, cleanup, and packaged release verification (2026-12-15)

- Removed all local jar directories (`apprun/libs*`, `*/libs-test/`),
  `local.properties`, `hot-run.cmd`, `runtime-test/`, `appdesktop/build.gradle.kts`,
  duplicate `appdesktop/.../tachiyomi/core/metadata/`, and `work/test-ssiv/`.
- Fixed `:apprun` variant matching (`plugins.withId("org.jetbrains.kotlin.multiplatform")`
  + lazy runtime configurations), isolated `:desktopand` compile API
  (`bridgeApiElements`), excluded transitive JVM Coil from `markdown-coil`, added
  `coil-compose-android` and `dynamicanimation:1.1.0`, and added `PatchMokoJvm` +
  `MokoBridge` so MOKO JVM resource bundles work at runtime without editing
  `appdesktop` call sites.
- `:apprun:compileKotlinJvm` and `:apprun:packageRelease` succeeded cleanly.
- Verified packaged `chimahon-desktop` launch directly via `java.exe`:
  - **Webtoon (`reader:2:1`, mode `4`):** `App.newImageLoader` installed,
    `WebtoonViewer: onPageSelected: 1/39`, full-color JoJo page rendered, zero
    errors, zero child processes (fixed `View.getHitRect(Rect)` for touch
    dispatch).
  - **Pager (`reader:2:1`, mode `2`):** `R2LPagerViewer: onReaderPageSelected: 1/39`,
    `onPageReady` for pages 0 and 1, full-page RTL render, zero errors.
  - **Home / Browse & MangaDex Popular (`source:2499283573021220255`):** real MOKO
    strings, bundled `res/` icons, MangaDex sources (`العربية`, `English`,
    `Español`), and cover loading ran with zero errors (fixed `AppCompatResources`
    + `ColorFilter` runtime leaves for `NovelExtensionsScreenModel`).
- **Direct upstream `mihonDir()` & cleanup verification (2026-12-15):**
  - Removed `:appdesktop`, all copied `mihon` trees under `i18n*`/`core/*`/
    `source-*`/`domain`/`data`, obsolete test/spike dirs under `work/`, and all
    intermediate `proj/*/build` directories; wired modules directly to `mihonDir()`
    with `JvmTarget.JVM_17` and kept `transpiler-home.zip` zipped as-is.
  - `.\gradlew.bat :apprun:installDesktop --offline --no-configuration-cache --console=plain`
    succeeded cleanly (`BUILD SUCCESSFUL in 3m 3s`) into `chimahon-desktop/`.
  - After deleting all `proj/*/build` directories, launching `chimahon-desktop/`
    directly (`desktop.MainKt reader:2:1`) exited cleanly (`code 0`), rendered RTL
    page `1/39` (`onPageReady`), and logged `[desktop] image loader installed from App.newImageLoader`
    with zero errors.

## 38. Reader fixes & live multi-mode verification (2026-12-15)

- **Root causes fixed (zero changes to `mihon/`):**
  - `DesktopReaderScreen.kt`: collected `vm.eventFlow` continuously so rendezvous
    `eventChannel.send(Event.ReloadViewerChapters)` inside `setMangaReadingMode` /
    `setMangaOrientationType` no longer deadlocks the UI thread when switching
    reading modes live; switched to zero-copy direct `ViewHooks.render(skiaCanvas, w, h)`
    and synced `Resources.getSystem()` display metrics.
  - `Handler.java` & `GestureDetector.java`: implemented real callback tracking +
    cancellation in `Handler.removeCallbacks(Runnable)` / `removeCallbacksAndMessages`
    (fixing false long-presses firing 500ms after every tap/drag) and added
    `OnDoubleTapListener.onSingleTapConfirmed` + double-tap move/up support.
  - `MotionEvent.java` & `ViewGroup.java`: preserved `rawX`/`rawY` across
    `translateForChild`, clipped children to bounds during `dispatchDraw`,
    applied `translationX/Y` and `scaleX/Y` in `ViewGroup.draw`, and called
    `onDetachedFromWindow()` in `removeAllViews()`.
  - `DirectionalViewPager.java`: wired `smoothScrollTo` + `computeScroll()` on
    the UI thread (`mScrollTick` + `invalidate()`), measured newly instantiated
    pages before layout, constrained drag by cross-axis slop, and skipped
    spurious snaps on non-drag taps.
  - `LinearLayoutManager.java`, `RecyclerView.java`, `AppCompatTextView.java`:
    added anchor preservation and stopped O(N) transient offscreen `ViewHolder`
    binding on `relayout`; added `AppCompatTextView` leaf to fix transition
    holder `NoClassDefFoundError: androidx/appcompat/R$styleable`.
  - `AsyncTask.java`, `Bitmap.java`, `ImageDecoder.java`, `BitmapFactory.java`,
    `Matrix.java`, `Canvas.java`: moved SSIV decoding off UI thread (`AsyncTask`
    worker pool + EDT completion), eliminated BGRA↔ARGB Java pixel copies in
    Skia decodes, cached immutable `org.jetbrains.skia.Image` on `Bitmap`, and
    fixed `Matrix.setPolyToPoly` `AffineTransform.setTransform` argument order.
- **Verified live against `chimahon-desktop/`:**
  - Direct shim checks: `Handler.removeCallbacks + GestureDetector short tap PASSED (single=true, longTap=false)` and `Vertical DirectionalViewPager smoothScrollTo settled cleanly at (0,800) IDLE`.
  - Live `reader:2:1` session (`VerifyReader`): verified **Webtoon (`Long strip`)** wheel scroll (`2/39`), live mode switch to **`Paged (right to left)`** + `LEFT` navigation (`3/39`), live mode switch to **`Paged (vertical)`** + `DOWN` + vertical drag swipe + wheel (`4/39`..`5/39`), short tap opening menu bars (`800ms`, zero false long-press), and `650ms` hold opening `ReaderPageActionsDialog` — all with zero errors/exceptions.

## 39. App/extension icons, Library startup, & reader memory optimizations (2026-12-15)

- **Fixes applied (zero changes to `mihon/`):**
  - `apprun/build.gradle.kts` (`prepareRelease`) & `AndroidDrawables.kt`: replaced hardcoded `res` module lists with dynamic `*/src/main/res` discovery (`app/src/main/res` first) and dynamic `R$drawable` / `R$mipmap` scanning on `java.class.path`; added `<animated-vector>` inline `<aapt:attr name="android:drawable">` vector extraction, recursive nested `<group>` rendering, `<adaptive-icon>` support, trailing dangling path-command sanitization, and density/non-night raster prioritization.
  - `ResourceTable.java`, `Resources.java`, `Context.java`, `PackageManager.java`, `ApplicationInfo.java`, `BitmapDrawable.java`: added raster `R.drawable`/`R.mipmap` lookup, `Resources.getDrawable` / `getDrawableForDensity`, `Context.getDrawable`, `ResourceTable.registerPackageIcon`, `PackageManager.ExtensionResources`, and `ApplicationInfo.loadIcon`.
  - `DesktopExtensionInstaller.kt` & `DesktopExtensionLoader.kt`: persisted `iconUrl` and cached local `icon.png` (or largest embedded raster in `resources/`) on install/load and registered extension icons with `ResourceTable`.
  - `ImageDecoder.java`, `Bitmap.java`, `DirectionalViewPager.java`, `DesktopViewHost.kt`: dropped compressed `byte[]` buffers after Skia image creation and on `recycle()`, marked decoded/scaled/immutable `Bitmap`s with `skBitmap.setImmutable()` for zero-copy Skia `Image` sharing, skipped unchanged child `measure()` in `DirectionalViewPager.onMeasure`, and ignored unchanged pointer coordinates on `Move`.
  - `C:\Users\DrSaYeD\.chimahon-desktop\files\app.chimahon.desktop_preferences.prefs`: cleared saved `pref_nav_start_screen=Browse` override so startup returns to the default `Library`.
- **Verified live against `chimahon-desktop/`:**
  - `.\gradlew.bat :apprun:installDesktop --offline --no-configuration-cache --console=plain` succeeded cleanly.
  - Standalone `chimahon-desktop/` launched cleanly: opened on **Library** with all navigation rail icons rendered (`Library`, `History`, `Browse`, `Dictionary`, `More`), library cover + `35` badge + MangaDex source icon; **Browse > Sources** showed MangaDex icons across languages; **Extensions** showed installed MangaDex icon and loaded available `@Keiyoushi` extensions with icons; **`reader:2:1`** rendered paged spread `6/39` and stepped cleanly to `7/39` with zero errors.

## 40. Proper workspace layout, upstream `AppModule`, startup speedup, downloads, & `kisslove` transpiler (2026-12-16)

- **Workspace & packaging (zero changes to `mihon/`):**
  - Moved the Gradle project from `work/test-gradle-domain/proj/` to `F:\sohil\github\pc-port\desktop\`, removed `work/test-gradle-domain/`, unpacked the transpiler directly into `desktop/apprun/transpiler/` → `chimahon-desktop/transpiler/` (`chimahon.transpilerDir` in `chimahon.bat` / `chimahon.sh`), and deleted `transpiler-home.zip`.
  - Replaced duplicate `DesktopAppModule.kt` and `DesktopSourceManager.kt` with `apprun/src/jvmMain/kotlin/app/cash/sqldelight/driver/android/AndroidSqliteDriver.kt` over `JdbcSqliteDriver` so upstream `AppModule.kt` runs verbatim without duplication.
- **Startup optimization:**
  - Made `ResourceTable` drawable ID scanning lazy (`ensureDrawableIds()`) and added lazy Rhino `ExtensionBridge` initialization backed by `cachedSources` metadata in `DesktopExtensionLoader.kt` / `JsSource.kt`.
  - Startup measured via `VerifySuite`: **`total=1546ms`** (`ResourceTable=170ms`, `bootDesktop=1375ms`), down from `5164ms`.
- **Chapter downloads & `kisslove` extension transpilation:**
  - Wired `DesktopWorkManager` + `PatchWorkJvm` (`WorkManager$Companion` & `CoroutineWorker.setForeground`/`setProgress`) plus Android leaves `ConnectivityManager`, `WifiManager`, `Network`, `NetworkInfo`, `NetworkCapabilities`, `Handler.createAsync`, `StatFs`, `PendingIntent`, `RemoteViews`, `Notification$Builder`, `Notification$Action$Builder`, `Icon`, `Shader`, `BitmapShader`, `PorterDuff`, `ColorStateList`, `LocusId`, `Person`, `RemoteInput`, `Process`, `Binder`, `AppOpsManager`, `NotificationChannelGroup`, and `StatusBarNotification`.
  - Updated `desktop/apprun/transpiler/spike/` libs (`source-api-patched.jar`: `SManga$ContentRating`, `SManga$ReadingMode`, `SManga$Tracker`, `Page.musicKey`; `okhttp-stub.jar`: `HttpUrl$Builder.addPathSegment`).
  - `.\gradlew.bat :apprun:installDesktop --offline --no-configuration-cache --console=plain` succeeded (`BUILD SUCCESSFUL`).
  - `VerifySuite` verified live Chapter 1 downloading (`status=DOWNLOADING prog=7/700 pages=39`) and `ExtensionInstaller.transpile` on `eu.kanade.tachiyomi.extension.ja.kisslove-6304246026723672697.jar` (`errors=false warnings=0`, `size=978806`, `17398ms`, exited `0`).
  - Standalone `chimahon-desktop/chimahon.bat` smoke launch opened `Chimahon Desktop` cleanly with zero stderr exceptions.

## 41. Runtime crash diagnostics, ASM gap scan, TeaVM speed, & bundle sizing audit (2026-12-16)

- **More / ExtensionDetails `ViewConfiguration` crash root cause:**
  - Opening **More** or an extension's details screen mounts `ScrollbarLazyColumn`, whose companion file `presentation-core/.../Scrollbar.kt` (`:236`, `:246`) invokes `ViewConfiguration.get(context).scaledScrollBarSize` and static `ViewConfiguration.getScrollDefaultDelay()` against `desktopand`'s `ViewConfiguration` (missing both).
  - ASM bytecode scan across `chimahon-desktop/app/` (direct `android/*` method/class references from non-`android`/`androidx` classes) measured: **`17`** missing items in More/Settings/Scrollbar (`ViewConfiguration.{getScrollDefaultDelay,getScaledScrollBarSize}`, `Formatter`, `PowerManager`, `WebView`/`WebStorage`, `XmlResourceParser`/`Resources.getXml`, `Cursor`/`ContentResolver.{query,takePersistableUriPermission,releasePersistableUriPermission}`, `Intent.createChooser`, `Uri.{fromParts,hashCode}`, `Context.{getApplicationInfo,getAssets}`) and **`106` missing `android/*` classes + `101` missing methods** across `app/`.
- **KissLove extension detection & `Private` badge diagnosis:**
  - Repo splitting in `GetExtensionsByType.kt:58` appends `-${it.id}` (`eu.kanade.tachiyomi.extension.ja.kisslove-6304246026723672697`), while line `42` matches installed extensions against the base `pkgName`. `DesktopExtensionInstaller` stores the `-<id>` suffix verbatim into `meta.json`, leaving installed extensions visible as downloadable; `DesktopExtensionLoader.kt:178` hardcodes `isShared = false`, causing the `"Private"` label.
- **TeaVM `SIMPLE` vs `ADVANCED` & `keiyoushi/source/a/a` reflection finding:**
  - `kisslove` `source.jar` = `162.1 KB` (`classes.js` = `955.9 KB` at `ADVANCED`); `mangadex` `source.jar` = `252.2 KB` (`classes.js` = `1271.6 KB`).
  - TeaVM benchmark on `kisslove`: `--level=ADVANCED` took **`30,312 ms`** (`955.9 KB` raw / `323.6 KB` gzipped in UI install log; `17,348 ms` in standalone warm `VerifySuite` run); `--level=SIMPLE` took **`20,134 ms`** (`1131.5 KB` raw / `376.2 KB` gzipped).
  - Bytecode inspection (`javap -c`) of unpatched `kisslove` `source.jar` confirmed `keiyoushi/source/a/a.<clinit>` checks `Class.getMethod("getThumbnail" | "getHasMusic" | "getContentRating" | "setGenres")` and guards `Page.setMusicKey` via `keiyoushi/source/a/a.c()`, confirming upstream `mihon/source-api` supports Keiyoushi extensions natively on JVM and `source-api-patched.jar` exists solely for TeaVM's static linker.
- **Distribution size, deduplication, & Zulu 17 `jlink` measurement:**
  - Unpacked `chimahon-desktop/` = **`278.02 MB`** (`app/` `89.77 MB` across `15,586` `.class` files; `lib/` `153.48 MB` across `249` jars; `lib-first/` `1.71 MB`; `res/` `2.20 MB`; `transpiler/` `30.86 MB`).
  - Measured compression/stripping targets: `app/` zip = **`37.43 MB`** (`6.6s`); `batik` + `xmlgraphics-commons` = **`3.88 MB`** and `icu4j` = **`13.89 MB`** (`moko-resources` `resources-jvm` transitives); duplicate Android jars = **`8.31 MB`**; mobile-only SDK jars = **`5.24 MB`**; duplicate `transpiler/m2` jars = **`5.64 MB`**; `sqlite-jdbc-3.51.0.0.jar` (`13.72 MB`) holds `24.36 MB` uncompressed multi-OS natives vs **`0.95 MB`** uncompressed for `Windows/x86_64`; `material-icons-extended-desktop` = **`36.02 MB`** (`r8-9.1.29` verified in `D:\.gradle\caches`, not yet wired).
  - Custom Zulu 17 `jlink` (`13` modules: `java.base,java.desktop,java.sql,java.xml,java.net.http,java.naming,java.management,jdk.crypto.ec,jdk.unsupported,java.logging,jdk.charsets,jdk.zipfs,java.scripting`, `--strip-debug --compress=2 --no-header-files --no-man-pages`) built in **`10.5s`** at **`43.78 MB` raw / `29.87 MB` zip**.


## 42. Robolectric removal, ASM linkage gate, More/Settings/ExtensionDetails fix, & extension bug fixes (2026-12-16)

- **Baseline reproduction (pre-change `chimahon-desktop/`):**
  - Initializing `tachiyomi.presentation.core.util.ScrollbarKt` directly on `chimahon-desktop` reproduced the exact runtime crash:
    `java.lang.NoSuchMethodError: 'int android.view.ViewConfiguration.getScrollDefaultDelay()' at tachiyomi.presentation.core.util.ScrollbarKt.<clinit>(Scrollbar.kt:246)`.
  - Full ASM bytecode scan across `chimahon-desktop/app/` + all 7 desktop project jars (`common-desktop`, `archive-desktop`, `metadata-desktop`, `source-api-desktop`, `domain-desktop`, `data-desktop`, `source-local-desktop`) measured: **`156` missing `android/*` classes, `100` missing methods, `12` missing fields** (`145` classes / `98` methods / `12` fields in `app/` alone).
- **Robolectric `android-all` removed across all modules (zero changes to `mihon/`, verified git-clean at `994f6903cd`):**
  - Removed `desktopLibs.androidFrameworkStubs` (`org.robolectric:android-all:16-robolectric-13921718`) from `:core:common`, `:core:archive`, `:source-api`, `:domain`, `:data`, `:source-local`, `:apprun`, and `desktop/gradle/desktop.versions.toml`.
  - Updated `:desktopand:apiJar` (`bridgeApiElements`) to expose `android/**`, `dalvik/**`, `javax/microedition/**`, `org/json/**`, and `desktopand/**` directly to desktop modules while excluding runtime-only `androidx/**` and `tachiyomi/**` overrides so full AndroidX/decoder AAR signatures are not shadowed at compile time. Added `api(libs.kxml2)` to `:desktopand` for `XmlResourceParser extends XmlPullParser`.
  - Expanded `:desktopand` from `150` to **`293` Java files (`474` compiled classes)** with functional desktop leaves: `ViewConfiguration.{getScrollDefaultDelay,getScaledScrollBarSize}`, `Formatter`, `PowerManager` (+ `WakeLock`), `Uri` + `Uri.Builder` + `fromParts`/`encode`/`decode`/`equals`/`hashCode`, AWT-backed `ClipboardManager`/`ClipData`, file-backed `ContentResolver`/`ParcelFileDescriptor`/`Cursor`, `WebView`/`WebSettings`/`WebStorage`/`MimeTypeMap`, `XmlResourceParser`/`Resources.getXml`, `Base64`, `DateFormat`/`DateUtils`, `Path` (`Skia PathBuilder`), `BitmapRegionDecoder`, `SparseArray`, `Rational`, `EGL10`/`EGLContext`, `Intent.createChooser`/`Parcelable`, generic `Context.getSystemService(Class<T>)`, plus live-caught AndroidX runtime leaves (`Looper` recognizing Swing EDT as main UI thread to fix `LiveData.assertMainThread`, `LayoutInflater$Factory2`, `LocaleList`, `LocaleManager`, and `ServiceInfo.metaData`).
- **Gradle ASM bytecode link-check task (`CheckAndroidLinkageTask`):**
  - Added `desktop/buildSrc/src/main/java/chimahon/build/CheckAndroidLinkageTask.java` and registered `:apprun:checkAndroidLinkage` wired into `check`, `prepareRelease`, `desktopRun`, and `desktopShow`.
  - Verified clean build & linkage gate:
    `.\gradlew.bat :apprun:checkAndroidLinkage :apprun:installDesktop :apprun:packageRelease --offline --no-configuration-cache --console=plain`
    → `checkAndroidLinkage: OK (18093 app/module classes verified against 474 :desktopand classes; 0 gaps)`, **`BUILD SUCCESSFUL in 4m 30s`**, `chimahon-desktop.zip` = `224,123,808` bytes.
- **Extension `-<sourceId>` suffix & `isShared` fixes (Plan 1 bugs; TeaVM/Rhino runtime kept unchanged):**
  - `DesktopExtensionInstaller.kt`: added `stripSourceIdSuffix` and used normalized `basePkgName` for download jar path, bundle directory, `meta.json`, `activeJobs`, `cancelInstall`, and `ExtensionInstallReceiver` broadcasts.
  - `DesktopExtensionLoader.kt`: changed `isShared = false` → `isShared = true` (removing the mobile `"Private"` badge) and added in-place migration of pre-existing `<pkgName>-<sourceId>` bundle directories on load.
- **Live standalone verification against `chimahon-desktop/`:**
  - `chimahon.bat` launch opened `Chimahon Desktop` cleanly (`alive=True`).
  - `VerifyAllScreens` against `chimahon-desktop/` (with zero Gradle build dirs on classpath) passed with zero exceptions:
    - Extensions: `stripSourceIdSuffix("...kisslove-6304246026723672697")` → `eu.kanade.tachiyomi.extension.ja.kisslove`; live Keiyoushi repo fetch (`1,731` extensions → `921` filtered available) matched both `eu.kanade.tachiyomi.extension.ja.kisslove` (`isShared=true`, `sources=1`) and `eu.kanade.tachiyomi.extension.all.mangadex` (`isShared=true`, `sources=62`) with both **absent from Available (`true`)**.
    - Live Compose rendering (`ImageComposeScene`, `1100x800`, real `TachiyomiTheme` + Voyager `Navigator`): `HomeScreen`, `MoreTab`, `SettingsScreen`, `SettingsAdvancedScreen`, `SettingsAppearanceScreen`, `AppLanguageScreen`, `AboutScreen`, `ExtensionsScreen`, `ExtensionDetailsScreen(kisslove)`, and `ExtensionDetailsScreen(mangadex)` all rendered cleanly with zero `NoSuchMethodError`, `NoClassDefFoundError`, or `LiveData` thread errors.
    - Reader (`reader:2:1`, `Vol.8 Ch.32`): both **Paged RTL** (`R2LPagerViewer: onReaderPageSelected: 7/39`, `20` frames) and **Webtoon** (`WebtoonViewer: onPageSelected: 7/39`, `20` frames) rendered cleanly with zero exceptions.
  - Known remaining gap noted during testing: third-party AndroidX/Material AAR internal resource lookups (e.g., `com.google.android.material.R$style` if `ReaderErrorBinding` inflates `MaterialButton` on a failed page download) are outside the `android.*` ASM gate and can be addressed if encountered.

## 43. First-install onboarding gate, unified internal/storage root, & fresh-profile fixes (2026-12-16)

- **Onboarding gate (desktop `Main.kt`):** added `ShowDesktopOnboarding` mirroring upstream `MainActivity.ShowOnboarding()` — on the default route only (verification routes skip it), pushes the real `eu.kanade.tachiyomi.ui.more.OnboardingScreen` (Theme → Storage → Permission → Guides) while `shownOnboardingFlow()` is false. Fresh-profile launch screenshot confirms the Welcome/theme step now appears on first install.
- **Internal and normal files in one root, chosen here at first launch (no migration):** there are no existing end users to migrate, so no migration code exists. On the default first launch, `Main.chooseChimahonRoot()` runs before boot: `-Dchimahon.root` wins, else a tiny pointer (`~/.chimahon-desktop/chimahon.properties`, the only bootstrap file) is read, else the user picks the Chimahon folder in a chooser here (default `~/Chimahon`; cancel/headless also take the default). Both kinds of files are then created fresh under that root: internal (DBs, prefs, `exts/`, `cache/`) in `<root>/.chimahon-desktop/`, normal (`downloads/`, `local/`, backups via `StorageManager`) in `<root>/Chimahon/` — the folder the onboarding storage step shows. Older dev profiles (`~/.chimahon-desktop`, `~/Chimahon`) were deleted rather than migrated.
- **Fresh-install fixes found by smoke-testing a clean profile:** `DesktopBoot` now creates the default storage dir (`~/Chimahon/Chimahon`) so the onboarding storage step starts valid; Keiyoushi seed URL corrected `index.min.json` (404) → `index.json` (200).
- **Verification (zero changes to `mihon/`, git-clean at `994f6903cd`):** `:desktopand:compileJava`, `:apprun:compileKotlinJvm`, `:apprun:checkAndroidLinkage` (`18095` classes, `0` gaps), `:apprun:installDesktop` all successful; fresh-profile standalone launches (temp `user.home`) open `Chimahon Desktop`, create DBs under the internal dir, create `Chimahon/Chimahon/downloads`, and show onboarding (screenshot-verified Welcome/theme step) with no extension-store 404; a custom `-Dchimahon.root=<temp>/MyChimahon` launch creates internal + normal trees under `MyChimahon` with no bootstrap pointer. Old dev profiles and temp test profiles were deleted after verification.

## 44. Direct JVM extension loading & bundled jlink runtime (2026-12-16)

- **Extensions switched from TeaVM/Rhino to direct JVM loading (zero changes to `mihon/`):** `DesktopExtensionInstaller` now only downloads the repo JAR to `source.jar`, extracts resources, caches the icon, and writes `meta.json` (deleted `transpile()`/`resolveTranspilerHome()`, `JsSource.kt`, `ExtensionBridge.kt`, the `rhino` dependency, the packaged `transpiler/` tree, and both launcher `-Dchimahon.transpilerDir` flags). `DesktopExtensionLoader` mirrors upstream Android instantiation: parse `AndroidManifest.xml` `tachiyomi.extension.class` (e.g. MangaDex `keiyoushi.source.Generated`), load via parent-shared `URLClassLoader`, no-arg instantiate, collect `Source`/`SourceFactory.createSources()`; sets `pkgFactory` from the manifest. Added `libs.okhttp.zstd` (Keiyoushi sources reference `okhttp3.zstd.Zstd` directly; its `zstd-kmp` transitives fetched on first online build). Anime factories are logged/skipped by the manga loader.
- **Bundled trimmed JRE via jlink:** `:apprun:generateJlinkRuntime` builds from the build JDK (`java.base,java.desktop,java.sql,java.xml,java.net.http,java.naming,java.management,java.prefs,jdk.crypto.ec,jdk.unsupported,java.logging,jdk.charsets,jdk.zipfs`, `--strip-debug --compress=zip-6 --no-header-files --no-man-pages`) into `jre/` (**47.71 MB raw**, 154 files, from JDK 23.0.1; app bytecode targets 17). `prepareRelease`/`installDesktop` ship `jre/`; launchers prefer `jre/bin/java` when present, else `JAVA_HOME`/PATH.
- **Live verification:** temporary harness (deleted after use) against the installed app: `VERIFY install_step=Installed`, `loaded ... pkgFactory=keiyoushi.source.Generated sources=62`, `popular_en count=20` with real MangaDex titles; bundle contains `source.jar` (263,856 B) + `resources/` + `icon.png` + `meta.json`, no `classes.js`. Bundled-runtime launch with bogus `JAVA_HOME`: process path is `chimahon-desktop\jre\bin\java.exe`, window opens, no errors. `:apprun:checkAndroidLinkage` OK (`18085` classes, `0` gaps); `installDesktop` + `packageRelease` successful: unpacked `295.38 MB` incl. JRE (`app/` 90.28 + `lib/` 153.48 incl. zstd/Rhino removed + `jre/` 47.71), zip `217.38 MB` (`227,934,701` bytes). Without the JRE the unpacked app is ~247.67 MB (was 278.8 MB with transpiler+Rhino).

## 45. Build cleanup (Plan 3 items 1/2/4) & slim packaging (2026-12-16)

- **buildSrc cleaned:** deleted the 11 unused upstream convention files (`mihon.*.gradle.kts` ×6 + `mihon/buildlogic/*` ×5; no desktop module applied them) and trimmed `buildSrc` dependencies to ASM + Kotlin Gradle plugin API + Compose compiler plugin (still needed for `:apprun` plugin resolution) + Gradle API. `DesktopDeps.kt` (`mihonDir()`, desktopJar helpers) kept.
- **Catalogs single-sourced from upstream:** `settings.gradle.kts` and `buildSrc/settings.gradle.kts` now import `libs/kotlinx/androidx/compose/sy` directly from `../../mihon/gradle/*.versions.toml`; the five copied files under `desktop/gradle/` were deleted. Desktop-only additions (injekt-api/core, okhttp-jvm, SQLDelight JDBC drivers, jspecify, sqlite-jdbc, coroutines-swing, coil/lifecycle/savedstate JVM variants, skiko-awt, kxml2, paging-common) moved into `desktop.versions.toml` (`desktopLibs.*`) and all module references renamed; builds compile against the upstream catalogs.
- **Shims/stubs merged into the desktop source set:** `apprun/src/shims/kotlin` (34 files) and `src/stubs/kotlin` (11 files) moved into `src/jvmMain/kotlin`; `srcDir` entries removed. Note: during this merge the stub sources were briefly deleted by a faulty move and were reconstructed exactly from the shipped compiled classes (R/BuildConfig constants, databinding pattern incl. hand-built `ReaderErrorBinding`, `IShellInterface.Stub`, `IsDraggedStub`, MOKO `StringResourceStub`) — recompiled app behavior verified by linkage check + launches below.
- **Slim packaging:** new `:apprun:jarApp` ships app+desktopand classes as one compressed `app/app.jar` (**37.75 MB**, was 90.28 MB loose / 15,807 files); new `:apprun:stripSqliteJdbc` repacks sqlite-jdbc keeping only Windows/Linux-glibc/Musl x86_64+aarch64 natives (**3.57 MB**, was 13.72 MB). Unpacked install: **232.69 MB** (851 files, incl. 47.71 MB JRE), zip **203.42 MB** (`213,305,983` bytes). Deferred as unsafe without dedicated runtime verification: excluding MOKO `icu4j`/`batik` transitives (plurals/SVG paths may link them) and moving Android/mobile SDK jars to compileOnly (screens referencing them would crash on click).
- **Verification (zero changes to `mihon/`):** `:apprun:compileKotlinJvm`, `:apprun:checkAndroidLinkage` (`18085` classes, `0` gaps), `:apprun:installDesktop`, `:apprun:packageRelease` all successful; bundled-JRE launch with bogus `JAVA_HOME` runs from `chimahon-desktop\jre\bin\java.exe`, renders onboarding (screenshot), and creates DBs with the stripped sqlite natives.

## 46. Generated stubs & mobile-installer exclusion; ICU/Batik exclusion proven unsafe (2026-12-16)

- **Generated stubs (Plan 3 item 3, done):** new `buildSrc` task `chimahon.build.GenDesktopStubsTask` (`:apprun:generateDesktopStubs`, wired into `compileKotlinJvm` and the `jvmMain` source set) generates `R.kt` (both packages), `BuildConfig.kt` (both + `mihon.chimahon`), and `GeneratedBindings.kt` (20 layouts) into `apprun/build/generated/desktop-stubs/` from the upstream `mihon/` `res/` trees and layout XMLs. Semantics match the former hand stubs exactly (root always `RecyclerView`, generic inflate/bind only set root, hand-built `ReaderErrorBinding` with retry/open-in-webview). Dotted/dashed style names are sanitized to AAPT-style underscores. A small documented `EXTRA_R_FIELDS` table adds the ~70 AAR-contributed fields AGP merges but that do not exist under `mihon/res/` (appcompat/material/cast attrs, drawables, `aboutlibraries`, `locales_config`, etc.). The six hand-written stub sources were deleted.
- **Mobile APK installers excluded (Plan 3 item 3, done):** `:apprun` source excludes now drop the whole Android installer chain — `ShizukuInstaller`, `PackageInstallerInstaller`, `Installer`, `ExtensionInstallService`, `ExtensionInstallActivity`, upstream `AnimeExtensionInstaller`, and `mihon/app/shizuku/ShellInterface` — replaced by the single desktop leaf `DesktopAnimeExtensionInstaller.kt` (download-only JVM bundle writer mirroring the manga leaf; renamed so the filename-based exclude does not swallow it). The now-unused `IShellInterface.kt` AIDL stub was deleted. Legacy installer referenced only from the excluded chain.
- **ICU4J/Batik exclusion investigated and rejected with proof:** a byte scan of all shipped jars initially suggested no references, but `javap` on `lib-first/resources-jvm-patched.jar` shows `PluralsResource.getPluralMessage` directly calls `com.ibm.icu.text.PluralRules`/`ULocale` and `ImageResource.readSvg` rasterizes `.svg` resources through Batik. Excluding `icu4j` (13.89 MB) or the Batik/XMLGraphics set (~3.9 MB) would crash plural formatting and SVG image resources at runtime. Future option if size matters: extend the existing `patchMokoJvm` ASM patch to rewrite `PluralsResource` onto `java.text.PluralFormat` (present in the JDK 23-based bundled JRE) and `ImageResource` SVG handling onto Coil — not done now. Duplicate-variant jars (`guava-android` vs `guava-jre`: 1892 overlapping classes; Android compose `runtime.jar` vs `runtime-desktop`: 727 overlapping) likewise stay shipped; wildcard-classpath shadowing is order-dependent and removing a variant needs dedicated runtime verification.
- **Verification (zero changes to `mihon/`):** `:apprun:compileKotlinJvm`, `:apprun:checkAndroidLinkage` (`18057` classes — 28 fewer after installer exclusion — `0` gaps), `:apprun:installDesktop`, `:apprun:packageRelease` all successful. Sizes unchanged: unpacked **232.69 MB** (851 files, incl. 47.71 MB JRE), zip **203.42 MB** (`213,296,398` bytes). Bundled-JRE launch with bogus `JAVA_HOME` on a fresh temp profile runs from `chimahon-desktop\jre\bin\java.exe`, renders onboarding (screenshot), creates DBs, stderr free of linkage errors. Second launch on the real profile (`C:\Users\DrSaYeD\Chimahon`) reads the saved root pointer and lands straight on Library (screenshot).

## 47. Cleaner size methods: closure-trimmed jars & duplicate-variant removal (2026-12-16)

Researched alternative/complementary slimming methods; implemented the deterministic ones (no R8 rewrite of the whole app):

- **New `:apprun:trimLibJars` (`chimahon.build.ClosureTrimJarsTask` in buildSrc):** repacks allowlisted lib jars keeping only classes reachable from `app.jar` + patched `lib-first` jars + `META-INF/services` providers, over the union graph of all shipped jars. Edges are scanned from class bytes (slash names, `L…;` descriptors, dotted names) and restricted to real shipped classes, recovering tokens polluted by a Utf8 length byte. Reachability runs to a fixpoint with inner/outer-by-name closure (Kotlin lambda/companion/switch-map classes are often named only via their outer class; e.g. `Application_desktopKt$awaitApplication$2` → `YieldFrameClock`, `SnapshotStateKt__SnapshotMutationPolicyKt` — both initially missed, then fixed by the fixpoint + polluted-token recovery and verified present). Non-class entries copied verbatim. Results: `material-icons-extended-desktop` **36.02 MB → 0.68 MB** (229/11105 classes — the app uses ~220 icons), `material-desktop` 1.41 MB → 0.03 MB (11/486), `foundation-desktop` 4.52 → 3.77 MB, `material3-desktop` 4.23 → 3.36 MB, `ui-desktop` 3.54 → 3.05 MB, `guava-jre` 2.88 → 1.63 MB, `runtime-desktop` 1.86 → 1.79 MB, `animation-desktop`/`paging-common-desktop` trimmed likewise.
- **Duplicate Android-variant jars dropped** (desktop variant ships instead; app-referenced classes verified present in the desktop variant): `guava-*-android.jar` (2.80 MB), compose `runtime.jar` (1.88 MB), `paging-common.jar` (0.65 MB), `navigationevent*.jar` android variants (~0.08 MB). Also dropped `android-image-cropper-*.jar` (0.18 MB): its only app references are in the excluded Android `ReaderActivity`; zero references in `app.jar`/libraries/services.
- **Methods checked and not used:** max-recompressing `app.jar` (already DEFLATE-best: recompressed copy identical size); executing the trimmer against `kotlin-reflect`/stdlib/coroutines (reflection-loaded by name; kept whole — estimated remaining trim potential there is small); full-app R8 (extensions load reflectively against the host API surface, so whole-app shrinking is riskier than per-jar closure trimming and would not beat it on the leaf jars). `icu4j` (13.89 MB, the largest remaining jar) stays per §46's `javap` proof. Residual trim risk: a class referenced only reflectively by name from app code (no bytecode edge) in a trimmed jar would be missing; the app's static graph covers icons/compose/guava usage, and both launch checks below pass.
- **Verification (zero changes to `mihon/`):** `:apprun:installDesktop`, `:apprun:packageRelease` successful. Sizes: unpacked **186.62 MB** (845 files, incl. 47.71 MB JRE; was 232.69 MB), zip **159.71 MB** (`167,469,704` bytes; was 203.42 MB) — **−46 MB / −44 MB**. Bundled-JRE launches with bogus `JAVA_HOME`: fresh temp profile renders onboarding (screenshot, icons/theme cards intact), real-profile second launch lands on Library with nav/search/filter icons and FAB rendering (screenshot); stderr free of linkage errors.

## 48. Reader exit returns to the opening screen (navigation fix, 2026-12-16)

- **Bug:** exiting the reader always landed on Home/Library instead of the screen that opened the chapter. Cause in `desktop/Main.kt`: the reader was not part of the Voyager navigation stack — `ActivityStarter` set a `readerRoute` state that swapped the whole `Navigator` out for `DesktopReaderScreen`, and exit (`readerRoute = null`) remounted a fresh `Navigator` at its start screen (`HomeScreen`). The underlying stack (Manga details, History, Browse, …) was destroyed on open.
- **Fix:** the reader is now `DesktopReaderVoyagerScreen` (a Mihon `eu.kanade.presentation.util.Screen`) pushed onto the root `Navigator` by the `ActivityStarter` handler (installed inside the `Navigator` content lambda); its back action pops (`navigator.pop()` when `canPop`), returning to exactly the opening screen with its state intact. Re-opening the same chapter while it is already on top is ignored. The verification `reader:<manga>:<chapter>` route is now the root screen whose exit closes the app (`exitApplication`), and the onboarding gate explicitly skips that route. No `mihon/` changes.
- **Verification (zero changes to `mihon/`):** `:apprun:compileKotlinJvm`, `:apprun:checkAndroidLinkage` (`18059` classes, `0` gaps), `:apprun:installDesktop`, `:apprun:packageRelease` successful. Live on the real profile: `manga:15` renders the Manga screen → clicking Chapter 38.0 pushes the reader (real pages render, menu toggles up) → back arrow pops to the Manga screen with cover/chapter list intact (screenshots), not Home. Root `reader:15:1` exit closes the process cleanly. Note: the Dictionary tab still logs the pre-existing `UnsatisfiedLinkError: no dictionary_core` (Plan 4 native lib, unrelated — fixed in §50).

## 50. Desktop natives integrated: dictionary_core (renderer + hoshi + EPUB), anime loader, Batik trim (2026-12-17)

- **Native build (`desktop/native-build/`):** new CMake wrapper + `build.ps1` (SDK CMake 4.1 + MinGW-w64 g++ 15) compiling upstream sources **verbatim** from `mihon/` (read-only): `dictionary-renderer-core` (portable renderer: HarfBuzz/FreeType/libpng/zlib/SheenBidi/libunibreak/AGG/plutovg from `tools/native-dictionary/.deps`), `hoshidicts` (lookup engine + vendored glaze/zstd/libdeflate/utf8proc/xxHash), `native_epub` engine, and the JNI glue (`dictionary_core_jni.cpp`, `hoshidicts_jni.cpp`, `native_epub_jni.cpp`). Desktop-specific pieces are only: `shim/android/log.h` (stderr logger), `shim/android/bitmap.h` + `bitmap_shim.cpp` (jnigraphics `AndroidBitmap_*` over desktop `Bitmap.getPixels/setPixels`, with R/B byte-order compensation in lock/unlock), and `desktop_dictionary_fonts.cpp` (host font-directory scan replacing the Android NDK font matcher; `CHIMAHON_FONTS_DIR` override). `hoshidicts/src/memory/memory.cpp` already contains full `_WIN32` branches. Output staged flat and stripped: `dictionary_core.dll` **9.34 MB** (12.59 unstripped), deps only KERNEL32/msvcrt + shipped `libwinpthread-1.dll` (`-static-libgcc/-static-libstdc++`).
- **`word_audio_jni` is a graceful stub** (`word_audio_stub.cpp`): upstream mmaps an Android SAF fd, which has no desktop equivalent without a Kotlin-side redesign (pass a path instead of an fd). The stub loads cleanly and fails every op politely (`nativeOpen`→0, which `WordAudioDatabase` already handles); word-audio pronunciations degrade to "no audio" instead of `UnsatisfiedLinkError`. Real port = follow-up leaf redesign.
- **Gradle wiring:** `:apprun:buildNativeLibs` (Exec of `build.ps1`, Windows-only `onlyIf`, inputs = native-build + mihon cpp/renderer/deps trees) feeds `prepareRelease` (`native/*.dll` into install `native/`); launchers gained `-Djava.library.path` (`native/` in install, `native-build/out` for `desktopRun`/`desktopShow`).
- **Hoshi end-to-end verified natively:** crafted a minimal Yomitan dictionary (8-field term bank format per `yomitan_parser.cpp` — the 6-field v3-compact form is rejected) → `HoshiDicts.importDictionary` → hoshi format (`phf.table`/`blobs.bin`) → `createLookupObject`/`rebuildQuery` → `lookup("猫が好きです")` matched 猫 with glossary `["cat","feline animal"]`, `hasTerm(犬)=true`. Portable renderer verified: `openBatch → prepareDrawing → measurePortable` (host-font scan over `C:\Windows\Fonts`) `→ finishDrawing → rasterPortable` into a desktop `Bitmap` via the shim rendered text (494 inked pixels). Live app: Dictionary tab now renders with **no** `UnsatisfiedLinkError` (previously crashed a worker thread and wedged navigation).
- **Anime extension loader leaf:** upstream `AnimeExtensionLoader.kt` excluded; new `DesktopAnimeExtensionLoader.kt` (same `object AnimeExtensionLoader` API: `loadExtensions`, `loadExtensionFromPkgName`, `getExtensionPackageInfoFromPkgName`, `uninstallPrivateExtension`, lib-version consts 12.0–17.0) scans `filesDir/exts-anime/<pkg>/` bundles (meta.json + source.jar) and instantiates `tachiyomi.animeextension.class` reflectively (AnimeSource/AnimeSourceFactory), mirroring the manga leaf; no signature-trust gate (results are Success/Error only). Verified with a hand-built fake factory bundle: `loadExtensions` → `Success(Installed(... sources=[FakeSource]))`, packageInfo resolves. Anime *playback* (mpv) remains future work.
- **Batik closure-trimmed** (added to `trimLibJars` allowlist): xmlgraphics-commons 662→65 KB, batik-svggen 222→9 KB, total ≈ −1.3 MB. The `readSvg`-reachable core (bridge/anim/svg-dom/css/parser) stays nearly whole, as expected. Constant-pool audit over kept Batik classes + `ImageResource`: **0 missing references**.
- **Sizes:** unpacked **180.91 MB** (847 files: `native/` 9.43 MB new, `lib/` 82.13 MB), zip **149.44 MB** (`156,694,892` bytes). Verification: `:apprun:installDesktop` + `:apprun:packageRelease` successful (`checkAndroidLinkage` 18050 classes, 0 gaps); bundled-JRE launches (bogus `JAVA_HOME`) render onboarding/Library/Dictionary with clean stderr; zero changes to `mihon/`.
- **Plan 4 remainder (assessed, not yet implemented):** OCR CLOUD needs a drag-region-selection overlay in `DesktopReaderScreen` feeding `viewer.ocrRegions(...)` → `ReaderViewModel.rescanOcrRegions` (VM + `LensClient` HTTP already compiled; CLOUD engine needs no local models) — `onCropReOcr` is still `null` on desktop. Novels: `dictionary_core` now contains the EPUB engine, but `NovelReaderActivity` (ComponentActivity) still needs a desktop Voyager host + ActivityStarter routing + a test EPUB. Linux `.so` native build (same sources via g++/CMake on Linux) is future work; Windows is the shipped-verified platform.

## 51. Real anime extension live test: AniList via Yuzono repo (dex2jar + frame recompute) (2026-12-17)

- **Repo discovery:** Keiyoshi's `index.min.json` is now a 2-entry deprecation placeholder (current index is `index.pb`/full `index.json`); its catalogue is manga-only. The maintained anime catalogue is **Yuzono** (`https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json`, 240 anime extensions), but it publishes **APK only** under `apk/` — no `.jar` variants, so `DesktopAnimeExtensionInstaller`'s `.apk`→`.jar` URL swap 404s today (known gap below). AniYomi's own repo is wound down.
- **Test method (verification only, not shipped):** picked AniList (`eu.kanade.tachiyomi.animeextension.en.anilist` v16.16, GraphQL API — no scraping/bot walls), downloaded the APK, read its manifest with `aapt2` (entry class `.ExtensionGenerated`), converted `classes.dex` with dex2jar, then recomputed JVM stack-map frames with an ASM `COMPUTE_FRAMES` rewrite (219 classes, 0 failures — dex2jar output otherwise fails JVM verification with `VerifyError: Expecting a stackmap frame`). Assembled a desktop bundle exactly as the installer would (`source.jar` + text manifest + `meta.json` from the index entry) under a temp profile's `exts-anime/`.
- **New desktopand leaves found necessary by the live run:** `android.util.LruCache` (AniList details caching; LinkedHashMap LRU), `ActivityManager.getMemoryClass()` (Coil memory sizing), and `android.content.ComponentCallbacks2` + `Context.register/unregisterComponentCallbacks` + `Application implements ComponentCallbacks2` (Coil `AndroidSystemCallbacks`).
- **Live results (booted desktop graph, bundled JRE):** `AnimeExtensionLoader.loadExtensions` → `Success` (AniList, lang en, libVersion 16.0, 1 source); `getPopularAnime(1)` → **20 real titles** (Mado (2027), ONE PIECE, …); `getAnimeDetails` → title/author/description populated; `getSearchAnime("Naruto")` → **20 items, first = NARUTO**; `getEpisodeList` → 0 (AniList is a metadata source; not a stack failure). Image loader now also installs cleanly in-harness. Zero changes to `mihon/`.
- **Known product gap (next step):** in-app anime installs from APK-only repos (Yuzono) fail at download. Closing it means teaching `DesktopAnimeExtensionInstaller` the APK path: download APK → dex2jar-convert `classes.dex` → ASM frame-recompute → assemble bundle (dex2jar is Apache-2.0; ship a trimmed converter or reimplement the frame pass in buildSrc-style Java). Until then, JVM-jar repos (Keiyoshi-style manga flow) work in-app; anime browsing works for any bundle already on disk. **Closed in §52.**

## 52. APK support in both installers: dex2jar conversion shipped (2026-12-17)

- **Shared converter (`desktop/extension/ApkConverter.kt` + `BinaryManifest.kt`, apprun `jvmMain`):** `obtainJar(client, url, dir, pkg)` tries the `.jar` sibling first for `.apk` URLs; on failure downloads the APK and converts in-process: `classes*.dex` → JVM bytecode via dex2jar (`skipExceptions`), ASM `COMPUTE_FRAMES` rewrite with hierarchies resolved from the converted jar itself + app classpath (extension-internal types are invisible to ASM's default resolver; guessing `Object` produced wrong frames), binary-manifest parse (`BinaryManifestParser`: string pool + start-element attributes, bounds-checked) re-emitted as text XML, `res/`/`assets/` carried over. Wired into **both** `DesktopExtensionInstaller` (manga) and `DesktopAnimeExtensionInstaller` (anime), replacing their identical download blocks.
- **Size:** vendored minimal dex2jar subset in `desktop/dex2jar-libs/` (11 jars, **985 KB**: dex-translator/reader/ir/writer + ASM 9.5 set; excludes dex-tools' icu4j/antlr/ST4/dx) shipped via `lib/` fileTree dep. Final sizes: unpacked **181.90 MB** (858 files), zip **150.36 MB** (`157,659,588` bytes). License: dex2jar Apache-2.0.
- **Verified live through shipped code (booted desktop graph):**
  - *Anime installer path:* Yuzono AniList APK (`.jar` sibling 404s by design) → steps Downloading → Installing → **Installed** → loader `Success` → popular 20 real titles, search "Naruto" 20 items (first: NARUTO), details populated.
  - *Manga published-jar path (regression check):* Keiyoshi MangaDex via its release `.jar` URL through the modified manga installer → Installed → loader `Success` (62 sources) → popular 20 real titles, search "Naruto" 20 items.
  - *Manga APK conversion (direct converter test):* MangaDex APK converts and **loads** (62 sources, correct `pkgFactory` from binary manifest), but `getPopularManga` then fails verification: `VerifyError: Bad type on operand stack in putfield` in obfuscated `c0.intercept` — dex2jar merges two types into one local (frame says `Object`, field owner is the internal class). Reproduced identically with CLI dex2jar + three translator option combinations (`reUseReg`/`topoLogicalSort` variants) — an inherent dex2jar translation limitation for some obfuscated/R8-shrunk manga extensions, not a desktopand/loader bug. Keiyoshi manga users are unaffected (published `.jar` preferred); APK-only manga repos may hit this per-extension. Failures surface as extension load/call errors, never app crashes (loader already isolates per-bundle Throwables).
- **Verification:** `:apprun:installDesktop` + `:apprun:packageRelease` successful (`checkAndroidLinkage` 18056 classes, 0 gaps); zero changes to `mihon/`.

## 53. Dictionary import verified end-to-end; manga APK conversion limits measured (2026-12-17)

- **Dictionary imports (how they work on desktop — no new code needed):** Settings → Dictionary → import uses `rememberLauncherForActivityResult(OpenDocument)` whose desktop leaf is a Swing `JFileChooser` (zip filter via the activity-result leaf's MIME map) returning a `file://` Uri; `SettingsDictionaryScreen.importDictionaryFromStream` then copies `contentResolver.openInputStream(uri)` (desktopand `FileInputStream` leaf) to cache, calls native `HoshiDicts.importDictionary`, and commits via `DictionaryCommitter` into `getExternalFilesDir(null)/dictionaries/<kind>/<Title>`. Verified by exercising exactly those APIs in a booted-graph harness with a Yomitan test zip: resolver copy (555 B) → import `success=true terms=4` → commit to `external/dictionaries/term/TestDict` → `getDictionaryPaths` discovers it → `DictionaryRepository.lookup("猫が好きです")` returns the real match with glossary `["cat","feline animal"]`. OCR remains deferred per user instruction.
- **Manga APK conversion test #2 (MangaDNA, Keiyoshi release APK):** shipped `ApkConverter` converts and the manga loader isolates the failure (`Error` result, app unaffected), but the converted classes fail JVM verification at load (`Bad type on operand stack`: frame type `Object` not assignable to internal type `w`) — same dex2jar register-merge precision loss as MangaDex (§52), this time at class-load instead of first call. Pattern: **unobfuscated extensions convert cleanly** (AniList anime: full popular/search/details), **R8-obfuscated manga extensions (Keiyoshi release builds) frequently do not** — dex2jar merges dex registers of different types into one JVM local, and the strict JVM verifier rejects the resulting operand types that ART accepts. All three dex2jar translator variants (`reUseReg`/`topoLogicalSort` on/off) reproduce the MangaDex failure; CLI dex2jar + ASM frames fails identically, confirming a translator limitation rather than our frame recomputation.
- **Practical consequence:** manga users are unaffected (Keiyoshi publishes JVM `.jar`s, preferred by `obtainJar` and live-verified in §52); APK-only *manga* repos will be hit-or-miss per extension. APK conversion remains a best-effort fallback with per-extension variance, clearly surfaced as install/load errors rather than crashes. No code changes this section; sizes unchanged (181.90 MB / 150.36 MB zip).

## 55. Converter upgraded: dex2jvm replaces dex2jar — obfuscated manga APKs now convert (2026-12-17)

- **Search outcome:** maintained dex2jar forks (ThexXTURBOXx et al.) only fix crashes/signatures, not register-merge verification failures. The purpose-built successor is **dex2jvm** (kksimp/dex2jvm, Apache-2.0, pure-Java, no dependencies): designed to pass HotSpot's strict verifier incl. R8-minified apps (author benchmark: 1 rejected class vs dex2jar's 11,068 across test APKs), precise register typing via dataflow + class-hierarchy oracle (embedded AOSP API-36 hierarchy; `--classpath` override exists). Built from source at `--release 17` (matches app target; upstream build.sh targets 21) into a single **392 KB** jar — smaller than the dex2jar subset it replaces (985 KB, now removed). Vendored with LICENSE/NOTICE in `desktop/dex2jvm-libs/`; programmatic API `Main.run(List<byte[]>, Path) → classCount` used in-process (no subprocess).
- **`ApkConverter` rewrite:** conversion is now a single dex2jvm run over all `classes*.dex` (multi-dex native), output classes merged as-is (dex2jvm emits correct frames — ASM frame-fix pass deleted), plus APK resources and the synthesized text manifest as before. Failure = `Main.run` class count 0 → `null` → installer `Error` step.
- **Verified live through shipped code (booted desktop graph, bundled JRE):**
  - *MangaDex APK* (previously VerifyError in `c0.intercept` under every dex2jar variant): converts → loader `Success` (62 sources) → **popular 20 real titles, search "Naruto" 20 items**.
  - *MangaDNA APK* (previously VerifyError at load): converts → `Success` → **popular 24 real titles** (search returns 0 — site semantics).
  - *AniList installer path (regression):* Yuzono APK → Downloading/Installing/**Installed** → popular 20, search 20. Unchanged.
- **Sizes:** unpacked **181.31 MB** (848 files; `lib/` 82.52 MB / 245 jars — dex2jvm 392 KB replaces dex2jar+ASM 985 KB), zip **149.82 MB** (`157,101,152` bytes). Verification: `:apprun:installDesktop` + `:apprun:packageRelease` successful (`checkAndroidLinkage` 18055 classes, 0 gaps); zero changes to `mihon/`. Supersedes the §52–§54 conversion-limitation notes: APK-only repos (Yuzono anime, any APK-only manga repo) now have a reliable in-app install path, with per-extension variance reduced to dex2jvm's own residual rejected-class rate (~0–1 classes per app in its benchmarks).

## 54. Class-version downgrade experiment for converted APKs — negative result (2026-12-17)

- **Hypothesis tested:** dex2jar-emitted merges (frame type `Object` vs field-owner internal type, e.g. MangaDex `c0.intercept` putfield, MangaDNA load-time `w`) might pass the pre-Java-6 inference verifier if converted classes are downgraded to class-file version 49 (no StackMapTable; neither jar contains invokedynamic/BootstrapMethods, verified by scan). Experiment: ASM rewrite of the converted MangaDNA jar forcing `V1_5` and dropping frames (75/75 classes downgraded; ASM requires frame-dropping for ≤V1_5), loaded via the manga loader in a booted harness.
- **Result:** still `VerifyError`, different flavour — `(class: l0, method: a) Incompatible argument to function`. The underlying bytecode is genuinely mistyped after dex register coalescing (information ART tracks but dex2jar loses); no verifier flavour or frame computation can accept it. Combined with §52/§53 (all dex2jar translator flag variants + CLI dex2jar reproduce the MangaDex failure), conversion reliability is therefore: **unobfuscated extensions convert and run** (AniList anime, full popular/search/details), **R8-obfuscated manga extensions frequently do not**. This is accepted as a documented best-effort limitation: published-`.jar` repos (Keiyoshi manga) are unaffected and preferred; APK-only repos work per-extension. No project code changes; sizes unchanged (181.90 MB / 150.36 MB zip).

## 49. ICU4J removed: MOKO plural selection rewritten to a desktop CLDR bridge (2026-12-17)

- **What ICU4J did in this app (only thing):** plural-category selection for MOKO `PluralsResource`. Jar-wide scans (slash names, dotted names, `META-INF/services` bodies — §46) found exactly one call site: `PluralsResource.getPluralMessage` → `ULocale.forLocale` + `PluralRules.select(quantity)` → bundle key `key + "." + keyword`, falling back to `key + ".other"`. The other ~1,650 ICU classes (collation, transliteration, Unicode data) were dead weight. Caveat recorded: these scans cannot prove a negative for future extension jars or string-constructed reflective names; no evidence of either exists today.
- **Correction to the §46 plan:** `java.text.PluralFormat` does **not** exist in JDK 23 (`javap` confirms) — that API was never shipped. The replacement is therefore a direct integer-CLDR implementation: new `desktopand.PluralKeyword.select(Locale, int)` (pure Java, no JDK-version dependency) implementing CLDR cardinal rules for all 62 shipped bundle locales plus legacy codes (`iw`→`he`, `in`→`id`, `tl`→`fil`). Notable rules derived by probing ICU4J 73.1 (initial bridge had 192/2948 diffs, fixed to 0): sr/hr/bs/sh have no integer `many`; `he` is one/two/other only; `fil`/`ceb`/`tl` are "one unless last digit ∈ {4,6,9}"; `lt` has no integer `many`; `fr`/`pt` gain `many` at exact millions (`pt` also counts 0 as `one`, as do `as`/`bn`/`hi`/`kn`); `cs`/`sk`/`da` have no millions special cases; `cv`/`sa`/`sah` are always `other`; `tr` is simple one/other. Final validation: **2948/2948 keyword-identical to ICU4J** (65 locales incl. legacy codes × quantities 0–2,000,000).
- **ASM patch (`PatchMokoJvm.patchPluralsResource`):** `getPluralMessage(Locale,int)` body replaced with identical bundle logic calling `PluralKeyword.select`. Two pitfalls found by testing: (1) returning the writer-bound visitor lets ASM append the original body after the replacement (unreachable but keeps ICU refs) — fixed by buffering in a wrapper visitor that emits at `visitEnd`; (2) the new branch target requires `COMPUTE_FRAMES` (`VerifyError: Expecting a stackmap frame`). Regenerated `resources-jvm-patched.jar` contains zero `com/ibm/icu` references (byte scan), and a jar-wide rescan of the shipped install finds **no jar referencing ICU**.
- **Behavior parity harness:** baseline captured pre-patch through the real `PluralsResource` (301 cases: 23 locales × 13 quantities, bundle-parent fallback, negative quantities) with ICU on the classpath; post-patch run (patched jar + `desktopand.jar`, **no ICU**) is byte-identical.
- **Packaging/docs:** `icu4j-*.jar` excluded in `prepareRelease` with an explanatory comment; `PatchMokoJvm` carries the failure-signature comment. **If plurals ever break** (`NoClassDefFoundError: com/ibm/icu/text/PluralRules` on first plural): check `PatchMokoJvm.patchPluralsResource` first (an upstream MOKO rename of `getPluralMessage` silently restores ICU calls), then re-run the §46 scans. Sizes: unpacked **172.75 MB** (844 files), zip **146.74 MB** (`153,868,472` bytes). Verification: `:apprun:installDesktop` + `:apprun:packageRelease` successful (`checkAndroidLinkage` 18059 classes, 0 gaps, 475 `:desktopand` classes); bundled-JRE launch with bogus `JAVA_HOME` renders onboarding, stderr clean. Zero changes to `mihon/`.

## 56. Word audio, native novel reader, and desktop OCR wiring (2026-12-18)

- **Word audio JNI & in-process playback:** replaced `word_audio_stub.cpp` with `desktop/native-build/word_audio_desktop.cpp` linked against `desktop_sqlite_amalgamation` (`chimahon/src/main/cpp/sqlite/sqlite3.c`), backed by `ParcelFileDescriptor` desktop fd/path helpers. Implemented `android.media.MediaPlayer` on top of `javax.sound.sampled` plus `mp3spi`, `vorbisspi`, and `concentus` (Ogg Opus) for WAV/MP3/Ogg Vorbis/Ogg Opus local files and `http(s)://` URLs.
- **Native novel reader & scroll interop:** added multi-listener `ViewHooks` invalidation/layout hooks, `ViewGroup` touch forwarding, `ScrollView`/`HorizontalScrollView` measurement/scroll clamping/drag support, wheel dispatch in `DesktopViewHost`, direct canvas repainting in `AndroidView`, and `DesktopNovelReaderScreen`/`DesktopNovelVoyagerScreen` wired via `Main.kt` (`ActivityStarter` extras + `noveldir:` route).
- **Desktop OCR wiring (`desktop/` only):**
  - Enabled `HAS_LOCAL_OCR = true` in `GenDesktopStubsTask`.
  - Updated `screenai_jni.cpp` to resolve `lib/windows-x64/chromescreenai.dll` and `lib/linux-x64/libchromescreenai.so` in addition to root paths.
  - Added desktop `DesktopModelDownloader.kt` (excluded upstream `ModelDownloader.kt` in `appExcludes`), targeting `Chimahon/chimahon-local-models` `v2.8` archives (`screenai-<platform>.zip`, `paddle-ocr-<platform>.zip`), desktop `importFromUri`, and in-app pill feedback via `ToastHooks` + `Main.kt`'s `DesktopToastOverlay`.
  - Added `desktop.ocr.ScreenAiNative`, `chimahon.local.ocr.LensEngine` (scaling to `nativeMaxDimension()`, premul RGBA conversion, Chrome `VisualAnnotation` protobuf decoding via `kotlinx.serialization.protobuf`), and `chimahon.local.ocr.PaddleOcrEngine` (loading `libpaddle_ocr.{dll,so}` directly via `bitmap_shim.cpp` against `android.graphics.Bitmap`).
  - Documented `v2.8` ScreenAI mismatch: `paddle-ocr-<platform>.zip` matches `libpaddle_ocr` + all 5 models, whereas `chromescreenai.{dll,so}` (`AuroraWright/screenai_ocr`) expects Chrome `gocr/gocr_models/` layout rather than Android's `third_party/lens/` pack in `screenai_models/`.
- **Build & linkage verification:** `:apprun:prepareRelease :apprun:checkAndroidLinkage --no-daemon --offline` succeeded (`BUILD SUCCESSFUL in 7m 35s`): `checkAndroidLinkage: OK (18121 app/module classes verified against 479 :desktopand classes; 0 gaps)`. Release directory (`desktop/apprun/build/release/chimahon-desktop`): **183.87 MB** (`app/` `37.95 MB`, `lib/` `83.34 MB`, `lib-first/` `1.71 MB`, `native/` `10.97 MB` [`dictionary_core.dll` `8,774.0 KB`, `word_audio_jni.dll` `1,342.2 KB`, `chimahon_screenai_jni.dll` `1,058.6 KB`, `libwinpthread-1.dll` `55.0 KB`], `res/` `2.20 MB`, `jre/` `47.71 MB`). Zero modifications outside `desktop/` and zero changes to `F:\sohil\github\mihon`.

## 57. ScreenAI v2.9 Chromium gocr models, DataStoreFile fix, Reader OCR UI, and live dual-OCR verification (2026-12-18)

- **ScreenAI `v2.9` release (`Chimahon/chimahon-local-models` commit `0588f87`):** updated `release-models.yml` to pull Chromium's CIPD package `chromium/third_party/screen-ai/linux` (`resources/gocr/gocr_models/...`), strip Chromium's proprietary binaries, and pair `gocr/gocr_models/` (multiscript detection + recognition models) with our compiled `chromescreenai.dll` / `libchromescreenai.so`. Updated `DesktopModelDownloader.kt` (`MODELS_VERSION = "2.9"`) to verify `gocr_group_rpn_text_detection_model_2024_q4.tflite`, `gocr_group_rpn_text_detection_config_2024_q4_chrome.binarypb`, `gocr_line_recognition_omni_mobile_chrome_multiscript_2024_q4.binarypb`, and `lib/<platform>/chromescreenai.{dll,so}`.
- **`androidx/datastore/DataStoreFile` fix (`desktop/` only):** added `androidx.datastore:datastore-android:1.3.0` (`androidxDatastoreDatastoreAndroid`) to `desktop/gradle/desktop.versions.toml` and `:apprun` `build.gradle.kts`, resolving the `NoClassDefFoundError` thrown by `NovelReaderSettings.preferencesDataStore`.
- **Reader OCR UI & `ImageDecoder` bridge (`desktop/` only):**
  - Added `ImageDecoder$Companion.newInstance$default` in `desktop/desktopand/.../ImageDecoder.java` (invoked by `OcrBitmapDecoder.decodeWithReaderDecoder`).
  - Wired `DesktopReaderScreen.kt` to pass `ReaderAppBars` OCR parameters (`onToggleOcr`, `onSelectOcrSource`, `ocrState`, `activeOcrSource`, `ocrMenuExpanded`, `onOcrMenuDismiss`), reader viewer OCR callbacks (`onShowOcrPopup`, `onShowOcrSelectionPanel`, `onDismissOcrPopup`), `OcrProgressHud`, `OcrRegionSelector`, `OcrSelectionPanel` (incl. `rescanOcrRegion`), `OcrSearchDialog`, `OcrLookupPopup`, `DictionaryNativeWarmup`, and Escape handling matching `ReaderActivity`.
- **Live dual-OCR harness verification (`OcrVerify.kt` against prepared release bundle + `test-profile-v29`):**
  - `checkForUpdates=true latestVersion=2.9`
  - **Paddle OCR** (`68ms` init): horizontal `260ms` -> `今日は図書館で勉強します`, `猫が好きです`, `Hello Chimahon OCR` (all `horizontal`); vertical `151ms` -> `明日は晴れです` (`vertical`).
  - **Chrome ScreenAI `v2.9`** (`39ms` init): raw horizontal (`3` regions `dir=LTR`) -> `今日は図書館で勉強します`, `猫が好きです`, `Hello Chimahon OCR`; raw vertical (`1` region `dir=TTB`) -> `明日は晴れです`; merged blocks match `3` horizontal + `1` vertical; Korean test -> `단톡방을 나갔다` (`horizontal`).
- **Build & linkage:** `:apprun:prepareRelease :apprun:installDesktop :apprun:checkAndroidLinkage --no-daemon --offline` succeeded (`BUILD SUCCESSFUL in 46s`), plus `:apprun:checkAndroidLinkage --rerun-tasks --no-daemon --offline` (`checkAndroidLinkage: OK (18141 app/module classes verified against 479 :desktopand classes; 0 gaps)`). Both `desktop/apprun/build/release/chimahon-desktop` and `desktop/build/install/chimahon-desktop` measure **183.96 MB** (`app/` `38.01 MB`, `lib/` `83.36 MB`, `lib-first/` `1.71 MB`, `native/` `10.97 MB`, `res/` `2.20 MB`, `jre/` `47.71 MB`). Zero modifications outside `desktop/`.

## 58. Clean-Gradle pass: QuickJS-JVM novel plugins, source-built dex2jvm, catalog hygiene (2026-12-18)

Rule applied: dependencies resolve from the toml catalogs only — no vendored jars, no `fileTree` deps, no inline version strings in build files.

- **QuickJS (novel extensions unblocked):** `desktopJarImpl(desktopLibs.ioGithubDokar3QuickjsKtAndroid, "aar")` in `:apprun` + `:core:common` replaced with `implementation(libs.quickjs.kt)` (upstream KMP root, `1.0.0-alpha13`), resolving `io.github.dokar3:quickjs-kt-jvm` from Maven Central (verified present incl. alpha13). The JVM jar (`quickjs-jvm.jar`, 2,197,963 B) bundles natives for `windows_x64`, `linux_x64`, `linux_aarch64`, `macos_x64`, `macos_aarch64`. Upstream `NovelPluginRuntime`/`SimpleLNReaderSource` now execute verbatim on desktop (previously the Android AAR's `.so` could not load).
- **Novel live test** (temporary harness against the prepared bundle, deleted after): `NovelPluginManager.addRepository("LNReader Plugins", https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0)` → `available=394`; install ArNovel → `SimpleLNReaderSource` via QuickJS fetch bridge + JS Cheerio: popular=12, details populated (author Junkdog), chapters=279, chapter content `Html` 4,822 chars — **PASS**. First candidate Komga failed as expected (self-hosted server required, FETCH status=0).
- **dex2jvm from source:** vendored `desktop/dex2jvm-libs/dex2jvm.jar` (392 KB) deleted. Checked first: not on Maven Central (0 results); JitPack lists the repo with zero builds (upstream ships only `build.sh`, no Gradle/Maven build). Now a pinned git submodule `desktop/dex2jvm-src` @ `6041373` (v1.0.2404) built by the new `:dex2jvm` `java-library` Gradle subproject (`--release 17`, `src/main` only, resources included); `:apprun` depends on `project(":dex2jvm")`. Built jar 451,796 B. Conversion smoke through shipped `ApkConverter`: AniList APK (88,549 B) → 219 classes — **PASS**. `Main.run(List<byte[]>, Path)` is the only API used (1 call site).
- **Catalog hygiene:** inline versions in `desktop.versions.toml` → `version.ref` (`okhttpJvm`, SQLDelight ×2 reusing `v9`, `sqliteJdbc`, `kxml2`, `pagingCommon` reusing `v19`, `mp3spi`/`vorbisspi`/`concentus`); Compose plugin `1.12.2` → `desktopLibs.plugins.composeDesktop` + `desktopLibs.composeRuntimeDesktop`; buildSrc ASM → `desktopLibs.asm` (desktopLibs catalog added to `buildSrc/settings`). Remaining documented pin: R8 `9.1.29` buildscript classpath in `settings.gradle.kts` pluginManagement (catalogs unavailable there).
- **Anime beyond AniList** (temporary harness, deleted): AnimePahe (`aniyomi-en.animepahe-v16.60.apk`, 68,725 B) — **CONVERT_PASS + LOAD_PASS** (`.ExtensionGenerated` → AnimePahe source) but popular browse fails inside `CloudflareInterceptor.shouldIntercept` (`peekBody` on a closed response; the desktop WebView leaf cannot solve the Cloudflare challenge — site-specific gap, not conversion). KickAssAnime (`v14.65`, 85,189 B): CONVERT+LOAD PASS, popular=24 real titles, details populated, episodes=11 — **PASS**; `getSearchAnime("Naruto")` fails inside the extension with an empty-list error (non-fatal, site search semantics).
- **Build & size:** `:apprun:prepareRelease` BUILD SUCCESSFUL (ASM linkage gate included, 0 gaps). Final bundle **185.97 MB** unpacked / 856 files (`lib/quickjs-jvm.jar` whole/untrimmed incl. natives; `lib/dex2jvm.jar` 451,796 B built) vs 183.96 MB in §57 — delta is mostly the QuickJS desktop natives. Bundled-JRE launch with bogus `JAVA_HOME` on a fresh temp profile stayed alive 30s with clean stderr. Zero changes to `mihon/` sources (edits confined to `desktop/` + `.gitmodules`).
- **Not done here (remaining cleanups):** `desktop.versions.toml` lines 94–231 still duplicate the upstream catalogs under opaque `v0`..`v81` keys (migrate references to upstream accessors when convenient); `:apprun:buildNativeLibs` keeps `local.properties`/`ANDROID_HOME` CMake discovery and `generateJlinkRuntime` keeps `java.home`/`JAVA_HOME` discovery as optional overrides.

## 59. MPV desktop natives: fork CI + build-time consumption (WIP - stopped 2026-12-18)

Stopped mid-verification. Do not assume any desktop MPV binary works yet.

- **Approach (Option 1):** in-process copy of the fork's patched libmpv behind the upstream Android classes (`is.xyz.mpv.MPVLib` / `BaseMPVView` from the `aniyomi-mpv-lib` AAR, unchanged). The fork is `Chimahon/aniyomi-mpv-lib` (remote still redirects from `sohilsayed/aniyomi-mpv-lib`), fork `master` single commit `461bd0c` (force-pushed several times while iterating; the previous `codex/native-subtitle-lookup` branch was deleted earlier and its tip merged into `master`).
- **Fork JNI glue built for desktop** (`-DMPV_DESKTOP -DMPV_DESKTOP_THUMBNAIL_STUB`): desktop guards in `app/src/main/jni/`: stdio log, no `av_jni`/`libavcodec/jni.h`, `void**` cast on `AttachCurrentThread` (Windows JNI), `wid` read from `Surface.nativeHandle` (`jfieldID "nativeHandle" "J"`), optional `mpv_set_subtitle_text_filter` and `grabThumbnail` stubs. Android build paths are unchanged (macros undefined there). On Linux the real subtitle filter API is present (patched mpv); on the still-unverified Windows path it relies on the same patched mpv.
- **Fork CI** `.github/workflows/build_mpv_desktop.yml`: builds patched mpv + trimmed static ffmpeg from the fork's own `buildscripts` (no stock downloads) and uploads `mpv-desktop-<classifier>.zip` to the same tag release as the Android AAR (`8.1.2.mpv4`).
  - **Linux verified:** `build-linux` (ubuntu-24.04, `buildall.sh --arch linux64`, glue + strip + `$ORIGIN` rpath) uploaded **`mpv-desktop-linux-x86_64.zip` 17,022,914 B** containing stripped `libmpv.so.2` + `libplayer.so`.
  - **Windows unverified at stop:** cross-mingw GCC 13 on Ubuntu was abandoned after libplacebo float `std::from_chars` (needs GCC 14 libstdc++) and mpv d3d11 helper link errors; replaced with native `windows-latest` + MSYS2 UCRT64 job running `buildscripts/desktop/build_windows_msys2.sh` (GCC 16, real Windows headers, `-Dd3d-hwaccel=disabled` since shaderc/spirv-cross are absent). The 2026-12-18 15:50 run `50329558664` reported success but was a **false green** (script ran with `bash script.sh`, so the `-e` shebang flag did not apply; failing commands were ignored). **The release asset `mpv-desktop-windows-x86_64.zip` is a bogus 33 KB zip (only `libwinpthread-1.dll` + LICENSE) from that run.** Fixes applied in `461bd0c` and dispatched in run `50332551949` but not checked before stopping: `set -euo pipefail`, `core.autocrlf=false` + patch-file LF normalization before `download-deps.sh`, libxml2 `autogen.sh` (pinned archive has no `configure`), Windows-style `PKG_CONFIG_LIBDIR` (`cygpath -m`). Any subsequent failure in that run needs reading; on success the Windows asset is overwritten (`--clobber`).
- **Desktop consumption (uncommitted in `mihon-desktop` working tree at stop):** Option 1 = build-time library, not runtime download / not vendored. `desktop/gradle/desktop.versions.toml`: `vmpvDesktop = "8.1.2.mpv4"` + `mpvDesktop = io.github.chimahon:mpv-desktop`; `desktop/settings.gradle.kts`: Ivy repo on `https://github.com/Chimahon/aniyomi-mpv-lib/releases/download`, pattern `[revision]/mpv-desktop-[classifier].[ext]`, artifact-only metadata; `desktop/apprun/build.gradle.kts`: `mpvDesktopNative` configuration (`windows-x86_64`/`linux-x86_64`), `extractMpvDesktop` Sync task to `build/mpv-desktop`, wired into `desktopRun`/`desktopShow` library path and `prepareRelease` `native/` copy (`*.dll, *.so, *.so.*, *.dylib`). `:apprun:help` configured successfully; extraction/resolution against the real Windows asset not yet run. Not committed; the 12 uncommitted doc edits from the other session are also still pending.
- **Spike evidence (temp only, deleted):** verbatim fork JNI glue + official libmpv v0.42.0 (client API 2.6) on Windows passed `create -> vo=null -> init -> observeProperty -> loadfile(av://lavfi:...) -> FILE_LOADED -> time-pos advancing -> property reads (path/duration/pause) -> destroy -> MPV_SPIKE_PASS`, using a `gendef`/`dlltool`-renamed `mpv.dll` import library. (Official libmpv DLL was 152 MB unstripped and lacks the fork's subtitle filter API; not the shipping artifact.)
- **Not implemented yet:** `desktopand` `SurfaceView` native-handle leaf + `SwingPanel` child-window embedding host for `BaseMPVView`/`PlayerActivity` desktop route; AAR asset extraction (`cacert.pem`, `subfont.ttf`); real episode playback verification; Linux runtime test. Also note MPV's Windows `gpu` path depends on libplacebo/D3D11 with `d3d-hwaccel` disabled, unverified.

## 60. Novel reader host fonts (Skia, no font paths) and anime install notifications (2026-12-18)

- **Novel reader failed on desktop:** `NativeReaderView.resolveFontPath()` (`mihon/app/src/main/java/chimahon/novel/ui/reader/NativeReaderView.kt:842-869`) only probes Android `/system/fonts/...` paths; on Windows none exist, so it returned `/system/fonts/Roboto-Regular.ttf` and `NativeEpub.openDocument` threw `RuntimeException: cannot open font face`. It also did not understand desktop Java `file:/C:/...` URIs for custom fonts.
- **Clean host-font discovery (`desktop/apprun/.../desktop/epub/HostFontProvider.kt`):** uses the platform font manager via Skia `FontMgr.default` (DirectWrite / CoreText / fontconfig) — **no hardcoded font directory paths**. It resolves serif/sans/CJK faces by family list + glyph-coverage scoring (A/漢/あ/한; picks e.g. Times New Roman for serif, Malgun Gothic for CJK on Windows), then rebuilds a valid single-face SFNT file from the typeface's table data (`TypeFace.tableTags/tableSize/tableData`, table checksums + `head.checkSumAdjustment`) into `<cacheDir>/host-fonts/*.ttf`, cached. Requested Android `/system/fonts/...` names are mapped to roles; since desktop `resolveFontPath()` always falls back to the last candidate, `Roboto-Regular.ttf` is treated as the "System Serif" fallback and `NotoSerifCJK-Regular.ttc` as the "System Sans-Serif" fallback. Existing `file:` URIs / native paths pass through.
- **Desktop `NativeEpub` leaf (`desktop/apprun/.../desktop/epub/NativeEpub.kt`, same FQCN `chimahon.nativeepub.NativeEpub`):** upstream `chimahon/nativeepub/NativeEpub.kt` is excluded in `:apprun` (note: Gradle `srcDir(...).exclude(...)` is set-wide, so the leaf lives at a different file path with the same package); the leaf's `openDocument` resolves the font path via `HostFontProvider` and calls `openDocumentNative`. To keep the upstream `native_epub_jni.cpp` verbatim, `desktop/native-build/CMakeLists.txt` attaches a per-source `COMPILE_DEFINITIONS` rename (`..._openDocument` -> `..._openDocumentNative`) in the `dictionary_core` target-directory scope (`set_property(SOURCE ... TARGET_DIRECTORY dictionary_core ...)`, because the target is created in the `dictionary-renderer-core` subdirectory). Verified rebuilt DLL exports `Java_chimahon_nativeepub_NativeEpub_openDocumentNative`.
- **Verification (temporary harness, deleted; bundled JRE against release bundle, fresh profile):** resolved `/system/fonts/Roboto-Regular.ttf` -> `latin-serif 'Times New Roman'` (1,206,884 B), `/system/fonts/NotoSerifCJK-Regular.ttc` -> `cjk-sans 'Malgun Gothic'` (13,457,164 B); opened the user's real 40,697,456 B local EPUB -> `openBook` nonzero, `openDocument OK` for both paths (`pages=1`, `renderPageInto` wrote 1,920,000 B) — **FONT PASS**.
- **Anime extensions did not appear (and converted APKs repeatedly):** `DesktopAnimeExtensionInstaller` wrote `exts-anime/<pkg>/` and set `InstallStep.Installed` but never called `AnimeExtensionInstallReceiver.notifyAdded/notifyReplaced` (unlike the manga leaf's `ExtensionInstallReceiver`), so upstream `AnimeExtensionManager` (`AnimeExtensionInstallReceiver(InstallationListener())`) never updated `installedExtensionMapFlow`; `AndroidAnimeSourceManager.catalogueSources` (Browse) and the installed extension list stayed stale until restart, and a second Install click ran a **second** conversion (observed: AnimeKhor `ApkConverter` line twice; both `animekhor` and `anikoto` bundles were on disk). Also `uninstallApk` never sent `notifyRemoved`.
- **Fix (`DesktopAnimeExtensionInstaller.kt`):** records `existed = meta.json exists`; after `writeMeta` calls `notifyReplaced` (existing) / `notifyAdded` (new) before `Installed`; `uninstallApk` calls `notifyRemoved(context, basePkgName)`. An in-flight install flow is shared per `jobKey` (`activeFlows`) so a duplicate click returns the running flow instead of cancelling and starting a parallel blocking HTTP/dex2jvm conversion that would race on the same bundle dir.
- **Verification (same harness, temp profile, Yuzono AniKoto APK):** `install step=Installed` -> manager's `installedExtensionsFlow` contains `eu.kanade.tachiyomi.animeextension.en.anikoto` without restart, `AndroidAnimeSourceManager.catalogueSources` = `[Local anime, Anikoto, YouTube]` (Browse sees it); `uninstallExtension` -> removed from manager list and Browse catalogue — **ANIME PASS**.
- **Build:** `:apprun:buildNativeLibs` + `:apprun:prepareRelease` BUILD SUCCESSFUL (ASM linkage gate 0 gaps); temp harness removed and final `:apprun:prepareRelease` rebuilt (`app.jar` harness-free). Working tree also carries the other session's in-progress MPV player changes (desktop `mpv.dll`/res assets were picked up by these builds; Windows release asset now valid 19.9 MB at fork `7299ecc`).

## 61. OCR dictionary popup + highlight: missing dictionary assets (2026-12-21)

- **Bug:** tapping an OCR word in the reader showed a broad wash over the active block but the dictionary popup never appeared. Log per tap: `OCR tap: lookup offset=...` then `Failed to prepare dictionary render plan — Asset not found: dictionary/base.css` (`DictionaryEntryCompose.preloadDictionaryBaseCss`). The matched-term refinement (`onTermMatched` -> `refineActiveOcrBlock`) runs after render-plan preparation in `OcrLookupPopup`, so it never completed; only the active-block background remained visible, which reads as a wrong highlight.
- **Root cause:** `chimahon/src/main/assets/dictionary/**` (`base.css`, core licenses) was never packaged into the desktop bundle (only `app/` res + mpv assets were copied). `:apprun:prepareRelease` now also copies `chimahon/src/main/assets/dictionary/**` into `res/assets/` (same copy-if-present pattern as `client_secrets.json`). No shared code changed; Android was unaffected because AGP packages module assets automatically.
- **Verification (live `reader:15:5`, real profile):** tap on 後 -> popup shows 後 (behind/rear) with example sentence; temporary paint logging (since removed) confirmed the highlight segment lands exactly on the tapped character (line rect + char span for the matched range, scaleComp=1.0, density=1.0); second tap （一位） also correct. Final `:apprun:prepareRelease` BUILD SUCCESSFUL, `checkAndroidLinkage: OK (18234 classes, 0 gaps)`; `res/assets/dictionary/base.css` present in bundle. Note: the four `desktop/overrides` leaves (MangaScreen two-pane + tabs, compact chapter row, MangaInfoHeader caret fix, WebView default-browser) were accidentally deleted during this session's cleanup and reconstructed from the shared originals; `manga:15` screenshot re-verifies two-pane layout, compact rows, and description caret.

## 62. Build-time shim gate: runtime library wrappers scanned (2026-12-22)

- **Problem:** `checkAndroidLinkage` only scanned app/bridge classes for direct `android.*` references (`0` gaps) and missed missing shims invoked inside AndroidX wrappers: `androidx.core.content.ContextCompat.getExternalFilesDirs` -> missing `android.content.Context.getExternalFilesDirs(String)` (Data settings crash) and `androidx.biometric.BiometricManager` -> missing `android.hardware.biometrics.BiometricManager` (security settings crash).
- **Change:** `CheckAndroidLinkageTask` now also scans the shipped runtime jars (`runtimeJars` = `main.runtimeDependencyFiles` + patched `lib-first` jars) for library methods called directly from app/module bytecode and checks their bytecode for missing framework shims. `maxWrapperDepth` defaults to `1` (override with `-Pchimahon.linkageWrapperDepth=<n>`); the report (`desktop/app/build/reports/android-linkage.txt`) adds `LIBRARY_WRAPPER_*` and `LIBRARY_MISSING_*` sections, and failures name both the library wrapper and the app caller.
- **Verification:** `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:checkAndroidLinkage` first failed with `0` app/module gaps and `14 missing classes, 31 missing methods, 0 missing fields referenced from runtime library wrappers (6183 methods in 1469 classes scanned)`, including `C android/hardware/biometrics/BiometricManager` (`AuthenticatorUtil.isAuthenticationSupported`) and `M android/content/Context.getExternalFilesDirs(String)` (`DiskUtil.getExternalStorages`). The reported shims were then implemented under `desktop/android-shims` (BiometricManager + Context service wiring; Context.getExternalFilesDirs/ContextWrapper forwarding, getMainLooper, getText; Activity.recreate; Bundle overloads + EMPTY; Size/SizeF/Pair; InsetDrawable; PopupWindow.OnDismissListener; Window.Callback; DialogInterface.OnKeyListener; AccessibilityManager; AnimationUtils; AppWidgetManager/AppWidgetProviderInfo; AudioFocusRequest; NetworkSpecifier; MediaSessionCompat.Token; Html.fromHtml overload; View.findViewById; EditText.getEditableText; TypedArray dimension/drawable accessors; Resources.updateConfiguration). Final run: `checkAndroidLinkage: OK (18362 app/module classes verified against 500 :desktopand classes, 6183 runtime wrapper methods verified; 0 gaps)`; `:desktop:app:prepareRelease` BUILD SUCCESSFUL. Also merged the open `7hosi` PRs on `feat/desktop`: #237 (GCC 16 `cstdint` include for hoshidicts), #238 (Data settings external-storage shims), #239 (biometric-unavailable shim).

## 63. Windows: library, readers, player and settings (2026-12-24)

Live runs on Windows 11 against an isolated profile, with mock AnkiConnect, SyncYomi and Jellyfin servers.

- **Data:** database creation, upgrade 56 -> 59 with identical row counts, concurrent transactions, backup restore, sync upload and restore, value types of stored settings after a restart.
- **Extension settings:** settings screens of 358 installed sources opened without failures.
- **Manga reader:** paged, double page and long strip modes; automatic page layout, resize, cropped borders, chapter transitions, page errors, OCR lookup and recursive popups; CBZ and PDF chapters; CBZ download from an online source.
- **Novel reader:** vertical, paged and continuous modes, mouse wheel, lookup, chapter list, statistics, appearance.
- **Player:** playback, seek, resume, seasons, subtitle selection, dialogs and lookup above the video, Anki card with video frame, episode download and offline playback.
- **Background work:** scheduled sync and backup run at start when overdue.
- **Known gaps:** sentence audio and animated clips for player cards need FFmpeg, which isn't shipped; the prebuilt `player.dll` garbles supplementary characters in subtitles; retrying a failed network page is untested.
- **Build:** `checkAndroidLinkage` reports 0 gaps.

## 64. Windows: embedded WebView and YouTube (2026-12-24)

- **Harness** against a local server: engine download and start, page callbacks on the main thread, script results, JavaScript interfaces (also on the first page), request headers, user agent, redirects, interception, popups, history, HTTP and load errors, cookies in both directions and across restarts, wheel and keyboard input.
- **Cloudflare:** a managed challenge passed without interaction and its clearance cookie reached `CookieManager`; challenges that ask for a click are untested.
- **WebView screen:** drawing, links, text input, wheel, resize, menus above the page, back, forward, Escape, 150% display scaling; closing the app ends the engine processes.
- **Extensions using WebView:** MangaFire, Mangaraw.best, Zebrack and DM5 return popular entries, chapters and pages.
- **YouTube:** search, playback with separate audio track, resume, return to the search results.
- **Known gaps:** see `WebView` in `stub-registry.md`; the first use waits for a download of about 170 MB; login activities of E-Hentai are not hosted.
