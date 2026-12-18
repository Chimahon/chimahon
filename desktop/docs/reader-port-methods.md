# Reader port methods — least-work, zero-touch analysis

> **Handoff notice (2026-12-18):** historical pre-implementation method study. Both manga and novel readers now compile upstream Chimahon logic/viewers untouched from `<repo-root>/` via `mihonDir()`: manga runs real `PagerViewer`/`WebtoonViewer`/SSIV + OCR on Skia, and novels run `native_epub` inside `dictionary_core` (`architecture.md`, [handoff.md](handoff.md), `test-results.md` §§56–57).

Scope audited: `<repo-root>/` (read-only upstream Chimahon).
Question: how to port the readers to desktop **without touching Chimahon files**,
following [constraints.md](constraints.md) doctrine (verbatim reuse > leaf swaps >
shell-only rewrite). This doc extends [strategy.md](strategy.md) §"Reader" and
uses [reader-deep.md](reader-deep.md) behaviour inventory where present.

**"Zero-touch" interpretation used throughout:** files under `F:\sohil\github\mihon`
are never edited (always zero). A method scores well if the *copies* of Chimahon
files in the pc-port build also need **zero content edits** — i.e. we change only
build files (which source sets compile on desktop, which artifact variants resolve),
add new pc-port files (shims, shells), and exclude files we cannot run. Copying a
file into pc-port and editing the copy is counted as "copy-edited" and flagged,
because it breaks hash-verification and drifts (constraints.md corollary).

## TL;DR verdicts

| Method | Chimahon copy edits | New pc-port code | Drift risk | Verdict |
|---|---|---|---|---|
| (a) KMP migration + functional `android.*` shims for **everything** | 0 | **7k+ lines** (reimplementing Android View system) | High | **Reject as whole-reader method.** Accept only *symbol* shims (leaf types) — see hybrid in (c) |
| (b) Binary reuse (Android JVM bytecode + shadowed `android.jar`) | 0 | 0.3–0.6k lines glue | Extreme (test-harness semantics, no window) | **Reject for reader UI.** Robolectric is a test runner, not a product runtime |
| (c) CMP shell rewrite + verbatim logic (manga) | 0 (shell files excluded, boundary stubs added) | ~2.5–3.5k lines shell + ~0.2k boundary stubs | Medium (input/render feel only) | **Recommended for manga** |
| (d) Novel: verbatim `NativeEpub` + C++ engine, copy-adapted session | 0 in `mihon/`; 2 copied files edited (session host only) | ~1.2–1.8k lines | Medium | **Recommended for novel** (functional-shim alternative costs 2.5–4k lines for same result) |

Single recommended sequence is in §7. The short version: **(c) for manga, (d) for
novel, (a)-style symbol shims only at leaf boundaries, (b) nowhere in the reader.**

---

## 1. Scope measured (not guessed)

All counts below were measured by script over the Chimahon tree on 2026-12-13
(import regex `^import …`, line counts per file). Paths are repo-relative to `F:\sohil\github\mihon`.

| Scope | Path | Files | Lines |
|---|---|---|---|
| Manga reader (ViewModel/loaders/viewers) | `app/src/main/java/eu/kanade/tachiyomi/ui/reader/**` | 61 | ~17.9k |
| Manga reader presentation (Compose dialogs/bars/settings) | `app/src/main/java/eu/kanade/presentation/reader/**` | 21 | ~4.2k |
| **Manga total** | | **82** | **22,092** |
| Novel reader (Compose host + View leaves) | `app/src/main/java/chimahon/novel/ui/reader/**` | 16 | 9,034 |
| Novel JNI surface | `app/src/main/java/chimahon/nativeepub/**` (`NativeEpub.kt` 81 + `LongPressGate.kt` 119) | 2 | 200 |
| **Novel total** | | **18** | **~9,234** |
| **Combined reader scope** | | **100** | **~31.3k** |

Key structural facts that drive every method below:

- **Manga viewer is a View tree hosted in XML.** `ReaderActivity` (2,613 lines)
  inflates `res/layout/reader_activity.xml`: a `FrameLayout#viewer_container`
  plus a ComposeView overlay. `updateViewer()` (`ReaderActivity.kt:1762-1788`)
  calls `ReadingMode.toViewer(pref, activity, seedColor)` — the **only** factory
  creating concrete viewers (`setting/ReadingMode.kt:70-111`) — then
  `binding.viewerContainer.addView(newViewer.getView())`.
  The `Viewer` interface (`viewer/Viewer.kt:12-45`) is View-typed:
  `getView(): View`, `handleKeyEvent(KeyEvent)`, `handleGenericMotionEvent(MotionEvent)`.
- **There is a clean injection point:** `ReaderViewModel.onViewerLoaded(viewer: Viewer?)`
  (`ReaderViewModel.kt:806-814`) is public and is how the Activity registers the viewer.
  A desktop shell can call it with its own `Viewer` implementation **without editing
  the ViewModel** — provided View/KeyEvent/MotionEvent *types* exist on the desktop
  classpath (symbol shims, §4a) and the VM's `as? PagerViewer` casts degrade gracefully
  (they do: save-image/OCR-panel paths check `is PagerViewer`/`is WebtoonViewer`, e.g.
  `ReaderViewModel.kt:1461-1465,1533,1647`; a non-Pager desktop viewer makes those
  features return early instead of crashing).
- **Novel reader is Compose-first with three AndroidView leaves.**
  `chimahon/novel/ui/reader/ReaderScreen.kt` (756 lines) routes by chapter type:
  text → `NativeReaderView` (AndroidView, l.366), image-only → `NativeImageChapterView`
  (AndroidView, l.344), illustration tap → `NovelImageViewer` (AndroidView, l.572).
  `NativeEpub.kt` (81 lines) is a pure JNI object — **zero android imports** — and is
  the easiest verbatim reuse in the whole reader scope.

Import census (measured):

| Scope | distinct `android.*` imports | occurrences | distinct `androidx.*` non-Compose | distinct `androidx.compose.*` |
|---|---|---|---|---|
| Manga (82 files) | 64 | 191 | 55 (86 occ) | 191 distinct / 548 occ (incl. affiliated) |
| Novel + nativeepub (18 files) | ~40 | ~75 | 12 (13 occ) | 119 distinct / 308 occ |

Files with **no** `android.*` and no `androidx` non-Compose import (i.e. compile in
CMP desktop with only dependency swaps): **manga 40/82, novel 8/18**. Full tier
classification in Appendix A. The remaining files split into "logic + leaf symbols"
(symbol-shimmable) vs "View shell" (cannot run on desktop at all).

---

## 2. Libraries inventory — what the readers actually import

Versions are from Chimahon's catalogs: `gradle/libs.versions.toml`,
`gradle/androidx.versions.toml`, `gradle/compose.versions.toml`,
`gradle/kotlinx.versions.toml`. "Reader usage" = import-token search over the
100 reader files above (measured; affiliated non-reader files noted separately).
Desktop availability was web-checked 2026-12-13 — sources in §8.

### 2.1 Libraries imported by the readers

| Library (coordinate, version) | Reader usage (measured) | Desktop / CMP availability | Least-work substitute |
|---|---|---|---|
| **AndroidX Compose** `androidx.compose:*` via BOM **2026.06.01** (`compose.versions.toml:4`) | Everywhere: manga 548 compose-import occ., novel 308. Subpkgs: foundation, ui, runtime, material3, material (icons), animation | **Official CMP desktop.** JetBrains publishes `androidx.compose.*` for JVM via `org.jetbrains.compose` BOM — same packages, source-compatible. Caveat: `LocalContext`, `LocalView`, `LocalActivity`, `AndroidView`, `AbstractComposeView` are Android-only members (see below) | Swap BOM to CMP BOM in pc-port build file. Zero source edits for pure-Compose files (all of `presentation/reader/**`, novel sheets) |
| **Coil 3** `io.coil-kt.coil3:*` BOM **3.5.0** (`libs.versions.toml:61-66,156`) | Only 4 files, all shell-side: `SaveImageNotifier.kt`, `viewer/ReaderPageImageView.kt` (manga); `NativeImageChapterView.kt`, `NovelImageViewer.kt` (novel). API used: `ImageLoader`, `ImageRequest` (+`crossfade`, `allowHardware`, `CachePolicy`), `asDrawable`, `ViewSizeResolver`, `coil3.dispose`. **Zero** `AsyncImage`/`rememberAsyncImagePainter`/`coil3.compose` imports in reader scope | **Official full CMP/JVM support** (Coil 3 is KMP: Android, JVM/desktop, iOS, JS, Wasm; desktop uses Skiko). `coil-network-okhttp` works on desktop JVM. `coil-gif`/`coil-svg` are Android-shaped (GifDrawable) — verify at spike; fallback below | Desktop shell uses Coil3 `AsyncImage` (new code). Logic files never touch Coil's Android API, so no shim needed. Animated-GIF pages: Skiko animated image or first-frame fallback in shell |
| **Voyager** `cafe.adriel.voyager:*` **1.1.0-beta03** (`libs.versions.toml:10,131-134,159`) | 1 import in reader scope: `cafe.adriel.voyager.core.model.ScreenModel` in `setting/ReaderSettingsScreenModel.kt` | **Official desktop support** — platform table lists ✅ Desktop for voyager-navigator/screenmodel/tab-navigator/transitions at this version line | Same artifact, KMP variant resolves on desktop. Zero edits |
| **moko-resources** `dev.icerock.moko:resources` **0.26.4** (`libs.versions.toml:5,102,150`) | `MR.*` strings in 28 manga files; `StringResource` type in 10 files; 1 novel file (`NovelChapterTransition.kt`). Types: `dev.icerock.moko.resources.StringResource` | **Official JVM + CMP support** (JVM target + `resources-compose`, compose-jvm-app sample upstream) | Add `jvm("desktop")` target + `resources-compose` to pc-port copies of `i18n`, `i18n-sy`, `i18n-kmk`, `i18n-ank` build files. Zero source/resource edits |
| **Injekt** `com.github.mihonapp:injekt:91edab2317` (import pkg `uy.kohesive.injekt`) (`libs.versions.toml:59`) | 15 manga files, 3 novel files (`Injekt`, `api.get`, `injectLazy`) | **Pure JVM library** (Kohesive injekt-core is JVM; Mihon fork only patches thread-safety + `patchInjekt()`). Runs on desktop JVM verbatim. **Not** KMP-common (no Native/JS artifact) — forces a JVM desktop target | Use as-is on JVM; call `patchInjekt()` from desktop `main()` instead of `Application.onCreate`. Zero edits |
| **AndroidX Lifecycle** **2.10.0** (`androidx.versions.toml:3`; `lifecycle-viewmodel`, `lifecycle-runtime-ktx`, SavedStateHandle) | Manga `ReaderViewModel` (ViewModel, viewModelScope, SavedStateHandle), `ReaderActivity` (lifecycleScope); novel `ReaderScreen` (Lifecycle, LocalLifecycleOwner) | **Official KMP** since Lifecycle 2.8: `androidx.lifecycle:lifecycle-viewmodel` is multiplatform; at 2.10.0 use JetBrains `org.jetbrains.androidx.lifecycle:*` artifacts (official androidx KMP artifacts from 2.11.0). Desktop needs `kotlinx-coroutines-swing` for `Dispatchers.Main` (viewModelScope) | Build-file artifact swap only (JetBrains lifecycle 2.10.x or bump to 2.11.0). Zero source edits. Note AndroidX docs' own warning: `Application` constructor params must be abstracted — manga VM takes `Application` via Injekt at ~8 sites; desktop symbol-shim `android.app.Application` (below) satisfies compile, shell supplies paths |
| **OkHttp 5.3.2** + **Okio 3.17.0** (`libs.versions.toml:6,32-37`) | Manga: `okhttp3.HttpUrl.toHttpUrl` (1 file, `ReaderViewModel.kt`), `okio.BufferedSource` in page pipeline. Affiliated: novel `EpubBook`/loaders | **Pure JVM, official** (OkHttp supports Android + desktop JVM) | As-is. Zero edits |
| **Jsoup 1.22.2** (`libs.versions.toml:45`) | **0 imports in the 100 reader files.** Affiliated: `chimahon/novel/data/epub/EpubBook.kt` (`org.jsoup.Jsoup`) | Pure JVM | As-is (affiliated file). Not a reader blocker |
| **kotlinx-coroutines 1.11.0** (`kotlinx.versions.toml:5,19-23`) | Flow/StateFlow/Dispatchers throughout both VMs and loaders | KMP official. `coroutines-android` (Looper-backed Main) → desktop: `kotlinx-coroutines-swing` provides Main on JVM desktop | Classpath swap (`coroutines-android` out, `coroutines-swing` in) in pc-port build. Zero edits — readers only use `Dispatchers.Main/IO/Default` |
| **kotlinx-serialization 1.11.0** (`kotlinx.versions.toml:4`) | Novel settings/models (affiliated `data/epub`, `NovelReaderSettings`) | KMP official. Caveat: `serialization-xml-core` in catalog is the `core-android` artifact (`kotlinx.versions.toml:25`) — pc-port build swaps to the common `core` artifact | Artifact swap in build file. Zero source edits expected; verify affiliated epub models at spike |
| **kotlinx-collections-immutable 0.4.0** (`kotlinx.versions.toml:15`) | 7 distinct imports, manga settings/pages | KMP official | As-is |
| **org.json** (Android platform-bundled; no catalog entry) | `org.json.JSONObject` in `viewer/OcrLookupPopup.kt`, `ReaderActivity.kt`, novel `NativeReaderView.kt` (`imageAt`/`linkAt` JSON), novel `ReaderViewModel.kt` | JVM artifact **`org.json:json`** provides identical FQCN `org.json.JSONObject` | Add `org.json:json` to desktop classpath. Zero edits — this is the cleanest leaf swap in the reader |
| **logcat 0.4** `com.squareup.logcat:logcat` (`libs.versions.toml:105`) | `logcat{}`/`LogPriority` in 10 manga files | JVM logging facade; if the desktop artifact resolution is awkward, a same-FQCN passthrough shim is ~30 lines | Try artifact first; shim fallback trivial. Zero edits either way |
| **UniFile** `com.github.komikku-app:UniFile:084a54140a` (import `com.hippo.unifile.UniFile`) (`libs.versions.toml:50`) | 5 manga files: `ReaderActivity`, `ReaderViewModel`, loaders `Archive/Directory/DownloadPageLoader`. Novel affiliated loaders too | **Android-only** (SAF `DocumentFile`/`ContentResolver` wrapper; no desktop artifact) | `java.io.File`-backed leaf with same FQCN/API subset used by loaders (~150–250 lines new code), **or** route local files through source-local's desktop actual (strategy axis 1). Zero reader-file edits either way |
| **libarchive** `me.zhanghai.android.libarchive:library:1.1.6` (`libs.versions.toml:51`) | 0 direct reader imports; reached via `core/archive` `ArchiveReader` in `loader/ArchivePageLoader.kt` | Android JNI (`.so`) — no desktop artifact | Desktop leaf behind existing `ArchiveReader` API in core/archive copy: `java.util.zip` (CBZ/ZIP) + Apache Commons Compress (7z/rar) for `core:archive` (~200 lines). `ArchivePageLoader.kt` untouched |
| **SubsamplingScaleImageView** `com.github.tachiyomiorg:subsampling-scale-image-view:66e0db195d` (davemorrissey fork; import pkg `com.davemorrissey.labs.subscaleview.*`) (`libs.versions.toml:68`) | Manga: 6 files (`ReaderPageImageView` 40 SSIV token hits, `OcrSubsamplingImageView`, `WebtoonSubsamplingImageView`, `WebtoonPageHolder`, `ReaderActivity` const, `ReaderPreferences` const). Novel: `NativeImageChapterView`, `NovelImageViewer` (+subclass `NovelSubsamplingImageView`) | **Android-only AAR** (custom `View`, `BitmapRegionDecoder`, `GestureDetector`). No CMP/desktop artifact | **Do not shim the View** (§4a). Desktop shell uses a CMP subsampling leaf: Landscapist `landscapist-zoomable` (`ZoomablePlugin`, claims desktop subsampling with Coil3) or panpf `zoomimage-compose-coil` (`CoilZoomAsyncImage`, CMP incl. JVM + subsampling) — pick by spike (§8). For paged (non-webtoon) pages a simple full-bitmap zoom (`Modifier.zoomable`-style) is acceptable fallback on desktop RAM |
| **PhotoView 2.3.0** `com.github.chrisbanes:PhotoView` (`libs.versions.toml:77`) | 1 file: `viewer/ReaderPageImageView.kt` (animated-image path, `prepareAnimatedImageView`/`setAnimatedImage`) | Android-only `ImageView` subclass | Shell: Coil `AsyncImage` + zoom modifier. Animated GIF edge case handled in shell |
| **ViewPager 1.1.0** `androidx.viewpager:viewpager` (`androidx.versions.toml:17`) + **DirectionalViewPager 1.0.0** `com.github.tachiyomiorg:DirectionalViewPager` (`libs.versions.toml:78`) | `viewer/pager/Pager.kt` (extends `DirectionalViewPager`), `PagerViewer.kt` (`ViewPager.SimpleOnPageChangeListener`), `PagerViewerAdapter.kt` (extends `ViewPagerAdapter`), `PagerViewers.kt` | **Android-only Java** (ViewGroup; maintenance-mode library). **Note: it is ViewPager v1, not ViewPager2** — `ViewPager2` token count in reader scope is **0** | CMP `HorizontalPager`/`VerticalPager` (`androidx.compose.foundation.pager`, commonMain) in shell. Reverse-layout flag covers R2L. See §4c mapping |
| **RecyclerView 1.4.0** `androidx.recyclerview:recyclerview` (`androidx.versions.toml:16`) | Webtoon: `WebtoonRecyclerView`, `WebtoonAdapter` (`RecyclerView.Adapter`+`DiffUtil`), `WebtoonLayoutManager` (extends `LinearLayoutManager`), `WebtoonViewer`, `WebtoonFrame`, holders | **Android-only Java.** No desktop artifact | CMP `LazyColumn` in shell (§4c). Do not shim (§4a) |
| **Material (Android)** `com.google.android.material:material` **1.13.0** (`libs.versions.toml:75`) | Shell files only: `MaterialButton` (`viewer/ReaderButton.kt`), `MaterialContainerTransform` (`ReaderActivity.kt:1772`), material `CircularProgressIndicator` (`ReaderProgressIndicator.kt`) | Android-only | Excluded with shell files; Compose Material3 equivalents already in presentation layer |
| **AppCompat 1.7.1** `androidx.appcompat:appcompat` (`androidx.versions.toml:7`) | `AppCompatImageView/TextView/Button` in `ReaderPageImageView`, `PagerTransitionHolder`, `WebtoonTransitionHolder` | Android-only | Excluded with shell; Compose equivalents in shell |
| **androidx.activity:activity-compose 1.13.0** (`compose.versions.toml:9`) | `BackHandler`, `rememberLauncherForActivityResult`, `LocalActivity`, `setContent`, `enableEdgeToEdge` — in `ReaderActivity`, novel `ReaderScreen`/`NovelChapterTransition`/`AppearanceSheet`, presentation `GeneralSettingsPage` (`LocalActivity`) | Android-only (`ComponentActivity` interop) | Shell-side: desktop has no back stack (Escape = `onPreviewKeyEvent` in shell). File-picker paths (`rememberLauncherForActivityResult`): same-FQCN desktop shim composable backed by Swing file dialog (~150 lines) for `AppearanceSheet`/`ReaderScreen`, or defer picker features. `LocalActivity` files compile with a shim `LocalActivity` composition local (shell provides null/Unit value) |

### 2.2 Platform surface (no catalog version — compileSdk 36, `buildSrc/.../AndroidConfig.kt:7`)

| Surface | Reader usage (measured) | Desktop status | Least-work handling |
|---|---|---|---|
| `android.view.View`/`ViewGroup` + measure/layout/draw, `dispatchTouchEvent`, `onInterceptTouchEvent`, `requestDisallowInterceptTouchEvent`, `Scroller`, `ViewPropertyAnimator` | All manga viewer shell (Pager, Webtoon, ReaderPageImageView, overlay views); novel `NativePageView`, `NativeScrollPageView`, containers | **No desktop implementation exists.** CMP desktop renders via Skiko immediate-mode; there is no retained View tree to host | **Not shimmed functionally** (§4a). Symbol shims (empty class) only so logic files + `Viewer` interface compile |
| `android.view.MotionEvent`/`GestureDetector`/`ScaleGestureDetector`/`KeyEvent`/`ViewConfiguration` | Both readers' input (tap zones, flings, long-press, panel advance) | No desktop equivalent type | Empty symbol shims for compile; real input reimplemented in shell via Compose `pointerInput` (tap/drag/long-press/transform) + keyboard handlers |
| `android.graphics.*` — `Bitmap`, `Canvas`, `Paint`, `Path`, `RectF`, `PointF`, `ColorMatrix`, `StaticLayout`/`TextPaint` | Manga: SSIV/OCR drawing, page decode (`PagerPageHolder.decodeImage`), panel detection bitmaps. Novel: `renderBitmap` compositing, selection/highlight/handle drawing in `NativePageView`/`NativeScrollPageView` | No desktop types with these FQCNs. Skiko (`org.jetbrains.skia.*`) + CMP `ImageBitmap`/`DrawScope` are the functional equivalents, different APIs | **Geometry types** (`RectF`, `PointF`, `Rect`): trivial same-FQCN float shims (~60–80 lines) — unlocks navigation/OCR-mapper files verbatim. **Bitmap/Canvas/Paint**: do not shim; shell translates drawing (§4c/§5) because callers expect real pixels on screen, which a stub cannot produce |
| `android.content.Context`/`Application`/`Intent`/`ContentResolver`, `android.net.Uri`, `android.os.Build/Handler/Looper/Bundle/SystemClock` | `LocalContext` in 8 files; `Application` via Injekt in manga VM; `Uri` in save-image paths; `Handler.postDelayed` in `LongPressGate` (650 ms) and novel layout debounce (120 ms) | No desktop types | **Symbol + data shims**: desktop `Context`/`Application` classes (pc-port, same FQCN) carrying app-data/cache/files dirs and resources-density config; `Uri` as string wrapper; `Handler` backed by a desktop main-thread executor/coroutine delay. These are *data* shims (no rendering semantics) — feasible, ~300–600 lines total. `Intent`/`ContentResolver` paths (share/save via MediaStore in `NovelImageViewer`/`SaveImageNotifier`) are shell-excluded features, reimplemented in shell if wanted |
| `android.webkit.WebView` | `PagerPageHolder.kt`, `ReaderActivity.kt` (page-error "open in WebView" + dictionary lookup webview font handling) | No desktop type (pc-port already has a WebView2 bridge for the CF/sync path — strategy.md) | Shell-excluded for reader MVP; bridge reuse is a later, separate feature |
| `android.widget.*` (`FrameLayout`, `LinearLayout`, `ScrollView`, `HorizontalScrollView`, `TextView`, `Toast`, `Scroller`) | Novel container (`NativeReaderContainer`: FrameLayout + vertical/horizontal ScrollView + LinearLayout slot columns); manga holders' error layouts (ViewBinding `ReaderErrorBinding`, inflated in `PagerPageHolder`/`WebtoonPageHolder`) | No desktop types | Replaced by Compose layouts in shell (§4c/§5). Error/transition holders become composables in shell |
| `android.animation.*` (`ValueAnimator`, `AnimatorSet`) | `WebtoonRecyclerView` zoom/fling animation; novel page-turn animation (`NativePageView.setBitmap` transition ~160 ms) | No desktop types | Shell uses Compose `animate*`/`Animatable`. Session logic that *triggers* animation survives; the animator plumbing does not |
| `androidx.compose.ui.platform.*` Android-only members: `LocalContext` (8 files), `LocalView` (3), `LocalActivity` (1), `LocalConfiguration` (1, `ReaderActivity` only), `AndroidView` (novel 3 files + manga `ReaderActivity` import), `AbstractComposeView`/`ComposeView` (manga `ReaderProgressIndicator`, `ReaderTransitionView`, XML overlay) | See §4c | **Android-only in CMP** (`AndroidView`/`AbstractComposeView` exist only in ui-android; desktop interop is `SwingPanel`/`ComposePanel` for Swing/AWT, not for Android Views) | Desktop source-set shims with same FQCNs for `LocalContext`/`LocalView`/`LocalActivity` (strategy.md already decided this for `LocalContext`: "solved by a desktop shim, not by editing 187 call sites"). `AndroidView` itself is **not** shimmed — its call sites are the shell seam (§4c/§5) |

### 2.3 Measured zero-imports (do not port for the reader)

These appear in the app's dependency list but have **zero imports in the 100 reader
files** (token-searched). They must not inflate the reader port plan:

- `ViewPager2` — **0** (it is ViewPager v1 + DirectionalViewPager fork; §2.1)
- ExoPlayer / Media3 (`media3` not even in the catalogs) — **0** (anime player lives in `ui/player/**`, outside reader scope)
- MPV (`aniyomi-mpv-lib 8.1.2.mpv4`, `libs.versions.toml:88`), FFmpeg-kit (`chimahon-ffmpeg v8.1.1.10`, l.95) — **0**
- RxJava 1.3.8 — **0** direct reader imports (dragged only as `api` via source-api; harmless JVM jar)
- Timber 5.0.1 — **0** (readers use `logcat`)
- DataStore 1.1.2 (`androidx.datastore:datastore-preferences`) — **0** direct imports in reader files. Manga `ReaderPreferences` goes through core/common `PreferenceStore`; novel `ReaderScreen` consumes `NovelReaderSettings` Flows (DataStore lives in that affiliated settings file, handled at module level, not reader level)
- WorkManager 2.11.2 — **0** in reader files (download *jobs* are outside the reader; the reader calls `DownloadManager` APIs)
- Glance 1.1.1, Haze 1.7.2, material-motion 2.0.1, compose-webview 0.33.6 — **0** reader imports (`MaterialContainerTransform` hits are `com.google.android.material.transition`, §2.1, not material-motion)

---

## 3. What "compiles unchanged" means per file (summary; full lists in Appendix A)

Measured tiering of the 100 reader files for a CMP **desktop (JVM)** compilation
with only build-file changes + leaf symbol shims:

- **Tier A — verbatim compile & run (35 manga + 8 novel files).** Pure-Kotlin
  logic/models/loaders/settings + pure-Compose presentation files. Examples:
  manga `model/*` (6 files, 0 imports), `loader/HttpPageLoader.kt` (OkHttp/Injekt
  only), `loader/EpubPageLoader.kt`, `loader/PdfPageLoader.kt`, `setting/ReadingMode.kt`*
  (*needs boundary stubs, §4c), `viewer/OcrTextBlock.kt`, `viewer/PopupLayout.kt`
  (227 lines, 0 imports), `viewer/ViewerConfig.kt` (pure preference binding);
  all of `presentation/reader/**` except the three `Local*` files; novel
  `ReaderResourceSanitizer.kt` (pure CSS string functions), `ChapterListSheet.kt`,
  `HighlightsSheet.kt`, `SearchSheet.kt`, `StatisticsSheet.kt`, `EinkRefreshHost.kt`,
  `ReaderStatisticsTracker.kt`, `NativeEpub.kt`.
- **Tier A\* — verbatim given desktop `Local*` shims (3 manga files):**
  `presentation/reader/ChapterListDialog.kt` (`LocalContext`),
  `presentation/reader/settings/ReaderSettingsDialog.kt` (`LocalView`),
  `presentation/reader/settings/GeneralSettingsPage.kt` (`LocalActivity`).
- **Tier B — compiles unedited given symbol shims; logic runs, some features degrade:**
  manga `ReaderViewModel.kt` (3248 lines; `Application`/`Uri`/`Bitmap`/`SystemClock`
  symbols only — the VM's core chapter/page state machine is platform-free),
  `loader/ChapterLoader.kt` (`Context` param), `loader/ArchivePageLoader.kt` /
  `DirectoryPageLoader.kt` / `DownloadPageLoader.kt` (UniFile leaf + ArchiveReader leaf),
  `setting/ReaderPreferences.kt` (`Build.VERSION` check + SSIV scale-type constant —
  a same-FQCN SSIV *constant holder* shim suffices for compile),
  `viewer/Viewer.kt` + `viewer/navigation/*` + `viewer/OcrCoordinateMapper.kt`
  (`RectF`/`PointF`/`KeyEvent`/`MotionEvent`/`View` symbol shims),
  `viewer/OcrLookupPopup.kt` (already Compose — 61 compose imports, 3 android imports;
  compiles with shims, its Bitmap OCR-decode path needs a functional leaf later),
  `viewer/GestureDetectorWithLongTap.kt` (Handler/Looper shim — compiles; unused on desktop),
  `presentation/reader/settings/ColorFilterPage.kt` (`androidx.core.graphics` color
  extension shim ~30 lines); novel `ReaderViewModel.kt` (`Context`+`Log` only —
  1718 lines of pure bridge/state logic), `ReaderScreen.kt` (compiles once desktop
  replacements exist for the 3 AndroidView composables it calls, §5),
  `AppearanceSheet.kt` (activity-result launcher shim), `NovelChapterTransition.kt`
  (BackHandler shim/exclusion of back handling).
- **Tier C — View shell; cannot run on desktop under any shim that is cheaper than
  rewriting the shell (excluded from desktop compilation; logic salvaged by copy
  into the new shell where noted in §4c):** manga `ReaderActivity.kt` (2613),
  `viewer/pager/*` (Pager 231, PagerViewer 693, PagerViewerAdapter 399,
  PagerPageHolder 1030, PagerTransitionHolder 160, PagerViewers 72, PagerConfig 276),
  `viewer/webtoon/*` (WebtoonViewer 665, WebtoonRecyclerView 399, WebtoonAdapter 205,
  WebtoonPageHolder 547, WebtoonFrame 125, WebtoonLayoutManager 53, WebtoonBaseHolder 30,
  WebtoonSubsamplingImageView 21, WebtoonTransitionHolder 154, WebtoonConfig 168),
  `viewer/ReaderPageImageView.kt` (1146), `viewer/OcrSubsamplingImageView.kt` (746),
  `viewer/ReaderNavigationOverlayView.kt` (114), `viewer/ReaderButton.kt` (30),
  `viewer/ReaderProgressIndicator.kt` (74), `viewer/ReaderTransitionView.kt` (95),
  `SaveImageNotifier.kt` (122); novel `NativeReaderView.kt`'s View classes (§5),
  `NativeScrollPageView.kt` (341), `NativeImageChapterView.kt`'s `ImageChapterView`,
  `NovelImageViewer.kt`'s `NovelImageView`/`NovelSubsamplingImageView`,
  `NovelReaderActivity.kt` (317), `LongPressGate.kt`'s View/MotionEvent API surface
  (its timing logic is salvageable, §5).

Manga Tier C is ≈7.0–7.5k lines of Android-View code (counted from per-file line
counts; range depending on whether semi-portable `PagerConfig`/`WebtoonConfig`/
`Viewer` are counted). That number is the *replacement surface*, not the new-code
size: the Compose shell that replaces it is much smaller (§4c).

---

## 4. The three no-touch methods, evaluated against the reader code

### 4a. KMP source-set migration + desktop `android.*` actuals ("compile everything unchanged against desktop android.*")

**Idea:** copy reader `.kt` files into `commonMain`/`jvmMain` unedited and provide
desktop implementations of `android.*` (and Android-only AndroidX) classes with
identical FQCNs, so the compiler accepts the originals and the JVM runs them.

**What compiles this way (Tier A/A\*/B, §3):** 69 of 100 files (57 manga + 12 novel), including both
ReaderViewModels, all loaders, all settings/models, all presentation dialogs,
novel sheets, `NativeEpub`. For these, the required shim surface is *symbol-level*:
`Context`/`Application` (data carriers), `Uri`, `Build`, `SystemClock`, `Handler`/
`Looper` (executor-backed), `Log`, `RectF`/`PointF`/`Rect` (floats), `View`/
`KeyEvent`/`MotionEvent`/`Parcelable` (empty types for signatures),
`LocalContext`/`LocalView`/`LocalActivity` composition locals, SSIV constant holder,
UniFile→`java.io.File` leaf, `org.json:json` (real artifact, not a shim),
`rememberLauncherForActivityResult` desktop composable. Estimate: **600–1,000 lines**
of pc-port shim code. This part is recommended and is included in method (c).

**What does not work: shimming the Tier-C shell.** The remaining 31 files (25 manga + 6 novel) do not
merely *reference* Android types — they *are* Android Views, and their behaviour is
the Android view system:

- `Pager` extends `DirectionalViewPager` and **reflects into its private fields**
  (`Pager.kt:65-71,125-169`: `getDeclaredField("mScroller")`, `"mTouchSlop"`,
  `"mMinimumVelocity"`, `"mFlingDistance"` — replacing the scroller with a
  zero-duration one for e-ink mode, halving touch slop). A shim `DirectionalViewPager`
  would need identical private field names/types *and* identical scroll/settle/fling
  physics, or `Pager.kt` silently misbehaves (its catches swallow reflection failures —
  worst kind of drift: invisible).
- `WebtoonRecyclerView` (399 lines) is a `RecyclerView` subclass implementing its own
  zoom/fling state machine over `LinearLayoutManager` (`onMeasure`, `fling`, `zoomFling`,
  `ValueAnimator`-driven scale). `WebtoonAdapter`/`WebtoonLayoutManager` (53 lines)
  override RecyclerView measure/scroll contracts. Shimming RecyclerView means
  reimplementing recycling, layout-manager measure/scrap positioning, smooth-scroll
  dispatch and `DiffUtil` semantics — AndroidX's own implementation is thousands of
  lines of Java whose behaviour Chimahon's overrides depend on in detail.
- `ReaderPageImageView` (1146 lines) *contains* SSIV and PhotoView instances and calls
  ~40 SSIV methods (`setScaleAndCenter`, `currentScale`, `sRect`, `visibleRect`,
  `fitToBounds`, animation ease constants, `ImageSource.bitmap/uri`) plus Coil
  `asDrawable`/`ViewSizeResolver`. `OcrSubsamplingImageView` (746) *extends* SSIV and
  overrides `onDraw(Canvas)` drawing OCR text with `TextPaint`/`StaticLayout`.
  A desktop SSIV with identical FQCN would have to decode tiles (`BitmapRegionDecoder`
  is a native Android API — desktop equivalent would be Skiko region decode), track
  scale/center with identical float semantics (panel-zoom maths in
  `PagerPageHolder.zoomToNextPanel`, `ReaderPageImageView.zoomToPanel` consume
  `sRect`/`visibleRect` values), and render somewhere — but there is no View host
  on desktop to render into (next paragraph).
- **The hosting seam breaks before any of that matters.** On Android, Compose hosts
  these Views via `AndroidView` (novel) or XML `FrameLayout.addView` (manga).
  CMP desktop has no `AndroidView` and no View tree: rendering is Skiko immediate-mode
  from `DrawScope`. A shim View's `onDraw(Canvas)` has no canvas, no measure/layout
  traversal to call it, no touch dispatch to feed `onTouchEvent(MotionEvent)`, and no
  window to invalidate. Making it work means building a mini-Android
  (traversal + input routing + software rasterisation into a Skiko bitmap + blit) —
  estimated **4,000–7,000 new lines** for the view system alone, plus 3,000+ for
  behavioral RecyclerView/ViewPager/SSIV clones, with *higher* drift risk than a
  Compose rewrite because every physics/timing quirk must be cloned blind.

| (a) full-shim variant | Assessment |
|---|---|
| Chimahon files touched | 0 edits (copies compiled verbatim) |
| New code | 7k–10k lines (view system + widget clones) |
| Behaviour-drift risk | **High** — reflection-dependent `Pager` thresholds, RecyclerView scrap behaviour, SSIV tile/scale float semantics, fling physics all cloned without a reference implementation to diff against on desktop |
| Verdict | **Reject** for Tier-C files. **Adopt symbol-shim subset** (≈0.6–1k lines) for Tier-A/B files inside method (c) |

### 4b. Binary reuse — run Android-target JVM bytecode on desktop JVM with shadow implementations

**Idea:** compile Chimahon with `kotlin("android")` as today, ship the JVM bytecode,
and at runtime shadow `android.jar` with real implementations (Robolectric-style
`android-all` + shadows, or hand-written equivalents).

**Why it fails for the reader UI:**

1. **`android.jar` is a stub, and the real framework is not a library.** The SDK
   `android.jar` methods throw `RuntimeException("Stub!")`. Robolectric replaces it
   with an instrumented `android-all` jar plus *shadow* classes, loaded in a sandbox
   classloader **for tests**: native methods are shadowed (no real `BitmapRegionDecoder`,
   no real Canvas rasterisation to a window — Robolectric's native-graphics mode can
   render bitmaps offscreen for assertions, but there is still no interactive window,
   no touch dispatch from a real pointer, and no `Choreographer` frame pipeline a
   reader could ship on). Robolectric's own docs frame it as a unit-test simulator
   ("Android native code cannot execute on your development machine"). Shipping it
   means shipping a test harness as the product runtime.
2. **Compose runtime incompatibility.** Android-target bytecode is compiled against
   `androidx.compose.ui:ui-android` (AAR) where `AndroidView`, `LocalContext`,
   `AbstractComposeView`, `ComposeView` live. CMP desktop uses JetBrains'
   `org.jetbrains.compose.ui:ui` artifacts — same `androidx.compose.*` packages,
   *different* class sets (no Android interop types; desktop has `SwingPanel` instead).
   Loading Android Compose bytecode against the desktop runtime fails at class-link
   time (`NoClassDefFoundError: android/view/View`, `NoSuchMethodError` on interop
   APIs). There is no mixed runtime: one consistent Compose artifact set must win,
   and the Android set drags `android.*` with it (back to problem 1).
3. **Voyager/Injekt split.** Voyager's Android artifacts contain Android-only
   integration classes; the desktop KMP variants are different artifacts. Injekt
   (pure JVM) *would* run from bytecode — as would loaders/VM logic — but that subset
   is exactly what recompilation (method a/c) already covers with source available,
   so binary reuse buys nothing there.
4. **Constraint 1 interaction.** Even if the bytecode ran, shipping requires a JVM.
   Per [strategy.md](strategy.md) the sanctioned JVM route is GraalVM native-image
   packaging — embedding instrumented `android-all` + Robolectric shadows +
   Android Compose into a native image is unproven and almost certainly heavier and
   more fragile than compiling the same sources for CMP desktop directly.

| (b) binary reuse | Assessment |
|---|---|
| Chimahon files touched | 0 (bytecode only) |
| New code | ~0.3–0.6k lines (classpath/classloader/manifest plumbing) — but productizes a test harness |
| Behaviour-drift risk | **Extreme** — shadow semantics ≠ device (graphics, input, recycling, threading); failures are silent (caught `Exception`s in `Pager` reflection, no-op draws) |
| Verdict | **Reject for reader UI.** Acceptable only as a *test* technique (run Tier-A/B logic tests under Robolectric during development), never as the shipped reader |

### 4c. Compose Multiplatform interop + shell-only rewrite (manga)

**Interop facts (web-checked, §8):** CMP desktop's native-view interop is
**Swing** (`SwingPanel` hosts an AWT/Swing `Component` in Compose; `ComposePanel`
hosts Compose in Swing). Android `View`s cannot run in CMP desktop because:
(i) there is no `android.view` implementation on a desktop JVM (stub jar only),
(ii) CMP desktop rendering/immediate-mode Skiko has no retained Android view tree,
measure/layout pass, or `MotionEvent` dispatch to offer them, and
(iii) desktop pointer input is mouse-first (no multi-touch pinch — JetBrains docs:
"the current desktop implementation interprets all pointer manipulation as mouse
gestures"; `detectTransformGestures` pinch therefore does nothing on desktop —
zoom must come from double-click/double-tap and Ctrl/mouse-wheel, as zoom libraries
document). `SwingPanel` could host a *Swing reimplementation* of a custom view, but
that is new code with rectangular, always-on-top interop limits (blending is
experimental) — strictly worse than writing the equivalent Compose.

**The shell rewrite is therefore small and conventional Compose:**

| Android shell piece (excluded file) | Desktop Compose replacement (new code) | Chimahon logic salvaged into/around it |
|---|---|---|
| `Pager` + `DirectionalViewPager` + `PagerViewer` + `PagerViewerAdapter` (Pager.kt 231, PagerViewer.kt 693, Adapter 399) + `PagerViewers.kt` L2R/R2L/Vertical subclasses (72) | `HorizontalPager` / `VerticalPager` (`androidx.compose.foundation.pager`, commonMain in CMP) with `reverseLayout` for R2L; `PagerState` replaces `SimpleOnPageChangeListener` and `setCurrentItem` | `PagerViewer`'s non-View logic: `checkAllowPreload`, `onReaderPageSelected`/`onTransitionSelected` chapter-advance rules, panel-advance (`tryAdvancePanelForward/Backward` — maths over `PagerPageHolder.hasNextPanel`), `splitDoublePages`, key handling policy (`handleKeyEvent` page-turn conditions). These methods reference `ReaderActivity`/`View` fields — copy-salvage the decision logic (~40% of PagerViewer), not the class |
| `WebtoonViewer` + `WebtoonRecyclerView.zoom/fling` + `WebtoonAdapter` + `WebtoonLayoutManager` (665+399+205+53) | `LazyColumn` (items = `ReaderItem`s, stable keys) inside a zoomable container (`pointerInput` transform + `graphicsLayer` scale, or zoomable modifier); `LazyListState.firstVisibleItemIndex/offset` replaces `onScrolled`/layout-manager position queries | `WebtoonViewer` selection/threshold logic: `onScrolled` current-page detection, `checkAllowPreload`, `threshold` computation, tap-by-page vs continuous behaviour difference (`isContinuous`), OCR region forwarding (`ocrRegions` over visible holders → over visible lazy items) |
| `ReaderPageImageView` (1146) + SSIV + PhotoView + Coil-as-Drawable plumbing | `AsyncImage` (Coil3 compose, desktop JVM artifact exists) inside a zoom/subsampling leaf: spike-pick Landscapist `landscapist-zoomable` `ZoomablePlugin` (desktop subsampling claimed, Coil3) or panpf `zoomimage-compose-coil` `CoilZoomAsyncImage` (CMP incl. JVM, subsampling + Coil); fallback: `AsyncImage` + `Modifier.zoomable`-style transform (full-bitmap, fine for paged pages on desktop RAM) | `PagerPageHolder.process()` pipeline — copy-salvage verbatim where possible: `rotateDualPage`, `mergePages`, `handleWideImage`, `splitInHalf`/`splitDoublePages` (all `BufferedSource → BufferedSource`, Okio-only; the `decodeImage` Bitmap leaf swaps to Skiko decode in the copy), panel-detection trigger + `zoomToNextPanel/PreviousPanel` centre/scale maths (pure float geometry over `Rect`/size — portable), `calculateCenterMargin` |
| `OcrSubsamplingImageView.onDraw` (746) OCR overlay drawing (`Canvas`+`TextPaint`+`StaticLayout`) | Compose `Canvas` + `drawText`/`TextMeasurer` overlay in the shell page composable | Geometry/hit-test logic copy-salvaged: `getLineRect`, `getLineSubstringRect`, `getMatchedWordRect`, `hitTestSource`, vertical-text helpers (`drawVerticalChar` positioning maths; drawing becomes `drawContext.canvas` text calls); `OcrCoordinateMapper.kt` (541 lines, Tier B) and `OcrTextBlock.kt` compile verbatim and feed it |
| `PagerTransitionHolder` / `WebtoonTransitionHolder` error+transition layouts (ViewBinding-inflated) | Compose `ChapterTransition` UI — already exists: `presentation/reader/ChapterTransition.kt` (375 lines, Tier A) | `model/ChapterTransition.kt`, `ChapterTransition.kt` (ui), `ViewerChapters.kt` verbatim |
| `ReaderNavigationOverlayView` (114, custom View drawing tap zones) | Compose overlay from `viewer/navigation/*` zone maths (Tier B verbatim with `RectF` shim) drawn/hit-tested via `pointerInput` | `ViewerNavigation` + Edge/L/Kindlish/RightAndLeft/Disabled strategies (pure `RectF` containment) |
| `GestureDetectorWithLongTap`, `ReaderButton` (MaterialButton), `ReaderProgressIndicator`/`ReaderTransitionView` (AbstractComposeViews) | `pointerInput` detectors in shell; Material3 buttons/progress (already used in presentation layer) | Tap/long-tap *policy* (timeout/slop constants from `ReaderPreferences`) |

**Boundary stubs that make zero-edit compilation possible** (new pc-port files,
same FQCNs, desktop source set only — the Android originals are excluded from the
desktop compilation, not edited):

- `eu.kanade.tachiyomi.ui.reader.ReaderActivity` — stub class so `ReadingMode.kt`
  (Tier A) compiles. Desktop shell never calls `ReadingMode.toViewer(...)`; it calls
  `ReaderViewModel.onViewerLoaded(desktopViewer)` directly.
- `viewer/pager/PagerViewer` + `viewer/webtoon/WebtoonViewer` — stubs exposing only
  the members `ReaderViewModel` references in casts/branches (`currentPage`,
  `config.invertDoublePages` — `ReaderViewModel.kt:1462-1463,1534,1647`) so the VM
  compiles unedited and its Pager-specific features (save-image, stats estimate via
  viewer) degrade to no-op instead of failing compilation. Real `PagerConfig` logic
  is copy-salvaged into the shell; the stub does not need to be behaviourally faithful
  beyond not crashing the `is` checks.
- SSIV *constant holder* (compile-only) for `ReaderPreferences.kt`'s
  `SCALE_TYPE_CENTER_INSIDE` reference — a tiny same-FQCN object with the const;
  the desktop shell's zoom leaf is a different class entirely (no FQCN collision
  because the real SSIV View class is excluded).

| (c) manga CMP shell | Assessment |
|---|---|
| Chimahon files touched | **0 edits.** 25 manga shell files excluded from desktop compilation; 57 manga logic/presentation files compiled verbatim (hash-verifiable, 35 Tier-A + 3 A\* + 19 Tier-B); ~5 boundary stub files added in pc-port |
| New code | Shell ≈**2,500–3,500 lines** (pager shell ~900, webtoon shell ~700, page-image/zoom leaf integration ~600, OCR overlay ~400, input/keyboard glue ~300) + boundary/symbol shims ~800–1,200 lines (shared with Tier-A/B enablement) |
| Behaviour-drift risk | **Medium, localised to dash input/render feel:** pager settle/fling physics (`HorizontalPager` snap ≠ ViewPager `Scroller`), webtoon zoom (mouse-wheel/double-click zoom replaces pinch — platform-forced, §8), subsampling tile behaviour (leaf-dependent), long-strip page memory (desktop RAM headroom absorbs most differences). All *reading logic* (chapter advance, preload, panel advance, OCR hit-testing, settings) is verbatim or copy-salvaged with diff audit |
| Verdict | **Recommended for manga.** This is doctrine level 4 ("salvage logic, rewrite only the shell") executed at the smallest possible surface |

---

## 5. Novel reader deep-dive (method d)

### 5.1 Anatomy of `NativeReaderView.kt` (2,461 lines) — session vs plumbing

The file interleaves three layers. The split (line ranges from the measured file):

| Layer | Where | Portable? |
|---|---|---|
| **Compose host** `NativeReaderView(...)` composable (l.63–204): bridge-command drain (`ReaderCommand` → session calls), `LaunchedEffect` chapter load, HUD insets, `AndroidView { NativeReaderContainer }` | Compose host itself is CMP-shaped except the final `AndroidView` (l.187) and `LocalContext` (l.88) | **Host pattern portable verbatim** given a desktop `NativeReaderView` replacement with the same signature (see §5.3) — `ReaderScreen.kt` calls it by name and compiles unedited |
| **`NativeReaderSession`** (private class, l.208–~2072, ~1,860 lines): book/document handle lifecycle (`open`/`close`/`closeDocumentOnlyLocked`), `layoutChapter` (viewport/padding maths l.549+), `loadChapterIfNeeded` debounce, continuous-scroll slot window state (`scrollSlots`, `scrollAnchors`, `ScrollPos` offset/intra-fraction restore), tap/selection/highlight logic (`handleTap`, `selectionStart/Extend/Handle/End`, `highlightRectsFor`, `selectionRectsJson`), progress reporting (`reportProgress`/`reportScrollProgress`), `renderBitmap` buffer handling (l.1448–1474) | The *algorithms* are platform-free (handles, offsets, fractions, JSON parsing, CSS building `buildNativeBaseCss`/`sanitizedSheetsFor`, font-path resolution). The *glue* is View-coupled: `attach()` wires listeners onto `NativePageView` and grabs `ScrollView`/`HorizontalScrollView`/`LinearLayout` references (l.298–363); scroll-window install/remove manipulates `LinearLayout` children (`installScrollPage` l.1104–1140: `parent.addView/removeView/indexOfChild`); `switchScrollSurface` toggles `View.GONE/VISIBLE` (l.467–492); `showPage` posts to `view.post{}` and negotiates bitmap recycling with `page.isBitmapInUse` (l.1393–1432); `layoutChapter` reads `container.width/height` and `resources.displayMetrics.density` | **Separable only by copy-edit.** It is a `private class` inside the same file as the Views — there is no file boundary to exploit. Compiling the file verbatim (method a) drags in functional View/MotionEvent/Bitmap/Canvas/GestureDetector/ValueAnimator/ScrollView shims (§4a cost). Copy-adapting the file in pc-port and replacing only the View-touching methods keeps ~85% of session lines textually identical (diff-auditable), which is the least-work option that actually runs |
| **`NativePageView : View`** (l.2073–2425) + **`NativeReaderContainer : FrameLayout`** (l.2434–2460): `onDraw` (bitmap + transition slide + highlight/selection rects + teardrop handles, l.2241–2299), `onTouchEvent` state machine (handle drag vs selection drag vs tap, l.2340–2419), `GestureDetector` + `LongPressGate` wiring, `ValueAnimator` page-turn | Pure Android View plumbing | **Replace** with Compose: paged = `Image` (Skiko `ImageBitmap` from `renderPageInto` buffer) inside `Box` with `pointerInput`; continuous = `LazyColumn`/`LazyRow` (vertical writing) with page slots as items. Geometry helpers `handleBodyCentre`/`handleAt`/`drawHandle` teardrop maths copy-salvage into the Compose draw layer (~150 lines) |

`NativeScrollPageView.kt` (341 lines) is the continuous-mode twin of `NativePageView`:
same `onDraw`/handle/selection logic, page-scoped callbacks (`SelectionCallbacks`).
In the Compose replacement both collapse into one page composable; the session's
per-page callback wiring (`selectionStartScroll` etc.) is session logic and survives.

### 5.2 Keeping the C++ engine + JNI surface verbatim

- **`NativeEpub.kt` — verbatim, zero edits, zero shims.** Pure `external fun` object
  (23 JNI entries: `openBook`, `openExternal`, `setChapterOverride`, `openDocument`,
  `pageCount`, `pageAnchor`, `pageForSource`, `pageForId`, `linkAt`, `imageAt`,
  `caretAt`, `wordAt`, `selectionTrim/Lookup/Rects/Endpoints`, `isVertical[_Rtl]`,
  `renderPageInto`, `closeDocument/closeBook`, `search`, `textAround`). Its only
  platform assumption is `System.loadLibrary("dictionary_core")` (l.16) — satisfied
  on desktop by shipping the desktop-built library under that name/path in pc-port.
- **C++ engine (`chimahon/src/main/cpp/native_epub/src/*`: epub, xhtml, style, layout,
  fragment, font_engine, render, image — plus `third_party/stb/stb_image.h`) is
  Android-free** (measured: only a stray "jni" substring in a comment in `epub.cpp`;
  no `android/` includes). Per [native-packages.md](native-packages.md) it already
  builds via portable CMake (`DC_PORTABLE_RENDERER`, HarfBuzz/FreeType shared with the
  dictionary renderer in the same `dictionary_core` target).
- **JNI glue (`chimahon/src/main/cpp/native_epub_jni.cpp`, 1,358 lines)** includes
  `<jni.h>` + `<android/log.h>` (l.1–3) only. Desktop build of the *same* translation
  unit needs: a 1-header pc-port shim mapping `__android_log_print` → stderr/stdout
  (~30 lines, new file — doctrine level 3), and a build-file change: drop
  `android jnigraphics` from `target_link_libraries(dictionary_core PRIVATE android jnigraphics dl log)`
  (`chimahon/src/main/cpp/CMakeLists.txt`, native_epub section) → link `dl` only on desktop.
  `renderPageInto(document, page, ByteBuffer)` contract is already platform-neutral:
  direct `ByteBuffer` ≥ `width*height*4` **RGBA8888** bytes, returns bytes written.
  Desktop consumption is therefore: same buffer → Skiko `Image.makeRaster` /
  `Bitmap` wrap — the JNI signature does not change.
- **What changes in `renderBitmap` (copy-adapted session, ~15 lines):**
  `Bitmap.createBitmap(...).copyPixelsFromBuffer(buf)` + margin composite
  (`Canvas(out).drawBitmap(content, marginX, marginY)`, l.1461–1473) becomes
  Skiko raster creation from the same `ByteBuffer`, with margin compositing via
  Compose `drawInto`/offset placement instead of an intermediate bitmap erase+draw
  (actually *simpler*: draw the page bitmap at `marginX/marginY` offset in Compose;
  background colour is the container fill). Bitmap recycling/pooling
  (`parkReusableBitmaps`, `reusableOut/reusableContent`, `isBitmapInUse` 160 ms
  animation guard) is Android-View-era lifetime management; in Compose, lifetime is
  owned by composition state — the pool can be dropped in the copy, *provided* the
  copy keeps the token discipline (`pagedRenderToken` supersede checks, `layoutToken`)
  that prevents stale renders overwriting newer pages. Flag as the highest-risk
  spot in the copy-adapt: keep token checks byte-identical, change only allocation.
- **`LongPressGate` (119 lines):** timing/state logic (650 ms hold, touch-slop,
  ambiguous-gesture 2× extension, monotonic `SystemClock`) is portable; its API
  (`View`, `MotionEvent`, `Handler`) is not. Desktop: re-host the same state machine
  on Compose `pointerInput` (`detectTapGestures(onLongPress)` + `awaitPointerEvent`
  slop checks) in new pc-port code (~120–180 lines), or in the copy-adapted session
  file. Do not shim `MotionEvent` to make the original compile — its
  `classification`/`getPointerId` semantics have no desktop meaning (mouse-first input).

### 5.3 Desktop novel shell mapping (new pc-port code, same composable signatures)

`ReaderScreen.kt` (Tier B) compiles unedited if pc-port provides, in package
`chimahon.novel.ui.reader`, desktop versions of the three composables it calls —
with the Android originals excluded from the desktop compilation:

| Excluded Android original | Desktop replacement (new) | Session/logic retained |
|---|---|---|
| `NativeReaderView` AndroidView host + `NativeReaderContainer` (ScrollView/HorizontalScrollView + LinearLayout slot columns) | Same-signature `@Composable NativeReaderView` (pc-port) hosting: paged mode = single-page `Box`+`Image`+`pointerInput`; continuous mode = `LazyColumn` (horizontal text) / `LazyRow` (vertical-rl), item key = page index | Copy-adapted `NativeReaderSession` (§5.1): `open/close`, `layoutChapter`, `loadChapterIfNeeded`, scroll-window *policy* (`setupScrollWindow` ±2 materialisation → LazyList `beyondViewportPageCount` + prefetch; `visibleScrollPageAtCenter` → `firstVisibleItemIndex` + `intraFraction` from item offset; `ScrollPos` restore maths unchanged), tap-zone/link/image/word lookup order (`imageAt` → `linkAt` → tap-lookup → zones, l.1142–1202/1496+), selection drag/handle maths, highlights, progress reporting. `scrollByPageTo`'s `scrollTo` becomes `LazyListState.scrollToItem(offsetPx)` |
| `NativeImageChapterView` → `ImageChapterView : FrameLayout` + SSIV | Same-signature composable with Coil3 `AsyncImage` + zoom leaf (same spike pick as manga §4c) | Coil request construction (CachePolicy/size) salvaged from the original composable body |
| `NovelImageViewer` → `NovelImageView : FrameLayout` + `NovelSubsamplingImageView : SSIV` + OCR block mapping | Same-signature composable; page = Coil/zoom leaf; OCR blocks drawn as Compose Canvas overlay | OCR mapping helpers (`OcrResult.toNovelOcrBlock`, `blockViewRect`/`lineViewRect` float maths, l.557–621) copy-salvaged; clipboard/share/save paths (`FileProvider`, `MediaStore`, `MediaScannerConnection`) become desktop file-save in shell (feature, not core reading) |

| (d) novel copy-adapt | Assessment |
|---|---|
| Chimahon files touched | **0 in `mihon/`.** Copied-and-edited in pc-port: `NativeReaderView.kt` (session copy-adapt; View classes deleted), `NativeScrollPageView.kt` (deleted, merged into page composable), `NativeImageChapterView.kt`/`NovelImageViewer.kt` hosts replaced. Verbatim: `NativeEpub.kt`, `ReaderViewModel.kt` (Tier B), `ReaderResourceSanitizer.kt`, `LongPressGate` *logic* (re-hosted) |
| New code | ~**1,200–1,800 lines** (page composables + LazyColumn scroll window wiring + pointer-input selection/drag + handle drawing) + ~30-line `android/log.h` shim + CMake desktop variant (build file only). Functional-shim alternative (compile originals against desktop Views): 2,500–4,000 lines and still needs the copy-adapted scroll slots — worse on both axes |
| Behaviour-drift risk | **Medium.** Highest-risk spots: (1) bitmap-pool removal vs token discipline (§5.2), (2) scroll-window materialisation timing (LazyList prefetch ≠ manual ±2 window; mitigate with `beyondViewportPageCount=2` + same `scrollLoading` dedupe), (3) selection drag edge-auto-scroll (`edgeAutoScrollDuringDrag` depends on ScrollView scroll APIs — reimplement against `LazyListState`), (4) vertical-text horizontal scroll direction (LazyRow `reverseLayout` + RTL handling must match `isVerticalRtl` branches). All *layout* (C++ `openDocument` per-chapter layout, page anchors, `pageForSource` restore) is engine-verbatim — zero drift there by construction |
| Verdict | **Recommended for novel.** Engine + JNI + session algorithms verbatim/copy-identical; only the display/input plumbing (ScrollView/HorizontalScrollView/MotionEvent/GestureDetector) is replaced, exactly as doctrine level 4 prescribes |

---

## 6. Per-method summary

| | (a) KMP + full android.* shims | (b) Binary reuse + shadows | (c) CMP shell (manga) / (d) copy-adapt (novel) |
|---|---|---|---|
| Chimahon (`mihon/`) edits | 0 | 0 | 0 |
| Copied-file content edits | 0 (by construction) | n/a (bytecode) | 0 for ~48 logic files; shell files excluded; 2 novel files copy-edited |
| New pc-port code | 7k–10k lines | 0.3–0.6k glue (+ test-harness-as-runtime) | Manga shell 2.5–3.5k + shims ~1k; Novel 1.2–1.8k |
| Runs a real window with real pixels/input | Only after building a mini-Android | **No** (Robolectric has no window/input; graphics shadowed) | Yes (native CMP desktop) |
| Drift risk | High (cloned physics, silent reflection failures) | Extreme (shadow ≠ device semantics) | Medium, confined to shell feel (pager snap, lazy-list prefetch, mouse-first zoom) |
| Constraint-1 (no JRE in product) | Needs GraalVM packaging of JVM+shims | Needs GraalVM embedding of android-all — unproven | Standard CMP desktop packaging per strategy.md (GraalVM or native host decision applies equally to all methods) |
| Verdict | Reject wholesale; keep symbol-shim subset | Reject for UI; tests only | **Adopt** |

---

## 7. Recommended sequence (single)

Do novel before manga (smaller shell, engine already portable, proves the JNI +
Compose Canvas path end-to-end):

1. **Toolchain proof on Tier A (days, zero edits).** In pc-port, compile the copied
   Tier-A files (manga model/loaders/settings + presentation/reader; novel sheets/
   sanitizer/statistics/`NativeEpub`) for CMP desktop (`jvm("desktop")`) with only
   build-file artifact swaps (CMP BOM, Coil3 JVM, Voyager KMP, moko `jvm` target,
   JetBrains lifecycle 2.10.x, `org.json:json`, coroutines-swing). Hash-verify copies
   against `mihon/` originals. Add the symbol-shim set (`Context`/`Application`/
   `Uri`/`RectF`/`PointF`/`Handler`/`Log`/`LocalContext`/`LocalView`/`LocalActivity`,
   ~600–1,000 lines) and prove Tier B compiles: both ReaderViewModels,
   `ReaderScreen.kt` (novel), `OcrLookupPopup.kt`, loaders with UniFile/ArchiveReader
   leaves. Port existing unit tests first (doctrine level 4): domain chapter-service
   tests, `OcrCoordinateMapper` maths checks.
2. **Boundary stubs.** Desktop `ReaderActivity` + `PagerViewer`/`WebtoonViewer`
   compile-stubs (§4c) so manga `ReaderViewModel.kt` + `ReadingMode.kt` compile
   unedited. Verify `onViewerLoaded` no-op degradation for Pager-only features.
3. **Novel reader end-to-end (§5).** Desktop-build `dictionary_core` (native_epub +
   renderer) via portable CMake with `android/log.h` shim; load `NativeEpub` verbatim
   on desktop JVM; copy-adapt `NativeReaderSession` into a pc-port Compose host
   (paged `Image` + `LazyColumn` continuous, selection/highlight/handle drawing,
   `LongPressGate` re-hosted on `pointerInput`). Ship criterion: paged + continuous +
   selection + highlights + progress restore (`ScrollPos`) match Android behaviour on
   a fixture EPUB (horizontal + vertical-rl).
4. **Manga pager shell (§4c).** `HorizontalPager`/`VerticalPager` + Coil3 `AsyncImage`
   + zoom/subsampling leaf (spike-pick Landscapist vs panpf ZoomImage on one
   long-strip and one double-page fixture; fallback full-bitmap zoom for paged mode).
   Copy-salvage `PagerPageHolder.process()` pipeline + panel-zoom maths. Wire via
   `onViewerLoaded(desktopPagerViewer)`.
5. **Manga webtoon shell.** `LazyColumn` + zoomable container; copy-salvage
   `WebtoonViewer` current-page/preload/threshold logic; transition items via the
   existing Tier-A `presentation/reader/ChapterTransition.kt`.
6. **OCR overlay + lookup (last, highest leaf count).** `OcrCoordinateMapper` (Tier B
   verbatim) + Compose-Canvas overlay replacing `OcrSubsamplingImageView.onDraw`;
   `OcrLookupPopup.kt` (Tier B, already Compose) reused as-is once its Bitmap leaf
   (OCR image decode) is provided by the shell's Skiko decode.

Explicitly **not** in sequence: functional View/RecyclerView/ViewPager shims (a),
Robolectric-as-runtime (b), SwingPanel-hosted View clones (c-variant), MPV/ExoPlayer/
Glance/DataStore/WorkManager reader work (§2.3 zero-imports), WebView-in-reader and
share/save-image features (shell-excluded; revisit after core reading ships).

---

## 8. Sources checked (web, 2026-12-13)

- **Coil 3 CMP/desktop:** Coil docs — "Full support for Compose Multiplatform
  including all major targets (Android, iOS, JVM, JS, WASM)"; desktop uses Skiko;
  artifacts `coil`/`coil-core`/`coil-compose`/`coil-network-okhttp` published for JVM.
  <https://coil-kt.github.io/coil/upgrading_to_coil3> ·
  <https://github.com/coil-kt/coil/blob/main/docs/getting_started.md>
- **Voyager desktop:** platform table ✅ Desktop for navigator/screenmodel/
  tab-navigator/transitions; supported platforms Android/iOS/Desktop/Web.
  <https://voyager.adriel.cafe/setup/#platform-compatibility>
- **moko-resources JVM/CMP:** JVM target + Compose Multiplatform support,
  `resources-compose` artifact, compose-jvm-app sample.
  <https://github.com/icerockdev/moko-resources>
- **CMP desktop interop:** desktop interop is Swing (`SwingPanel`/`ComposePanel`);
  Android `AndroidView` is the separate Android mechanism. Interop blending is
  experimental; SwingPanel is rectangular/on-top by default.
  <https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-desktop-swing-interoperability.html> ·
  <https://sekin.in/compose-multiplatforms-auto-sizing-interop-views-what-changes-on-desktop/>
- **CMP desktop multitouch:** "does not support multitouch gestures… pinch-to-zoom
  cannot be implemented with Compose Multiplatform for desktop" (mouse-first);
  zoom libraries confirm pinch unsupported on desktop, mouse-wheel/double-tap used.
  <https://kotlinlang.org/docs/multiplatform/compose-platform-specifics.html#touch-and-mouse-support> ·
  <https://github.com/usuiat/Zoomable>
- **CMP Horizontal/VerticalPager:** `androidx.compose.foundation.pager`
  `HorizontalPager`/`VerticalPager` are commonMain composables (lazy, snap fling,
  `reverseLayout`).
  <https://developer.android.com/develop/ui/compose/layouts/pager> ·
  <https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/pager/Pager.kt>
- **Subsampling/zoom CMP leaves:** Landscapist `landscapist-zoomable` claims
  Android+iOS+Desktop subsampling with Coil3; panpf `zoomimage` supports CMP incl.
  JVM desktop with subsampling + Coil integration; Telephoto is the Android
  subsampling reference (davemorrissey SSIV adaptation). Pick by spike — claims
  above are vendor docs, not yet locally verified.
  <https://skydoves.github.io/landscapist/zoomable/> ·
  <https://github.com/panpf/zoomimage> ·
  <https://saket.github.io/telephoto/zoomableimage/sub-sampling> ·
  <https://github.com/davemorrissey/subsampling-scale-image-view>
- **Lifecycle/ViewModel KMP:** ViewModel KMP since 2.8.0; at 2.10.x use JetBrains
  `org.jetbrains.androidx.lifecycle:*`, official androidx KMP artifacts from 2.11.0;
  desktop `viewModelScope` needs `kotlinx-coroutines-swing`.
  <https://developer.android.com/kotlin/multiplatform/viewmodel> ·
  <https://kotlinlang.org/docs/multiplatform/compose-viewmodel.html>
- **Robolectric (method b):** test-time sandbox with instrumented `android-all` +
  shadows; native code/system services cannot execute on the dev machine; not a
  product runtime.
  <https://robolectric.org/architecture> · <https://robolectric.org/extending>
- **Injekt:** Kohesive injekt-core is a JVM library (`uy.kohesive.injekt:injekt-core`);
  Mihon fork (`mihonapp/injekt`) patches thread-safety, `patchInjekt()` called from app entry.
  <https://github.com/kohesive/injekt> · <https://github.com/mihonapp/injekt>

Open spike questions (measure before committing): (1) Landscapist vs panpf ZoomImage
subsampling quality/perf on a 8000×12000 webtoon strip with Coil3 desktop;
(2) `coil-gif` desktop availability / animated-GIF fallback cost;
(3) CMP version's `LocalContext` availability on desktop (shim anyway per strategy);
(4) GraalVM native-image vs Kotlin/Native host decision (strategy.md "open") —
all methods above are JVM-target-shaped because Injekt + Coil-OkHttp + JNI favour JVM;
if host goes Kotlin/Native, Injekt and JNI glue need C-ABI shims and Tier-A/B
classification must be re-checked for JVM-only symbols (`java.io`, `org.json:json`).

---

## Appendix A. Per-file tier classification (100 reader files)

Tier A = compiles+runs verbatim in CMP desktop after build-file artifact swaps.
A\* = verbatim given a desktop `Local*` shim. B = compiles unedited given symbol
shims (leaf types only); logic runs. C = View shell (excluded on desktop; logic
copy-salvaged per §4c/§5). Line counts from measurement.

### Manga — `eu/kanade/tachiyomi/ui/reader/**` (61 files)

- **A:** `chapter/ReaderChapterItem.kt` (13), `loader/EpubPageLoader.kt` (32),
  `loader/HttpPageLoader.kt` (266), `loader/PageLoader.kt` (47, `CallSuper` annotation),
  `loader/PdfPageLoader.kt` (29), `model/ChapterTransition.kt` (36),
  `model/InsertPage.kt` (12), `model/ReaderChapter.kt` (52), `model/ReaderItem.kt` (4),
  `model/ReaderPage.kt` (29), `model/ViewerChapters.kt` (21),
  `setting/ReaderBottomButton.kt` (36), `setting/ReaderOcrSource.kt` (55),
  `setting/ReaderSettingsScreenModel.kt` (31, Voyager ScreenModel),
  `viewer/MissingChapters.kt` (13), `viewer/OcrTextBlock.kt` (262),
  `viewer/PopupLayout.kt` (227), `viewer/ViewerConfig.kt` (100)
- **B:** `loader/ChapterLoader.kt` (165, `Context`), `loader/DirectoryPageLoader.kt` (30, UniFile),
  `loader/ArchivePageLoader.kt` (111, Application/UniFile), `loader/DownloadPageLoader.kt` (77, Application/Uri/UniFile),
  `ReaderViewModel.kt` (3248, Application/Uri/Bitmap/SystemClock symbols),
  `setting/ReaderPreferences.kt` (384, Build + SSIV const), `setting/ReadingMode.kt` (124, R + shell-type symbols → boundary stubs),
  `viewer/Viewer.kt` (46, View/KeyEvent/MotionEvent symbols), `viewer/ViewerNavigation.kt` (63, RectF/PointF/Color),
  `viewer/navigation/EdgeNavigation.kt` (33), `KindlishNavigation.kt` (29), `LNavigation.kt` (37), `RightAndLeftNavigation.kt` (29) (all RectF),
  `viewer/OcrCoordinateMapper.kt` (541, RectF), `viewer/OcrLookupPopup.kt` (1630, Bitmap/Build/Log + LocalContext),
  `viewer/GestureDetectorWithLongTap.kt` (76, Handler/GestureDetector),
  `viewer/navigation/DisabledNavigation.kt` (19, via `ViewerNavigation` RectF), `setting/ReaderOrientation.kt` (70, `ActivityInfo` const + icons/moko)
- **C:** `ReaderActivity.kt` (2613), `ReaderNavigationOverlayView.kt` (114),
  `SaveImageNotifier.kt` (122), `viewer/ReaderPageImageView.kt` (1146),
  `viewer/OcrSubsamplingImageView.kt` (746), `viewer/ReaderButton.kt` (30),
  `viewer/ReaderProgressIndicator.kt` (74), `viewer/ReaderTransitionView.kt` (95),
  `viewer/pager/Pager.kt` (231), `viewer/pager/PagerConfig.kt` (276),
  `viewer/pager/PagerPageHolder.kt` (1030), `viewer/pager/PagerTransitionHolder.kt` (160),
  `viewer/pager/PagerViewer.kt` (693), `viewer/pager/PagerViewerAdapter.kt` (399),
  `viewer/pager/PagerViewers.kt` (72), `viewer/webtoon/WebtoonAdapter.kt` (205),
  `viewer/webtoon/WebtoonBaseHolder.kt` (30), `viewer/webtoon/WebtoonConfig.kt` (168),
  `viewer/webtoon/WebtoonFrame.kt` (125), `viewer/webtoon/WebtoonLayoutManager.kt` (53),
  `viewer/webtoon/WebtoonPageHolder.kt` (547), `viewer/webtoon/WebtoonRecyclerView.kt` (399),
  `viewer/webtoon/WebtoonSubsamplingImageView.kt` (21), `viewer/webtoon/WebtoonTransitionHolder.kt` (154),
  `viewer/webtoon/WebtoonViewer.kt` (665)

### Manga presentation — `eu/kanade/presentation/reader/**` (21 files)

- **A:** `ChapterTransition.kt` (375), `DisplayRefreshHost.kt` (104),
  `OcrRegionSelector.kt` (105), `OcrSearchDialog.kt` (214), `OrientationSelectDialog.kt` (100),
  `ReaderContentOverlay.kt` (50), `ReaderPageActionsDialog.kt` (250), `ReaderPageIndicator.kt` (67),
  `ReadingModeSelectDialog.kt` (98), `appbars/ExhUtils.kt` (266), `appbars/ReaderAppBars.kt` (309),
  `appbars/ReaderBottomBar.kt` (214), `appbars/ReaderTopBar.kt` (226),
  `components/ChapterNavigator.kt` (356), `components/ModeSelectionDialog.kt` (92),
  `settings/ReadingModePage.kt` (370), `stats/MangaStatsSheet.kt` (222, `Context` import — A\* in practice)
- **A\*:** `ChapterListDialog.kt` (138, `LocalContext`), `settings/ReaderSettingsDialog.kt` (72, `LocalView`),
  `settings/GeneralSettingsPage.kt` (186, `LocalActivity`)
- **B:** `settings/ColorFilterPage.kt` (133, `androidx.core.graphics` color extensions)

### Novel — `chimahon/novel/ui/reader/**` + `chimahon/nativeepub/**` (18 files)

- **A:** `ChapterListSheet.kt` (142), `EinkRefreshHost.kt` (90), `HighlightsSheet.kt` (122),
  `ReaderResourceSanitizer.kt` (156), `ReaderStatisticsTracker.kt` (194), `SearchSheet.kt` (94),
  `StatisticsSheet.kt` (177), `chimahon/nativeepub/NativeEpub.kt` (81, JNI object)
- **B:** `ReaderViewModel.kt` (1718, Context/Log — pure bridge/state logic),
  `ReaderScreen.kt` (756, Bitmap/Log/Lifecycle + calls the 3 AndroidView composables by name),
  `AppearanceSheet.kt` (1168, Uri + activity-result launcher), `NovelChapterTransition.kt` (347, BackHandler)
- **C:** `NativeReaderView.kt` (2461 — session copy-adapted per §5; View classes replaced),
  `NativeScrollPageView.kt` (341), `NativeImageChapterView.kt` (272 — `ImageChapterView` View replaced, composable signature kept),
  `NovelImageViewer.kt` (679 — `NovelImageView`/`NovelSubsamplingImageView` replaced, composable signature kept),
  `NovelReaderActivity.kt` (317 — Activity shell, desktop entry is `ReaderScreen`),
  `chimahon/nativeepub/LongPressGate.kt` (119 — timing logic re-hosted on `pointerInput`, §5.2)

*End of reader-port-methods. Chimahon tree untouched (read-only audit); all new-code
estimates are for pc-port-owned files. Next update trigger: subsampling-leaf spike
result (§8) and host-runtime decision (strategy.md).*
