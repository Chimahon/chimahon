# Reader deep audit — Chimahon manga + novel readers (least-work desktop port)

> **Handoff notice (2026-12-18):** historical pre-implementation analysis. Manga now runs via the real `PagerViewer`/`WebtoonViewer`/SSIV hierarchy drawn into Skia with full reader OCR wired (`architecture.md` & `test-results.md` §§36–39, 57), and Novels run via compiled `dictionary_core` (`native_epub`) + `DesktopNovelReaderScreen` (`test-results.md` §§56–57); see [handoff.md](handoff.md).

Scope audited (historical baseline): `<repo-root>/`

- Manga: `app/src/main/java/eu/kanade/tachiyomi/ui/reader/` + `app/src/main/java/eu/kanade/presentation/reader/`
- Novel: `app/src/main/java/chimahon/novel/ui/reader/` (+ settings at `chimahon/novel/data/NovelReaderSettings.kt`, JNI surface at `chimahon/nativeepub/NativeEpub.kt`, engine at `chimahon/src/main/cpp/native_epub/`)
- Tests under `app/src/test/...` matching `reader|Reader|Ocr|Novel|Popup`.

Counting: lines = `len(text.splitlines())` per `.kt` file; `android import count` = `import android.*` + `import androidx.*` lines. “AndroidX” includes Compose imports (`androidx.compose.*`), so the Compose column disambiguates.

## 0. Totals and TL;DR verdict

| Tree | Files | Lines | Verdict |
|---|---:|---:|---|
| `tachiyomi/ui/reader/` (manga logic + Android Views) | 61 | 18,084 | Logic/model/loaders salvage-or-reuse; pager/webtoon/image-view shell is a true rewrite |
| `eu/kanade/presentation/reader/` (manga Compose chrome) | 21 | 3,926 | Mostly reuse verbatim on Compose Multiplatform; small Android leaves to swap |
| `chimahon/novel/ui/reader/` | 16 | 9,017 | Session/ViewModel logic salvage; `NativeReaderView` shell (2,459 lines) rewrites display/input only |
| **Kotlin subtotal** | **98** | **31,027** | |
| `chimahon/nativeepub/NativeEpub.kt` + `LongPressGate.kt` (outside the 3 trees) | 2 | 80 + 109 | JNI signature reuse verbatim; gate is Android-Handler shell, salvage its state machine |
| Native engine `chimahon/src/main/cpp/native_epub/src/*.{cpp,hpp}` (excl. vendored `stb_image.h`, 7,103 lines) | 16 | 4,759 | Reuse as-is via existing portable CMake — see §2.5 |
| JNI glue `chimahon/src/main/cpp/native_epub_jni.cpp` | 1 | 1,274 | Salvage: 23 exports, trim Android logging/JNI bookkeeping for desktop |

Headline corrections to common assumptions:

1. **Manga pager is not ViewPager2.** It is a forked old `androidx.viewpager.widget.DirectionalViewPager` subclassed by `Pager` (`viewer/pager/Pager.kt:24`), including reflection into its private `mScroller`/`mTouchSlop` fields for e-ink mode. There is no ViewPager2/RecyclerView-pager to lift; the pager container mechanics must be rewritten regardless, which *lowers* the loss from discarding it.
2. **Webtoon is RecyclerView** (`WebtoonRecyclerView : RecyclerView`, `WebtoonAdapter`, `WebtoonLayoutManager`) — also a shell rewrite on desktop, but its *config/scroll-distance/padding logic* is pure and reusable.
3. **Novel reader has no WebView fallback anymore** — explicitly documented at `ReaderScreen.kt:339-342` (see §2.1). Do not budget for resurrecting `ReaderWebView`; the only engine is NativeEpub.
4. **The heavy lifting in the novel reader is already off-Kotlin.** Pagination, shaping, vertical text, word/sentence/selection geometry all live in C++ behind 24 JNI methods. The Kotlin layer is a session + bitmap blitter + gesture state machine. Desktop work is therefore mostly *display shell*, not *engine*.
5. **Position identity differs per reader and must be preserved verbatim:** manga = `ReaderPage.index` + `ReaderChapter.requestedPage/last_page_read`; novel = native **source byte offset** (`pageForSource`/`pageAnchor`), not page number and not progress fraction (fraction only as a cold-start approximation, `NativeReaderView.kt:620-663`).

Least-work summary (detail in §5):

| Piece | Action | Effort |
|---|---|---|
| Native EPUB C++ engine + CMake | Reuse verbatim, desktop target | M (3–6 d) |
| `NativeEpub` JNI signature | Reuse verbatim behind JVM-JNI or cinterop shim | S–M (1–3 d) |
| Novel `ReaderViewModel`/`ReaderBridge`/`ReaderLoaderViewModel` logic | Salvage logic, swap Context/DataStore leaves | M (3–5 d) |
| Novel display shell (`NativeReaderView` paged + scroll windows, `NativeScrollPageView`, `NativePageView`) | Rewrite shell in Compose, keep every geometry/selection rule | L (6–10 d) |
| Manga loaders/model/settings/prefs enums | Reuse verbatim (leaf swaps only) | S (1–2 d) |
| Manga `ReaderViewModel` | Salvage state machine, strip `Bitmap/Uri/Application` from state/events | L (5–8 d) |
| Manga pager + webtoon containers | Rewrite shell (Compose), salvage config/adapter ordering logic | XL (10–15 d) |
| Manga image views (`ReaderPageImageView`, `OcrSubsamplingImageView`, SSIV/PhotoView) | Rewrite shell; salvage OCR draw/hit-test geometry + `OcrCoordinateMapper` | L (6–10 d) |
| Manga Compose presentation (`presentation/reader/`) | Reuse verbatim mostly | S–M (2–4 d) |
| OCR popup (`OcrLookupPopup`, 1,629 lines) | Salvage logic, rewrite window shell | M–L (4–7 d) |

---

## 1. Manga reader

### 1.1 Layout and per-file inventory

`app/src/main/java/eu/kanade/tachiyomi/ui/reader/` — 61 files, 18,084 lines.

| Lines | File | android/androidx imports | Compose imports | Class |
|---:|---|---:|---:|---|
| 2,612 | `ReaderActivity.kt` | 84 | 43 | Android `Activity` + Compose content host — **shell, rewrite** |
| 3,247 | `ReaderViewModel.kt` | 15 | 4 | State machine, chapter loading, OCR, stats — **salvage logic** |
| 113 | `ReaderNavigationOverlayView.kt` | 11 | 0 | Custom `View` drawing tap zones — shell |
| 121 | `SaveImageNotifier.kt` | 6 | 0 | Notification + bitmap save — shell/leaf |
| 12 | `chapter/ReaderChapterItem.kt` | 0 | 0 | Pure data |
| 164 | `loader/ChapterLoader.kt` | 1 | 0 | Loader selection logic |
| 265 | `loader/HttpPageLoader.kt` | 0 | 0 | Priority queue + preload — **pure logic** |
| 110 | `loader/ArchivePageLoader.kt` | 1 | 0 | Archive IO |
| 76 | `loader/DownloadPageLoader.kt` | 2 | 0 | Downloaded-chapter IO |
| 29 | `loader/DirectoryPageLoader.kt` | 0 | 0 | Pure IO |
| 31 | `loader/EpubPageLoader.kt` | 0 | 0 | Pure IO |
| 28 | `loader/PdfPageLoader.kt` | 0 | 0 | Pure IO |
| 46 | `loader/PageLoader.kt` | 1 | 0 | Abstract base (`@CallSuper` only) |
| 35 | `model/ChapterTransition.kt` | 0 | 0 | Pure data |
| 11 | `model/InsertPage.kt` | 0 | 0 | Pure data (dual-page insert marker) |
| 51 | `model/ReaderChapter.kt` | 0 | 0 | Pure state (`State.Loading/Loaded/Error`) |
| 3 | `model/ReaderItem.kt` | 0 | 0 | Marker interface |
| 28 | `model/ReaderPage.kt` | 0 | 0 | Page state: `index,url,imageUrl,stream,shiftedPage,isolatedPage,fullPage,chapter` |
| 20 | `model/ViewerChapters.kt` | 0 | 0 | Pure (`prevChapter,currChapter,nextChapter`) |
| 383 | `setting/ReaderPreferences.kt` | 2 | 1 | Pref keys + enums (see §3) — **reuse verbatim** |
| 123 | `setting/ReadingMode.kt` | 2 | 0 | Enum + `toViewer()` factory — reuse enum, replace factory |
| 69 | `setting/ReaderOrientation.kt` | 8 | 7 | Enum + Compose icons + `ActivityInfo` — enum salvage |
| 35 | `setting/ReaderBottomButton.kt` | 0 | 0 | Pure enum |
| 54 | `setting/ReaderOcrSource.kt` | 1 | 0 | Pure enum + key builder (has a test) |
| 30 | `setting/ReaderSettingsScreenModel.kt` | 0 | 0 | Pure screen-model shell |
| 45 | `viewer/Viewer.kt` | 3 | 0 | Interface: `getView/setChapters/moveToPage/handleKeyEvent/handleGenericMotionEvent` |
| 99 | `viewer/ViewerConfig.kt` | 0 | 0 | Pure config (e-ink/volume flags, listeners) |
| 62 | `viewer/ViewerNavigation.kt` | 3 | 0 | Tap-zone geometry (`RectF` regions + `getAction(PointF)`) |
| 18–36 | `viewer/navigation/{Disabled,Edge,Kindlish,L,RightAndLeft}Navigation.kt` | 0–1 | 0 | Zone layouts — **pure geometry, reuse** |
| 75 | `viewer/GestureDetectorWithLongTap.kt` | 6 | 0 | Android gesture timing — shell, salvage timing constants |
| 12 | `viewer/MissingChapters.kt` | 0 | 0 | Pure helper |
| 540 | `viewer/OcrCoordinateMapper.kt` | 1 | 0 | **Pure logic** (only `RectF`) — reuse, see §1.4 |
| 261 | `viewer/OcrTextBlock.kt` | 0 | 0 | Pure data (`OcrTextBlock`, `OcrLineGeometry`, char spans) |
| 1,629 | `viewer/OcrLookupPopup.kt` | 64 | 72 | Compose-in-`PopupWindow` dictionary popup — salvage logic, rewrite window shell |
| 745 | `viewer/OcrSubsamplingImageView.kt` | 14 | 0 | SSIV subclass: OCR boxes, hit-test, gestures — shell + salvage geometry |
| 230 | `viewer/PopupLayout.kt` | 0 | 0 | **Pure geometry** (has a test) |
| 29 | `viewer/ReaderButton.kt` | 3 | 0 | Tiny custom View — discard |
| 1,145 | `viewer/ReaderPageImageView.kt` | 25 | 0 | Image decode/zoom/OCR host (SSIV + PhotoView + Coil) — **rewrite shell, salvage rules** |
| 73 | `viewer/ReaderProgressIndicator.kt` | 16 | 8 | Loading spinner View wrapping Compose — discard |
| 94 | `viewer/ReaderTransitionView.kt` | 13 | 10 | Chapter-transition placeholder View — discard shell, keep copy |
| 230 | `viewer/pager/Pager.kt` | 8 | 0 | `DirectionalViewPager` + tap/long-tap + e-ink reflection — **true rewrite** |
| 275 | `viewer/pager/PagerConfig.kt` | 2 | 0 | Pref→config mapping (dual-page, crop, zoom, nav) — **reuse logic** |
| 1,029 | `viewer/pager/PagerPageHolder.kt` | 10 | 0 | Page bitmap prep: split/merge/rotate/panel detect + OCR remap calls — salvage logic, rewrite holder |
| 159 | `viewer/pager/PagerTransitionHolder.kt` | 10 | 0 | Transition placeholder holder — discard shell |
| 692 | `viewer/pager/PagerViewer.kt` | 13 | 0 | Pager controller: move/panel/pan, key/motion routing — salvage movement rules |
| 398 | `viewer/pager/PagerViewerAdapter.kt` | 3 | 0 | `PagerAdapter` + double-page ordering (`shiftedPage/fullPage`) — salvage ordering logic |
| 71 | `viewer/pager/PagerViewers.kt` | 1 | 0 | `L2RPagerViewer/R2LPagerViewer/VerticalPagerViewer` direction overrides — salvage, tiny |
| 204 | `viewer/webtoon/WebtoonAdapter.kt` | 5 | 0 | `RecyclerView.Adapter` + `DiffUtil` — shell, salvage item model |
| 29 | `viewer/webtoon/WebtoonBaseHolder.kt` | 4 | 0 | `ViewHolder` base — discard |
| 167 | `viewer/webtoon/WebtoonConfig.kt` | 0 | 0 | **Pure config** (padding, scroll distance, scale type, crop) |
| 124 | `viewer/webtoon/WebtoonFrame.kt` | 6 | 0 | Touch-observing frame — shell |
| 52 | `viewer/webtoon/WebtoonLayoutManager.kt` | 2 | 0 | `LinearLayoutManager` + extra-layout-space — shell |
| 546 | `viewer/webtoon/WebtoonPageHolder.kt` | 11 | 0 | Webtoon page bitmap prep (splitAndMerge, seam) — salvage logic |
| 398 | `viewer/webtoon/WebtoonRecyclerView.kt` | 11 | 0 | `RecyclerView` + fling/scroll handling — **true rewrite** |
| 20 | `viewer/webtoon/WebtoonSubsamplingImageView.kt` | 3 | 0 | SSIV subclass (sizes to page width) — discard, behaviour is one flag |
| 153 | `viewer/webtoon/WebtoonTransitionHolder.kt` | 9 | 0 | Transition holder — discard shell |
| 664 | `viewer/webtoon/WebtoonViewer.kt` | 16 | 0 | Webtoon controller, scroll listener, active-page detection — salvage rules |

Pure-logic subset (0 android/androidx imports): 21 files — all of `model/`, `loader/{Directory,Epub,Http,Pdf}PageLoader`, `setting/{ReaderBottomButton,ReaderSettingsScreenModel}`, `viewer/{MissingChapters,OcrTextBlock,PopupLayout,ViewerConfig}`, 1 navigation file, `WebtoonConfig`, `chapter/ReaderChapterItem`. These recompile on desktop with at most leaf swaps (see §5).

### 1.2 `ReaderViewModel.kt` (3,247 lines, 15 android imports — salvage, do not rewrite)

Constructor injects `Application` plus ~20 collaborators (source manager, download manager/provider, history/chapter/manga repositories, chapter loader, OCR manager/cache, preferences, incognito). Key structure:

- `State` (`:2854`): `manga, viewerChapters, bookmarked, isLoadingAdjacentChapter, currentPage, viewer: Viewer?, dialog, menuVisible, brightnessOverlayValue (-100..100), ocrScanProgress, ocrSource, regionOcrEnabled, mokuroAvailable` + SY fields (`currentPageText` for double-page label, `doublePages, lastShiftDoubleState, indexPageToShift, autoScroll…`). `currentChapter`/`totalPages` are derived, not stored.
- `Dialog` sealed (`:3040`): `Loading, Settings, ReadingModeSelect, OrientationModeSelect, ChapterList, OcrSearch, PageActions(page,extraPage?), AutoScrollHelp/RetryAllHelp/BoostPageHelp`.
- `Event` sealed (`:3068`): `ReloadViewerChapters, PageChanged, InitializeOcrResources, SetOrientation, SetCoverResult, SavedImage, ShareImage(uri,…), CopyImage(uri)` — note `Uri` leaks Android into the event type; desktop needs a URI/path leaf swap here, nowhere else in the state machine.
- Chapter flow: `loadChapter(:665)` (private suspend) → `ChapterLoader` → `ViewerChapters(prev,curr,next)`; `onPageSelected(page, currentPageText, hasExtraPage)(:821)` is the single funnel every viewer must call (updates history, stats, double-page shift state, adjacent-chapter preload). **Desktop shells must preserve this exact call contract or history/stats silently break.**
- OCR block collection: `collectCurrentChapterOcrBlocks(:2902)` merges persistent cache → fallback cache → Mokuro → in-memory `ocrCache` (mutex-guarded), keyed by `(chapterId, ocrSource, pageIndex)`. `loadCurrentChapterOcrSearchPages()` and `exportCurrentChapterMokuro()` sit on top. Pure orchestration — reuse.
- Bookmarks/history/stats: `trackMangaStats(:3086)` caps per-page time at 120 s, requires >500 ms dwell, dedupes via `consumedMangaStatsPages`, writes OCR char counts via `MangaStatsStorage`. `setBrightnessOverlayValue(:1448)` writes straight into `State`.
- Save/share/set-cover paths use `Bitmap/BitmapFactory/RectF/Uri` — these are the only genuinely Android-bound chunks inside an otherwise portable state machine; isolate them behind leaves rather than editing the machine around them.

### 1.3 `ReaderActivity.kt` (2,612 lines — discard shell, harvest behaviour spec)

`BaseActivity` hosting: edge-to-edge + immersive/fullscreen inset logic (`updateViewerInset:2128`, `fullscreen`/`drawUnderCutout` prefs), `MaterialContainerTransform` shared-element entry, volume-key routing (`:1316`, redirected to the OCR popup when active via `DictionaryPreferences.volumeKeyNavigation`), custom brightness (`setCustomBrightnessValue:2326`: −75..−1 = scrim overlay, 1..100 = `window.attributes.screenBrightness`, 0 = system), keep-screen-on & brightness pref subscriptions (`:2206-2230`), color-filter/grayscale/invert overlay, flash-on-page-change wiring (`DisplayRefreshHost.flash():507`), OCR popup lifecycle + region-select, page-actions dialog (save/share/copy/set-cover), stats sheet, Discord RPC `ReaderData`. Compose content is `setComposeContent` at the root; the actual page surface is an `AndroidView` wrapping whichever `Viewer.getView()` the ViewModel installed.

Desktop replacement is a Compose host window that re-implements *this list* — nothing in the file is logic worth salvaging beyond the brightness-range rule and the volume-key-to-popup redirect.

### 1.4 Viewers: what is mechanics vs what is logic

**Pager family** (`viewer/pager/`, 2,513 lines total):

- `Pager` = `DirectionalViewPager` (horizontal or vertical) + `GestureDetectorWithLongTap` tap/long-tap dispatch + crash-guards on touch interception. E-ink mode is done by **reflection**: swaps in a zero-duration `Scroller`, halves touch slop, sets min-velocity 75·density, fling-distance 4·density, and `computeScroll` force-snaps any in-flight scroll (`Pager.kt:53-169`). Desktop: instant page change + lower fling thresholds expressed directly; no reflection needed, no behaviour lost.
- `PagerViewer` (692) owns: adapter installation, `moveToNext/Previous`, **panel navigation** (`tryAdvancePanelForward/Backward:436-463`, gated on `config.panelNavigation && holder.hasPanels()`), navigate-to-pan (`canPanLeft/Right:472-508`), key/motion routing to the current holder honoring `ViewerConfig.volumeKeysEnabled/Inverted`. Direction semantics live in the tiny subclasses (`PagerViewers.kt`): R2L swaps next→`moveLeft`/prev→`moveRight` (and panel direction); Vertical flips the pager's axis. **Salvage these rules; the container is rewritten.**
- `PagerViewerAdapter` (398) computes the visible item list including **double-page ordering**: `shiftedPage` marks a page occupying the second slot because the following page is too wide to pair; `fullPage/isolatedPage` (fields on `ReaderPage`) drive pairing decisions. This ordering algorithm is logic — port it (and its tests, which do not exist yet) ahead of the shell.
- `PagerPageHolder` (1,029) is where bitmap preparation actually happens: `isWideImage` checks, `splitInHalf` (dual-page split, `ImageUtil.splitInHalf` with side margin), `mergeBitmaps` (two pages + center margin on `pageCanvasColor`), rotate-to-fit (±90°), panel detection when `panelNavigation` is on, then OCR remapping per transform (`:780-920`). The transform *choices* are logic (config-driven); the `BufferedSource` plumbing is shell.
- `PagerConfig` (275) is a clean pref→field mapping with change listeners (`imagePropertyChangedListener`, `reloadChapterListener`, `dualPageSplitChangedListener`, `navigationModeChangedListener`). Reuse almost verbatim; its only Android types are `Color`/`@ColorInt` leaves.

**Webtoon family** (`viewer/webtoon/`, 1,952 lines total):

- `WebtoonViewer` (664): owns `WebtoonRecyclerView`, scroll listener, active-page/transition detection, `moveToPage` via `scrollToPositionWithOffset` (`:430`), autoscroll. `WebtoonAdapter` builds the flat item list (`pages + transition items` between chapters) with `DiffUtil`; `WebtoonLayoutManager` widens extra layout space for prefetch.
- `WebtoonConfig` (167, **zero Android imports**): side padding (0–25), scroll distance percent (25–100, default 75), scale type, crop-borders, disable-zoom-out, dual-page split/merge preferences. Reuse verbatim.
- `WebtoonPageHolder` (546) does the webtoon-specific bitmap work: `splitAndMerge` for wide pages in continuous-vertical, seam handling between strips, long-strip decode policy.
- `WebtoonRecyclerView` (398): fling behaviour, scroll-distance-per-gesture, tap handling delegated to `WebtoonFrame`. All mechanics — rewrite.

**Image views** (`ReaderPageImageView` 1,145 + `OcrSubsamplingImageView` 745 + `WebtoonSubsamplingImageView` 20):

- `ReaderPageImageView` extends `FrameLayout`; chooses per page: animated → `PhotoView`, still → `SubsamplingScaleImageView` (or `OcrSubsamplingImageView` when OCR is on, or `WebtoonSubsamplingImageView` in webtoon mode), loaded via Coil3 with `cropBorders`/`customDecoder` requests. Owns double-tap zoom, landscape zoom-to-fit, pan clamping (replicates SSIV `PAN_LIMIT_INSIDE` math at `:294`), and the whole OCR overlay state surface (enabled/outline/box-scale/opacity fields, `ocrBlocks`, `activeOcrBlock`, layout caches, lookup/selection callbacks `:90-178`).
- `OcrSubsamplingImageView` draws OCR boxes/text on SSIV canvas, hit-tests taps/long-presses into lookup or selection-panel callbacks, compensates for RecyclerView parent scaling in webtoon mode (`:560`). **The draw geometry and hit-test rules are the salvageable asset; SSIV canvas/gesture plumbing is not.**
- Desktop image surface needs: tiled/big-image decoding (the reason SSIV exists), pinch/double-tap zoom with pan limits, animated (GIF/WebP) handling, and an OCR overlay drawn in the same coordinate space. This is the single largest manga shell item after the containers.

**OCR coordinate mapping** (`OcrCoordinateMapper.kt`, 540 lines, only Android import is `RectF`) — the model citizen of this codebase:

- `regionToSource` (invert display transform, clip margins/other pages), `regionBeforeRotation`, `blocksFromRegion`, `replaceRegion` (region-OCR splice keeping unaffected lines).
- `mapToSplit` (wide page → kept half, rescale ×2), `mapToMerged` (two pages → merged-canvas space with center margin, LTR-aware), `mapToCropped` + `remapToCrop` (border-crop remap; webtoon preserves overflow, view clips), `mapToSplitAndMerge`, `mapToRotated` (±90° transpose), `mapWithCenterMargin`, `remapSeamAugmented`, `blocksAcrossSeam`.
- `detectCropRect` delegates to native `ImageDecoder` (C++ `borders.cpp` via Coil/custom decoder) and returns a normalized rect — **crop detection is native, not Kotlin**; desktop reuses the same decoder module and this mapper unchanged.
- Action: replace `RectF` with a desktop rect type (or a 30-line shim) and reuse every function verbatim. It has **no unit test** — write characterization tests from the KDoc examples before relying on it (see §4).

`OcrLookupPopup.kt` (1,629 lines, 72 Compose imports) is a Compose dictionary popup hosted in an Android `PopupWindow`, with e-ink chrome variants (no ripple/shadow/radius in e-ink, `:1154-1384`), window-metrics anchoring (`:607-615`), and a volume-key entry-navigator registration (`:183`). Its content (tabs, lookup, sentence) is Compose and portable; only the window hosting/anchoring is Android. Same pattern as the novel popup host.

### 1.5 Loaders (`viewer/../loader/`, 948 lines total)

- `ChapterLoader` (164) selects a `PageLoader` by source kind × downloaded × merged (`MergedSource` SY path), stamps `ReaderPage.chapter`, resolves `requestedPage` from `last_page_read` (unless already read + preserve-position off). One `Context` import (string resources) — leaf swap only.
- `HttpPageLoader` (265, **zero Android imports**): `PriorityBlockingQueue<PriorityPage>` drained by `readerThreads` (default 2) IO workers; page image URL resolution → cache check → download → `page.stream`, page-list caching on `recycle()`, preload of `preloadSize` (default 10) following pages, EXH instant-retry/boost. **Reuse verbatim** — concurrency logic is the asset; nothing Android touched.
- `Download/Directory/Archive/Epub/PdfPageLoader` (76/29/110/31/28): thin `PageLoader` adapters over file/archive readers (`mihon.core.archive.*Reader(context)` — the `Context` there is the one leaf to swap for a `Path`).
- `PageLoader` base (46) defines `getPages/loadPage/retryPage/recycle/isLocal`.

### 1.6 Compose presentation (`eu/kanade/presentation/reader/`, 21 files, 3,926 lines)

All Compose (6–43 compose imports each); the only Android surface is `androidx.activity.compose.BackHandler`, icons, `LocalContext`/`LocalActivity` leaves. Reuse verbatim on Compose Multiplatform with the platform-leaf swaps the strategy already plans.

| Lines | File | Notes |
|---:|---|---|
| 308 | `appbars/ReaderAppBars.kt` | Animated visibility chrome container |
| 225 | `appbars/ReaderTopBar.kt` | Title, bookmark, menu/share actions |
| 213 | `appbars/ReaderBottomBar.kt` | Chapter nav, seekbar, bottom buttons (`ReaderBottomButton` set) |
| 265 | `appbars/ExhUtils.kt` | EXH extra bar items |
| 374 | `ChapterTransition.kt` | Prev/next chapter cards shown at boundaries |
| 137 | `ChapterListDialog.kt` | Lazy chapter list |
| 355 | `components/ChapterNavigator.kt` | Draggable chapter seekbar (drag interaction state) |
| 91 | `components/ModeSelectionDialog.kt` | Reading-mode picker |
| 89 | `ReadingModeSelectDialog.kt`, 99 `OrientationSelectDialog.kt` | Grid pickers bound to the enums in §3 |
| 249 | `ReaderPageActionsDialog.kt` | Save/share/copy/set-cover actions |
| 60 | `ReaderPageIndicator.kt` | “3 / 40” label (+ double-page text variant) |
| 49 | `ReaderContentOverlay.kt` | Brightness scrim (<0) + color-filter rect with `BlendMode` — pure Compose, reuse |
| 103 | `DisplayRefreshHost.kt` | E-ink flash overlay (§3) — reuse, incl. `flash()/flashOnScroll()` gating |
| 104 | `OcrRegionSelector.kt` | Drag-rectangle region OCR over `Canvas` + `RectF` leaf |
| 213 | `OcrSearchDialog.kt` | OCR text search across chapter |
| 132 | `settings/ColorFilterPage.kt` | Brightness/filter/grayscale/invert controls |
| 185 | `settings/GeneralSettingsPage.kt` | Zoom/scale/theme/crop toggles |
| 71 | `settings/ReaderSettingsDialog.kt` | Pager-hosted settings (uses `HorizontalPager`) |
| 369 | `settings/ReadingModePage.kt` | Per-mode settings sections (paged/webtoon) |
| 221 | `stats/MangaStatsSheet.kt` | Reading-stats sheet |

---

## 2. Novel reader

`app/src/main/java/chimahon/novel/ui/reader/` — 16 files, 9,017 lines. Plus the engine's Kotlin face outside the tree: `chimahon/nativeepub/NativeEpub.kt` (80 lines) and `LongPressGate.kt` (109).

### 2.1 The “native-only” invariant

`ReaderScreen.kt:339-342` (verbatim):

```kotlin
// The novel reader is native-only: text chapters render
// through NativeReaderView (paginated or continuous);
// image-only chapters show their page image. There is no
// WebView fallback anymore.
```

Consequences a porter must internalise:

- There is **no second engine to port and no fallback path to preserve**. Text chapter = `NativeReaderView` → NativeEpub bitmap; image-only chapter = `NativeImageChapterView` → Coil/SSIV image.
- The old WebView behaviour survives only as *parity comments and constants* inside `NativeReaderView` (padding percentages `:556`, base-CSS translation `:666`, fling rules `:2137`, progress fraction `:1361`). Treat those comments as the spec.
- `ReaderScreen` chooses the branch on `viewModel.isCurrentChapterImageOnly` (`:343`) and threads identical chapter-edge/tap callbacks into both branches — desktop must keep that symmetry or tap zones/flings will differ per chapter type.

### 2.2 `NativeEpub` JNI surface and every call-site area

`app/src/main/java/chimahon/nativeepub/NativeEpub.kt` — `object NativeEpub`, `System.loadLibrary("dictionary_core")`, 24 `@JvmStatic external` methods. Two book shapes: ZIP-backed `openBook(path)` and virtual/extracted `openExternal(baseDir,title,author,contentDirectory,spineHrefs)` + per-chapter `setChapterOverride(handle,spine,xhtml)`.

59 `NativeEpub.` call sites in Kotlin, all in two files. Complete inventory by area:

**Book lifecycle**

| Call | Sites |
|---|---|
| `openBook` | `ReaderViewModel.kt:377` (search handle), `NativeReaderView.kt:374` (session open, ZIP path) |
| `openExternal` | `ReaderViewModel.kt:379`, `NativeReaderView.kt:376` (fallback when `document.zipPath` blank; args: extracted/base dir, title, author, content dir, spine hrefs) |
| `setChapterOverride` | `NativeReaderView.kt:542` (virtual books: push loader XHTML before layout) |
| `closeBook` | `ReaderViewModel.kt:408` (search handle cleanup), `NativeReaderView.kt:426` |
| `search` | `ReaderViewModel.kt:393` (JSON result, limit 100) |
| `textAround` | **declared, no Kotlin call site found** — dead surface or reserved; do not port a caller for it |

**Document lifecycle & pagination**

| Call | Sites |
|---|---|
| `openDocument(book,spine,w,h,fontPath,fontScale,lineHeight,textColor,bgColor,verticalOverride,hideFurigana,sanitizedSheets,baseCss)` | `NativeReaderView.kt:577` (the one layout entry point; `fontScale = fontSize/16 × density`, `verticalOverride` = `"vertical-rl"`/`"horizontal-tb"` `:589`) |
| `closeDocument` | `NativeReaderView.kt:405, 612` (superseded-layout token guard) |
| `pageCount` | `:620` |
| `pageAnchor(doc,page)` (page → source offset) | `:629, 646, 965, 973, 980-981, 1042, 1255-1256, 1261, 1369-1370` (progress fraction, scroll-current/fraction capture, highlight lookup) |
| `pageForSource(doc,sourceOffset)` (offset → page) | `:476, 627, 632, 647, 1925` (mode switch restore, relayout restore, cold progress restore, pending jump, highlight jump) |
| `pageForId(doc,id)` | `:1288` (fragment/id jump) |
| `isVertical` | `:619` (session caches as `vertical`; drives scroll-axis choice) |
| `isVerticalRtl` | `:780, 812, 891, 1185, 1784` (slot ordering, handle geometry in vertical-rl) |

**Rendering**

| Call | Sites |
|---|---|
| `renderPageInto(doc,page,directByteBuffer)` | `:1093` (continuous slot render), `:1451` (paged render). Zero-copy: caller owns a `w×h×4` direct buffer, copies into a `Bitmap`. Desktop equivalent: same buffer → host bitmap/texture upload. |

**Hit testing (point → semantic)**

| Call | Sites |
|---|---|
| `wordAt(doc,page,x,y,mode)` | `:1558` (tap lookup, mode 1 = forward phrase), `:1579, 1609` (selection start/extend, mode 0 = single word), `:1815` (paged tap). Returns packed `Long`; −1/0-off-glyph = no hit (strict-hit, never nearest-glyph) |
| `caretAt(doc,page,x,y)` | `:1653, 1678` (continuous handle drag), `:1827, 1850` (paged handle drag) — UTF-16 caret offset |
| `linkAt(doc,page,x,y)` | `:1155, 1509` → `onInternalLinkClicked` → `viewModel.jumpToUrl` |
| `imageAt(doc,page,x,y)` | `:1146, 1500` → `onImageTapped` → `NovelImageViewer` |

**Selection**

| Call | Sites |
|---|---|
| `selectionLookup(doc,page,begin,end)` | `:1702, 1875` — one-pass JSON `{word,sentence,rects}` for tap lookup |
| `selectionRects(doc,page,begin,end)` | `:1753, 1966, 2030, 2044` — highlight rendering + drag rects (flat `FloatArray`) |
| `selectionEndpoints(doc,page,begin,end)` | `:1780` — handle tip positions (x0,y0,w0,h0,x1,y1,w1,h1) |
| `selectionTrim(doc,page,begin,end,startOffset,charCount)` | `:1996, 2016` — trimmed subrange → source bytes, used to (re)anchor the fixed drag edge |

All selection state in Kotlin is just `(selBegin, selEnd)` source offsets + an anchor word range for drag expansion (`NativeReaderView.kt:257-265`); every geometric question is answered by the engine. **Preserve the packed-Long and FloatArray conventions exactly** — they are the JNI contract, and the C++ side is reused as-is.

### 2.3 `NativeReaderView.kt` (2,459 lines) — structure

Three layers, only the third is a true shell rewrite:

1. **Composable** `NativeReaderView(...)` (`:63-204`): `AndroidView` host, `remember { NativeReaderSession }`, IO-thread `session.open(viewModel)`, disposal close, and the `ReaderBridge` command drain (`LaunchedEffect(bridge)` loop consuming `LoadChapter/LoadChapterHtml/JumpToFragment/ClearSelection/Paginate/HighlightSelection/…` by identity — never deduped by value, `:108-140`). Callbacks out: `onTextSelected(word,sentence,x,y,w,h)`, `onSelectionActionsRequested`, `onSentenceReady`, `onInternalLinkClicked`, `onSelectionRectsReceived`, `onPageTurned`, `onScrollMoved`, `onImageTapped`, `onProgressChanged`.
2. **`NativeReaderSession`** (`:208-~2100`): private class holding `bookHandle/documentHandle` (Longs) behind a single `lock`, a dedicated single-thread `NativeReaderScroll` executor, viewport/font/margin geometry, selection state, and the continuous-mode slot window. Key methods: `open(:365)`, `updateSettings(:431)` (captures position by source offset *before* any relayout, debounces appearance relayouts 120 ms via `pendingLayoutToken`), `switchScrollSurface(:467)`, `loadChapterIfNeeded(:502)` (override push `:542`, then layout), `layoutChapter(:549)` (padding math `:560-569`, `openDocument`, restore-by-offset `:625-652`, install on main with token guard).
3. **Views**: `NativePageView` (`:~2050-2425`, paged bitmap + selection handles + 160 ms slide transition) and `NativeReaderContainer` (`:2434-2459`, a `FrameLayout` holding all three surfaces — paged view, vertical `ScrollView`, horizontal `ScrollView` — mounted simultaneously so mode switches only toggle visibility).

**Paginated vs continuous** (the core desktop design decision):

- *Paginated*: single `NativePageView` showing one page bitmap, centred, with slide transition on turn. Flings on the reading axis turn pages (≥ `swipeThresholdPx` default 96 px, ≥400 px/s, `NativePageView:2139-2164`); taps route through tap zones.
- *Continuous*: fixed-size page slots in a `ScrollView` (horizontal text, vertical axis) or `HorizontalScrollView` (vertical writing, horizontal axis), windowed ±2 pages materialized (`:773` comment: “ported from the standalone reader's ScrollPageWindow”), rendered off-main into slots, edge swipes turn chapters. Position tracked as `ScrollPos(offset, intraFraction)` (`:287`) so relayouts/mode switches restore by source offset, never by page index.
- Switching (`switchScrollSurface:467`): capture `ScrollPos` from the outgoing surface, `pageForSource` into the new doc, rebuild slots or show single page. **This offset-based restore is the load-bearing invariant of the whole novel reader.**

### 2.4 `NativeScrollPageView.kt` (340 lines) and `NativePageView`

`NativeScrollPageView` is a plain `View` wrapping one rendered page `Bitmap`: `onMeasure` preserves aspect (`:134-138` width→height), `onDraw` draws bitmap + stored-highlight rects + selection rects (rounded, corner = 22% of min dimension capped at 6·density) + teardrop handles (`:140-196`). Input: `GestureDetector` single-tap → `mapPoint` (view→bitmap scale, `:128-132`); `LongPressGate` (650 ms) → selection start via callbacks; handle drags and selection extension call `requestDisallowInterceptTouchEvent(true)` *at selection start* because the parent scroll view intercepts before `ACTION_MOVE` (`:74-97`). `HighlightRect(rect,color)` is a top-level data class shared with the paged view.

`NativePageView` (inside `NativeReaderView.kt:2050+`) duplicates the handle/selection drawing but adds: centred bitmap with `offsetX/offsetY` letterboxing, old/new bitmap cross-slide animation (`setBitmap(animate,forward)`, 160 ms `DecelerateInterpolator`), fling-to-turn on the reading axis only. The two views' handle geometry (`handleBodyCentre`, `handleAt`) is copy-pasted logic with different vertical checks (`isVerticalText()` inferred from handle delta in scroll view `:162`, explicit `verticalWriting` flag in paged view `:2302`) — on desktop, implement once, parameterised.

`LongPressGate` (`chimahon/nativeepub/LongPressGate.kt`, 109 lines): firm 650 ms long-press (vs Android default 400 ms), touch-slop cancellation, ambiguous-gesture classifier doubling (×2 timeout/slop when `CLASSIFICATION_AMBIGUOUS_GESTURE`), pointer-count cancellation. Its *state machine* is portable to any pointer-input system; its `Handler`/`MotionEvent` plumbing is not.

### 2.5 Native engine (`chimahon/src/main/cpp/`)

Engine sources (`native_epub/src/`, 4,759 lines excl. stb):

| Lines | File | Role |
|---:|---|---|
| 618+122 | `epub.cpp/.hpp` | EPUB package (ZIP+OPF), `ExternalBook` for virtual books |
| 1,420+54 | `layout.cpp/.hpp` | Shaped layout, pagination, orphans/widows |
| 1,071+66 | `style.cpp/.hpp` | CSS cascade (attribute/structural selectors, `:lang`, link pseudo-classes, `@font-face`, `@import`; no sibling combinators/pseudo-elements) |
| 366 | `fragment.cpp` | Fragment/line breaking |
| 361+67 | `font_engine.cpp/.hpp` | HarfBuzz shaping (`hb_face_create`+`hb_font_create`, no hb-ft) + FreeType raster |
| 200 | `geometry.hpp` | Rect/point geometry shared with selection maths |
| 183+29 | `render.cpp/.hpp` | Software canvas |
| 111+22 | `xhtml.cpp/.hpp` | XHTML tokenizer |
| 49+20 | `image.cpp/.hpp` | Image decode (stb_image) |

Build integration (`chimahon/src/main/cpp/CMakeLists.txt`): sources join the shared `dictionary_core` library alongside the dictionary renderer so HarfBuzz/FreeType/zlib (`zlibstatic`) are built **once**; `DC_PORTABLE_RENDERER=ON`, `DC_BUILD_BENCHMARK=OFF`. Android-only links are `android`, `jnigraphics`, `dl`, `log` on `dictionary_core` — the EPUB sources themselves have no Android dependency beyond JNI signatures in `native_epub_jni.cpp` (1,274 lines, 23 `Java_chimahon_nativeepub_NativeEpub_*` exports). The standalone provenance (`native_epub/README.md`): vendored from `F:\sohil\native reader\native-epub`; this is already a *standalone* engine that was embedded, which is precisely why it recompiles for desktop with only JNI/glue changes.

Desktop options, in least-work order: (a) JVM host — keep `NativeEpub.kt` byte-identical, compile `dictionary_core` for the desktop OS/arch, load via `System.loadLibrary`; (b) Kotlin/Native — wrap the same C++ behind a cinterop shim exposing the identical 24-function signature, `NativeEpub.kt` becomes the shim's Kotlin face with the object declaration preserved. Either way the engine `.cpp` files are untouched. Note constraint 1 (no JRE on user PCs) pushes toward (b) or GraalVM native-image; the strategy doc leaves this open — the reader code does not care which, provided the 24 signatures and packed-return conventions survive.

### 2.6 `ReaderScreen.kt` (755 lines), `NovelReaderActivity.kt` (316), `ReaderViewModel.kt` (1,717)

**`ReaderScreen`** (Compose): `produceState`-style load (`Loading/Error/Ready`), `BoxWithConstraints` viewport (the native view sizes itself from the viewport; the old fixed-height WebView hack is gone, `:295`), keep-screen-on `DisposableEffect`, lifecycle flush (`ON_PAUSE→onAppBackgrounded`, `ON_RESUME→onAppForegrounded`), popup-active → `ClearSelection` command, e-ink overlay host (`:407-420`), top HUD, selection action bar (Highlight/Copy/Clear, `:474+`), sheets (appearance, chapter list, highlights, search, statistics). The `Ready` branch is the native-only switch quoted in §2.1.

**`NovelReaderActivity`** (`ComponentActivity`, open class for `ChimaReaderActivity` subclassing): extras `EXTRA_BOOK_DIR/NOVEL_ID/CHAPTER_INDEX`, book-metadata resolution (row → folder lookup → sidecar, `:201-220`), edge-to-edge + cutout mode, keyboard map — volume ↑/↓ = prev/next paginate (overridable `handleVolumeKey`), DPAD/page keys = paginate, Ctrl+DPAD←/→ and `N`/`P` = chapter edges, `MENU` = HUD toggle, all suppressed while the dictionary popup is active (`isPopupActive`). Protected hooks are the porting seam: `PopupOverlay()`, `AdditionalAppearanceSettings()`, `onLookupRequested/onSentenceReady/onDismissPopupRequested`, `recognizeImage/onImageOcrLookupRequested` (image-OCR lookup from illustration taps), `getSelectionRectsCallback()`, `getSettingsNamespace()`. Desktop host implements these hooks; nothing else in the file is reader logic.

**`ReaderViewModel`** (novel, 1,717 lines, only 8 android/androidx imports — mostly salvageable):

- File-private seams at top: `ReaderCommand` sealed interface (15 commands, `:58-74` — the bridge protocol), snapshot `ReaderSettings` data class (19 fields, `:76-95`), `EinkRefreshColor`, `ReaderBridge` (`:105-143`: Compose-state holder + `pendingCommands` list + `MutableSharedFlow` wakeup replacing a 33 ms poll loop), `ReaderLoaderViewModel` (`:147-220`: `loadVirtualBook` from DB chapter rows for source novels vs `BookStorage.loadEpub` for local files, identity = explicit novel id → URL+source → null).
- `ReaderViewModel` itself: Compose-state fields mirroring every `NovelReaderSettings` key; chapter navigation with transition gating (`onChapterEdge:1168 → confirmTransition/dismissTransition`, skipped entirely for local books — `isLocalBook`, `:249-255`); bookmark/progress persistence (`saveBookmark:917`, `persistBookmark:1571` — progress is a Double fraction *written* but restored via source offset in the view, see §2.3); prefetch (`prefetchAround:1420`, chapter cache size from settings); search (`searchInBook:353` → dedicated `searchBookHandle` opened via `openBook/openExternal`, JSON hits, `jumpToSearchHit:414` → `pendingJump` in the session); highlights CRUD (`add/delete/jumpToHighlight:1504-1560`, persisted as spine+begin+end+text+color); statistics tracker (togglable, autostart modes, `persistStatsToDb`); TTU sync hooks (`syncAfterForeground`, `flushSyncExport`).
- Settings writers are one-liners delegating to `NovelReaderSettings` (`updateFontSize`, `updateContinuousMode`, `updateTapZonePercent`, e-ink writers… `:760-800`). Desktop: keep the ViewModel, swap `Context`→desktop file/store leaf and `Injekt.get<…Repository>()`→host DI. The `runBlocking` in `ReaderLoaderViewModel.loadVirtualBook` is a documented wart, not a behaviour.

### 2.7 `NovelReaderSettings` (`chimahon/novel/data/NovelReaderSettings.kt`, 561 lines)

DataStore-backed (`preferencesDataStore("novel_reader_settings")`), optionally namespaced per profile (`"${namespace}_$name"`, except per-novel keys which are namespace-free on purpose). All keys, with defaults — **this table is the desktop settings contract; copy it exactly**:

| Key (`PreferencesKeys`) | Type | Default | Reader effect |
|---|---|---|---|
| `theme` | String enum | `SYSTEM` | SYSTEM/LIGHT/DARK/SEPIA/CUSTOM/PURE_BLACK |
| `system_light_sepia` | Boolean | false | Sepia under system-light |
| `custom_background_color` / `custom_text_color` | Int ARGB | `0xFFF2E2C9` / black | Custom theme colours → `openDocument(textColor,bgColor)` |
| `custom_themes` | String (`name~bg,fg\|…`, max 24) | — | Named custom themes |
| `vertical_writing` (+ per-novel `vertical_writing_novel_<key>`, nullable) | Boolean | true | `"vertical-rl"` vs `"horizontal-tb"` override; per-novel overrides global |
| `selected_font` | String | `"System"` | Font resolution → `fontPath` |
| `font_size` | Double (safe-int tolerant) | 18.0 | `fontScale = size/16 × density` |
| `reader_hide_furigana` | Boolean | false | `hideFurigana` JNI arg |
| `continuous_mode` | Boolean | false | Paginated vs scroll window (§2.3) |
| `chapter_swipe_distance` | Int px | 96 | Fling floor in both novel views |
| `chapter_tap_zones` | Int % | 20 | Tap-zone width % |
| `chapter_cache_size_mb` | Int | 100 (clamped 10–1000 on write) | Chapter HTML cache budget |
| `horizontal_padding` / `vertical_padding` | Double % | 10 / 10 | Percent-of-viewport content box (`NativeReaderView:560-569`) |
| `avoid_page_break` | Boolean | true | Orphans/widows respect in layout |
| `justify_text` | Boolean | false | Justification |
| `layout_advanced` | Boolean | false | Gates character/paragraph spacing in engines |
| `line_height` | Double | 1.6 | JNI `lineHeight` arg (WebView parity 1.65 fallback lives in `buildNativeBaseCss`) |
| `character_spacing` / `paragraph_spacing` | Double | 0 / 0 | Advanced-mode only |
| `statistics_autostart_mode` | String enum | OFF | OFF/ON/PAGETURN tracker autostart |
| `popup_width/height` | Int dp | 300/200 | Dictionary popup size |
| `popup_swipe_to_dismiss` / `popup_swipe_threshold` | Boolean/Int | true/50 | Popup dismiss gesture |
| `max_results` | Int | 10 | Lookup result cap |
| `keep_screen_on` | Boolean | false | `view.keepScreenOn` in ReaderScreen |
| `eink_refresh_on_page_turn` / `_on_scroll`, `eink_refresh_duration_millis` (100), `eink_refresh_delay_millis` (0), `eink_refresh_page_interval` (1), `eink_refresh_color` (`BLACK`) | mixed | as listed | `EinkRefreshHost` flash (§3) |

Note the `getSafeDouble/getSafeInt` tolerance (`:89-105`): keys previously stored with the wrong numeric type read back coerced. Desktop store should preserve this or migrate values.

### 2.8 Remaining novel files

| Lines | File | Role / verdict |
|---:|---|---|
| 1,167 | `AppearanceSheet.kt` | Compose appearance settings (theme/font/size/spacing/e-ink/stats). Reuse Compose; font-file picking (`ActivityResultContracts.OpenDocument`) is a leaf swap. Contains the font-URI → file resolution the session's `resolveFontPath()` depends on |
| 678 | `NovelImageViewer.kt` | Full-screen illustration viewer (tap → OCR lookup, save, zoom). Compose + Coil; salvage callbacks, rewrite zoom shell. The OCR-from-image path (`recognizeImage`) hangs off `NovelReaderActivity` hooks |
| 346 | `NovelChapterTransition.kt` | Between-chapter transition overlay (tap zones disabled mid-load, `:81`). Compose; reuse with leaf swaps |
| 271 | `NativeImageChapterView.kt` | Image-only chapter: Coil→Bitmap→SSIV, tap zones (top/bottom 64 dp = HUD, sides = chapter, vertical-aware `:82-104`), fling (velocity ≥400, axis-aware `:168-192`), no OCR overlay (illustration OCR lives in text chapters). Shell rewrite; tap/fling rules verbatim |
| 340 | `NativeScrollPageView.kt` | §2.4 |
| 193 | `ReaderStatisticsTracker.kt` | Pure-ish Compose-state tracker (3 android imports) — reuse |
| 176 | `StatisticsSheet.kt` | Compose sheet — reuse |
| 155 | `ReaderResourceSanitizer.kt` | **Zero Android imports.** Strips/normalises EPUB publisher CSS/HTML before the native engine (KADOKAWA header rules etc., `:111`). Reuse verbatim; has a unit test |
| 141 | `ChapterListSheet.kt` | Compose chapter list — reuse |
| 121 | `HighlightsSheet.kt` | Compose list w/ jump+delete — reuse |
| 93 | `SearchSheet.kt` | Compose search UI over `searchInBook` JSON hits — reuse |
| 89 | `EinkRefreshHost.kt` | E-ink flash overlay, mirror of manga `DisplayRefreshHost` (§3) — reuse |

---

## 3. Behaviour inventory — where each behaviour lives

A porter must preserve every row. “Lives in” = the file/class that *decides* the behaviour (not merely renders it).

### 3.1 Manga

| Behaviour | Lives in | Notes for desktop |
|---|---|---|
| Reading modes: L2R / R2L / Vertical pager, Webtoon, Continuous-vertical | `setting/ReadingMode.kt` (enum flags 1/2/3/4/5, `MASK=0x7`, `fromPreference`, `toViewer`); default R2L (`ReaderPreferences.defaultReadingMode`) | `toViewer()` factory constructs Android viewers — replace with desktop viewer construction; enum + flags + `isPagerType` reuse |
| Per-manga reading mode override | `ReaderViewModel` + `domain.manga.model.readingMode`; `ReaderOcrSource` shows the per-manga pref-key pattern (`reader_ocr_source_<mangaId>`) | Preserve resolution order: per-manga → global default |
| Pager direction (R2L next=left, panel direction) | `viewer/pager/PagerViewers.kt` (`R2LPagerViewer.moveToNext/Previous`) | Tiny, salvage verbatim |
| Tap zones (5 layouts + disabled, inversion, smaller-tap-zone) | `viewer/ViewerNavigation.kt` (`getAction`, menu strip top 5%), `viewer/navigation/*.kt`, `PagerConfig.updateNavigation (:242)`, `ReaderPreferences.tapZones/navigationMode*/pagerNavInverted/smallerTapZone` | Geometry is `RectF` fractions — reuse; `ReaderNavigationOverlayView` (113 lines) draws them for the settings preview, discard/redraw in Compose |
| Tap action dispatch (prev/next/menu/long-tap) | `Pager.tapListener/longTapListener` + `GestureDetectorWithLongTap`; `WebtoonFrame`; `Viewer.handleKeyEvent/MotionEvent` | Desktop: pointer-input equivalents, same region→action map |
| Dual-page: split wide page in half | `PagerPageHolder.splitInHalf (:689)`, `ImageUtil.splitInHalf/isWideImage`, `PagerConfig.dualPageSplit/dualPageInvert` | Bitmap op is in `core/common` (`ImageUtil`) — reuse; holder plumbing rewritten |
| Dual-page: merged two-page spread (+ centre margin) | `PagerPageHolder (:626 mergeBitmaps)`, `PagerConfig.doublePages/autoDoublePages/invertDoublePages/centerMarginType` (PageLayout SINGLE=0/DOUBLE=1/AUTOMATIC=2), `PagerViewerAdapter` ordering (`shiftedPage/fullPage/isolatedPage`) | Ordering algorithm is the asset — port + test first |
| Dual-page: rotate wide page to fit (landscape) | `PagerPageHolder (:526-551)`, `dualPageRotateToFit(+Invert)` prefs | Reuse transform choice logic |
| Panel-by-panel navigation | `PagerViewer.tryAdvancePanel* (:436-463)`, `PagerPageHolder` panel detection (`:283,326`), `navigateToPan` | Detection (in `ImageUtil.Panel`) reuse; advance rules reuse |
| Webtoon: continuous scroll vs paged-by-strip | `WebtoonViewer.isContinuous`, `ReadingMode.CONTINUOUS_VERTICAL → WebtoonViewer(isContinuous=false)`, `continuousVerticalTappingByPage` pref | Note inverted naming: continuous-vertical mode sets `isContinuous=false` (page-snap tapping) |
| Webtoon: side padding, scroll distance, long-strip scale | `WebtoonConfig` + prefs (`webtoon_side_padding` 0–25, `webtoon_scroll_distance_percent` 25–100 default 75, `WebtoonScaleType` FIT/4:3/3:2/16:9/20:9 ratios) | Pure — reuse verbatim |
| Chapter transitions (prev/next cards at boundaries) | `model/ChapterTransition`, `PagerTransitionHolder`, `WebtoonTransitionHolder`, Compose `presentation/reader/ChapterTransition.kt`, `ReaderTransitionView`; `alwaysShowChapterTransition` pref | Shells rewrite; “show transition card instead of auto-turning” rule lives in ViewModels |
| Crop borders (remove white margins) | Native: `ImageDecoder` crop rect (C++ `borders.cpp`) via Coil `cropBorders` request flag; prefs `cropBorders`/`cropBordersWebtoon`/`cropBordersContinuousVertical`; OCR remap `OcrCoordinateMapper.mapToCropped` | Detection is native and already portable — do not reimplement in Kotlin |
| Image scale / zoom start / landscape zoom | `ReaderPreferences.imageScaleType` (0–5 list), `zoomStart`, `landscapeZoom(+Type FIT/DOUBLE)`, `PagerConfig.zoomTypeFromPreference (:213)` (auto = direction-aware), `ReaderPageImageView` zoom impl | Rules reuse; zoom gesture shell rewritten |
| Double-tap zoom enable/disable per mode | `webtoonDoubleTapZoomEnabled`, `pagedDoubleTapZoomEnabled`, `webtoonPinchToZoomEnabled`, `pagedDisableZoomIn`, `webtoonDisableZoomOut` prefs → `PagerConfig`/`WebtoonConfig` |  |
| Brightness (custom) | `ReaderActivity.setCustomBrightnessValue (:2326)`: −75..−1 scrim (`ReaderContentOverlay`), 1..100 window brightness, 0 system; `ReaderViewModel.State.brightnessOverlayValue`; prefs `customBrightness(Value)` | Desktop: scrim trivial; window-brightness → host window API or drop <0-only fidelity, document deviation |
| Color filter / grayscale / invert | `ReaderContentOverlay` (BlendMode rect: SrcOver/Modulate/Screen/Overlay/Lighten/Darken — Overlay+ gated on API P), prefs `colorFilter(Value/Mode)`, `grayscale`, `invertedColors`; `settings/ColorFilterPage.kt` | Pure Compose — reuse; desktop blend modes available, API-P gate disappears |
| Volume keys | `ReaderPreferences.readWithVolumeKeys(Inverted)` → `ViewerConfig.volumeKeysEnabled/Inverted` → `Viewer.handleKeyEvent`; OCR popup redirect `ReaderActivity:1316` | Desktop: map volume/page keys through the same enabled/inverted flags |
| E-ink: instant swipe | `ReaderPreferences.eInkMode` (`pref_reader_eink_swipe`) → `Pager.applyEInkMode` (reflection scroller/thresholds, §1.4), `ViewerConfig.eInkMode` | Desktop: zero-duration turns + reduced fling floor, no reflection |
| E-ink: flash on page change/scroll | `DisplayRefreshHost` (`presentation/reader/`, flash BLACK/WHITE/WHITE_BLACK, duration/delay/interval prefs `pref_reader_flash_*`), called from `ReaderActivity:507,2001` | Pure Compose — reuse verbatim |
| Fullscreen / cutout / keep-screen-on | `ReaderPreferences.fullscreen/drawUnderCutout/keepScreenOn`, `ReaderActivity.updateViewerInset (:2128)` | Desktop equivalents: frameless/immersive window, wake-lock leaf |
| Long-press page actions | `readWithLongTap` pref; `Pager.longTapListener`, `GestureDetectorWithLongTap` (long-tap confirmed after timeout+slop) → `Dialog.PageActions` | Preserve “long-tap only fires if still down & unmoved” semantics |
| Autoscroll (webtoon) | `eh_util_autoscroll_interval`, `smoothAutoScroll`, `ViewerChapters`/WebtoonViewer autoscroll loop, `Dialog.AutoScrollHelp` | SY/EXH addition; keep interval+^{-smooth} behaviour |
| OCR overlay + tap lookup (manga) | `ReaderPageImageView` OCR state, `OcrSubsamplingImageView` hit-test, `OcrCoordinateMapper` (all transforms), `OcrLookupPopup`, `ReaderOcrSource` (per-manga: AUTOMATIC/persistent/Mokuro), `ocrOutlineVisible/ocrTwoFinger*` prefs | The mapper + block model are the reusable core; drawing/hit-test shell rewritten in the new image view |
| Reading stats (manga) | `ReaderViewModel.trackMangaStats (:3086)`, `stats/MangaStatsSheet.kt` | Dwell>500 ms, cap 120 s/page, OCR char counts — reuse rules |
| Orientation lock | `setting/ReaderOrientation.kt` (Free + locked variants w/ `ActivityInfo`), `Event.SetOrientation` | Desktop: window aspect/rotation hint or no-op with settings UI preserving the enum |

### 3.2 Novel

| Behaviour | Lives in | Notes |
|---|---|---|
| Paginated ⇄ continuous | `NovelReaderSettings.continuousMode` → `ReaderSettings.continuousMode` → `NativeReaderSession.continuous`, `switchScrollSurface (:467)` | Position survives switch via source offset (§2.3) |
| Vertical writing (vertical-rl) vs horizontal | `verticalWriting` prefs (global + per-novel) → `openDocument(verticalOverride)`; engine answers `isVertical`/`isVerticalRtl`; container picks `HorizontalScrollView` vs `ScrollView` (`:825-826`) | **Engine is source of truth for RTL within vertical** — Kotlin never guesses direction from settings alone after layout |
| Tap zones (% of width; sides=chapter/page, top/bottom=HUD) | `chapter_tap_zones` (default 20) → `ReaderSettings.tapZonePercent`; paged: `NativeReaderSession.handleTap`; image chapter: `NativeImageChapterView:82-104` (top/bottom strip fixed 64 dp); ReaderScreen HUD callbacks | Keep % semantics (percent of viewport, not dp — the WebView-parity bug fix at `:556-569` exists because dp made tap zones invisible) |
| Swipe/fling chapter & page turns | `chapter_swipe_distance` (96 px) + 400 px/s velocity floor; paged `NativePageView.onFling:2139`; continuous edge swipes `installScrollEdgeSwipes` + `NativeScrollPageView` swipe threshold 56 dp; image chapter `onFling:168` | Reading-axis only; other axis is pan/zoom/scroll |
| Internal links / images | `linkAt/imageAt` → `jumpToUrl` / `NovelImageViewer` | Engine hit-test, Kotlin routing |
| Text lookup (tap word/phrase) | `wordAt(mode=1)` + `selectionLookup` → `onTextSelected` → host popup (`ChimaReaderActivity`); sentence context via `onSentenceReady` | Strict glyph hit only — nearest-char fallback is a behaviour bug, not a feature |
| Long-press selection + drag handles | `LongPressGate` (650 ms) → `wordAt(mode=0)` anchor → `caretAt` drag → `selectionTrim/Rects/Endpoints`; handles in `NativePageView`/`NativeScrollPageView` | Anchor-word pinning (`anchorBegin/End`) is logic — preserve |
| Highlights (stored) | `ReaderViewModel.add/delete/jumpToHighlight` (spine+begin+end), persisted in novel DB; rendered via `selectionRects` → `HighlightRect` overlays in both views; `HighlightsSheet` | Colour default amber `0xFFFFC107` (alpha pre-applied in paint) |
| Search in book | `ReaderViewModel.searchInBook/searchNative (:353-408)`: separate book handle, `NativeEpub.search` JSON, hits → spine+offset → `pendingJump` | Dedicated handle so search never disturbs the reading document |
| Bookmarks / progress | `saveBookmark/persistBookmark` (fraction Double in DB/TTU sync); restore converts fraction→offset→page against the *new* document (`NativeReaderView:628-640`) | Fraction is storage format only; in-session identity is source offset |
| Chapter transition gating | `ReaderViewModel.onChapterEdge → NovelChapterTransition` overlay; skipped for local books (`isLocalBook`) | Source novels only; local = instant turns |
| E-ink refresh flash | `EinkRefreshHost/EinkRefreshOverlay` (novel mirror of manga flash; `trigger()` interval-gated, `triggerScroll()` immediate), prefs in §2.7, wired in `ReaderScreen:396-420` | Pure Compose — reuse |
| Keep screen on / HUD / system bars | `keep_screen_on` pref → `ReaderScreen:318`; HUD state in `NovelReaderActivity.showHud`, `setSystemBarsVisibility` | Desktop: wake-lock leaf + chrome visibility state |
| Font / furigana / spacing / justify / avoid-break | Prefs (§2.7) → `openDocument` args + `buildNativeBaseCss()/sanitizedSheetsFor()` (`NativeReaderView:666-770`): WebView forced-rules translated to native cascade (inherited font, line-height 1.65 fallback, overflow-wrap, paragraph spacing) | **Desktop must reuse `buildNativeBaseCss` + sanitizer output as the stylesheet input** — this is where WebView-parity actually lives now |
| Statistics tracking | `ReaderStatisticsTracker` + autostart mode pref + `ReaderViewModel` session counting (explored chars from progress deltas `:1487`) | Reuse tracker; char-count derivation depends on progress fractions — preserve |
| Keyboard navigation | `NovelReaderActivity.onKeyUp:85-136` (volume/DPAD/page/N/P/Menu/Ctrl-chapter) → `bridge.paginate` / `onChapterEdge` | Map onto desktop key handling verbatim; suppressed when popup active |

### 3.3 Shared behaviours (both readers)

| Behaviour | Manga home | Novel home |
|---|---|---|
| E-ink flash overlay | `presentation/reader/DisplayRefreshHost.kt` (103) | `chimahon/novel/.../EinkRefreshHost.kt` (89) — near-identical; desktop should implement once, keep both pref sets |
| Chapter transition cards | `presentation/reader/ChapterTransition.kt` (374) | `NovelChapterTransition.kt` (346) |
| Dictionary/OCR popup hosting | `OcrLookupPopup.kt` window + volume-key navigator | Host hooks in `NovelReaderActivity` (`PopupOverlay`, `onLookupRequested`) implemented by `ChimaReaderActivity` |
| Reader stats | `stats/MangaStatsSheet.kt` + VM dwell logic | `StatisticsSheet.kt` + `ReaderStatisticsTracker.kt` |

---

## 4. Existing tests

Reader-adjacent tests are **thin** — 3 directly in the reader trees, 7 more in adjacent OCR/novel suites. Nothing tests a viewer container, `ReaderViewModel` (either), `NativeReaderView` session, or `OcrCoordinateMapper`.

| Test | Lines | Covers |
|---|---:|---|
| `app/src/test/java/eu/kanade/tachiyomi/ui/reader/viewer/PopupLayoutTest.kt` | 99 | `PopupLayout` anchor/clamp geometry (pure) |
| `app/src/test/kotlin/eu/kanade/tachiyomi/ui/reader/setting/ReaderOcrSourceTest.kt` | 43 | Per-manga OCR-source pref key resolution |
| `app/src/test/kotlin/chimahon/novel/ui/reader/ReaderResourceSanitizerTest.kt` | 45 | `ReaderResourceSanitizer` CSS/HTML stripping rules |
| `app/src/test/kotlin/chimahon/novel/reader/BookRepairTest.kt` | 108 | EPUB book repair feeding the reader loader (adjacent) |
| `app/src/test/kotlin/chimahon/novel/BookRootResolutionTest.kt` | 44 | Book folder resolution used by `ReaderLoaderViewModel` (adjacent) |
| `app/src/test/kotlin/eu/kanade/tachiyomi/data/ocr/OcrManagerTest.kt` | 300 | OCR engine/cache orchestration behind the manga overlay |
| `…/ocr/OcrStoreTest.kt` (78), `OcrRetryTest.kt` (39), `OcrEngineTypeTest.kt` (14) | — | OCR persistence/retry/engine selection |
| `app/src/test/kotlin/eu/kanade/tachiyomi/ui/dictionary/CameraOcrTest.kt` | 140 | Camera OCR (adjacent; same hit-test/block model) |

Porting implication: before rewriting any shell, write characterization tests for (1) `OcrCoordinateMapper` transforms, (2) `PagerViewerAdapter` double-page ordering, (3) novel source-offset restore across relayout/mode-switch, (4) tap-zone→action mapping in both readers. These four are pure/stateful logic with zero current coverage and are exactly where a shell rewrite silently drifts. The three existing reader tests should recompile unchanged on desktop (they import no Android types beyond JUnit) — treat them as the canary for the leaf-swap approach.

---

## 5. Least-work desktop plan (per piece)

Ordering matters: engines and pure logic first (verbatim), shells last (rewrite against preserved logic + new characterization tests). Effort assumes Compose Multiplatform desktop host exists (per `strategy.md`); sizes are for one engineer familiar with the codebase, in focused days.

### 5.1 Reuse verbatim (build-file/leaf swaps only)

| Piece | Files | Leaf swaps needed | Effort |
|---|---|---|---|
| Native EPUB C++ engine | `native_epub/src/*` (4,759 lines) | Desktop CMake target; drop `android/log` glue in JNI file only | **M, 3–6 d** (mostly build/CI) |
| Manga loaders | `loader/*` (948) | `Context`→path/string-res leaf in `ChapterLoader`, `archiveReader(context)`→`Path` | S, 1–2 d |
| Manga model + pref enums | `model/*`, `setting/ReaderPreferences.kt`, `ReaderBottomButton`, `ReaderOcrSource` | `Color`/`BlendMode`/`Build` leaves in prefs companion | S, 1 d |
| `OcrCoordinateMapper` + `OcrTextBlock` + `PopupLayout` | 540+261+230 | `RectF` shim type (or desktop rect) — **write its tests first** | S, 1–2 d incl. tests |
| Novel `ReaderResourceSanitizer` | 155 | None (zero Android imports) | XS, hours |
| `WebtoonConfig`, `ViewerConfig`, navigation zone layouts | 167+99+~130 | `RectF` shim | S, 1 d |
| Compose presentation (manga) | `presentation/reader/*` (3,926) | `BackHandler`, icons, `LocalContext` leaves per strategy shim | S–M, 2–4 d |
| Novel sheets (appearance/chapter-list/highlights/search/statistics/image-viewer UI) | ~2,800 of novel tree | File-picker + clipboard leaves | S–M, 2–3 d |
| E-ink flash hosts (both) | 103+89 | None | XS |

### 5.2 Salvage logic, rewrite shell

| Piece | Salvage (keep logic verbatim) | Rewrite (new shell) | Effort |
|---|---|---|---|
| Manga `ReaderViewModel` | State machine, `onPageSelected` funnel, chapter/adjacent loading, OCR block collection, stats dwell rules, dialog/event models | Replace `Application/Bitmap/Uri` in state/events/save-share paths with host leaves; `Viewer` interface → desktop viewer interface | **L, 5–8 d** |
| Manga `ReaderActivity` behaviour | Brightness range rule, volume-key→popup redirect, fullscreen/keep-screen lifecycle, flash triggers | Entire host: Compose window replacing Activity+`AndroidView` | M, 3–5 d (mostly in shell row below) |
| Pager container | `PagerConfig` pref mapping, `PagerViewerAdapter` double-page ordering, `PagerViewers` direction rules, panel/pan advance rules, volume-key routing | `DirectionalViewPager` replacement: Compose pager/scroll surface with instant-turn (e-ink) mode, tap/long-tap input | **L, 6–10 d** |
| Webtoon container | `WebtoonAdapter` item model (pages+transitions, DiffUtil-equivalent), active-page detection, scroll-distance/padding rules, autoscroll | `RecyclerView` replacement: virtualised vertical list with ±prefetch, fling control | **L, 6–10 d** |
| Page bitmap prep | Transform *selection* logic in `PagerPageHolder`/`WebtoonPageHolder` (split/merge/rotate/seam) + `ImageUtil` ops (already in core/common) | Holder lifecycle, `BufferedSource` plumbing → desktop image pipeline | M, 3–5 d (inside container efforts) |
| Image views | Zoom-start/landscape-zoom/pan-limit rules, double-tap policy, OCR draw+hit-test geometry from `ReaderPageImageView`/`OcrSubsamplingImageView` | SSIV/PhotoView replacement: tiled decode, pinch/pan, animated frames, OCR overlay canvas | **L, 6–10 d** |
| `OcrLookupPopup` | Compose content, e-ink chrome rules, anchoring maths (`PopupLayout`) | `PopupWindow` hosting → desktop popup window | M, 4–7 d |
| Novel `ReaderViewModel` + bridge + loader | Entire file logic (commands, bookmark fraction storage, search handle, highlights, stats, TTU hooks) | `Context`/DataStore/`Injekt` repositories → host leaves; `runBlocking` loader wart isolated | M, 3–5 d |
| Novel session (`NativeReaderSession` logic) | Locking/token discipline, 120 ms relayout debounce, offset-based restore, pending-jump queue, override push, base-CSS/sanitizer inputs, selection state machine | Android `View` surfaces → Compose host surfaces (next row) | M, 3–5 d (distinct from display rewrite below) |
| Novel display views | Handle geometry, selection/highlight drawing rules, tap/fling rules, slot-window (±2) policy, transition slide | `NativePageView`/`NativeScrollPageView`/`NativeReaderContainer` → Compose equivalents blitting `renderPageInto` buffers; `LongPressGate` timing state machine re-hosted on desktop pointer input | **L, 6–10 d** |
| `NativeImageChapterView` | Tap-zone/fling axis rules, Coil load policy | SSIV host → desktop image surface (reuse manga image-view work) | S–M, 2–3 d after image view lands |

### 5.3 Rewrite (no salvageable code, only behaviour spec)

| Piece | Why rewrite is unavoidable | Effort |
|---|---|---|
| `ReaderActivity` window/insets/transform shell | Android `Activity`/`WindowManager`/`MaterialContainerTransform` have no desktop counterpart; behaviour harvested in §1.3/§3.1 | Included above |
| `Pager` e-ink reflection | Reflection into `DirectionalViewPager` internals — semantics (instant scroll, halved slop, 75·d velocity, 4·d fling) ported as constants to the new pager | Hours (inside pager effort) |
| `GestureDetectorWithLongTap`, `ReaderButton`, `ReaderProgressIndicator`, `ReaderTransitionView`, `WebtoonFrame/BaseHolder`, `SaveImageNotifier` | Pure Android View/timing plumbing with no logic content | Discard; equivalents fall out of new shells |
| `NovelReaderActivity` key/window shell | `ComponentActivity` + `WindowCompat`; key map (§3.2) re-implemented in host, hooks preserved | S, 1–2 d |

### 5.4 Suggested sequence

1. **Native engine on desktop** (CMake) + `NativeEpub` signature proof with a headless render-page smoke test. De-risks everything novel.
2. **Pure-logic ports with tests**: `OcrCoordinateMapper`, loaders/model/prefs, novel sanitizer + settings contract (§2.7), existing 3 reader tests recompiled as canary.
3. **Novel session salvage** behind a stub display surface; verify offset-restore and selection flows against the real engine headlessly.
4. **Manga `ReaderViewModel` salvage** + `presentation/reader` Compose reuse; stub viewers.
5. **Shells**: novel display views → manga image view → pager → webtoon → popups/hosts. Each shell lands against the characterization tests from step 2/3.

### 5.5 Risks / traps

- **Packed-return conventions** (`wordAt`/`caretAt`/`selectionTrim` Long packing, `selectionRects` FloatArray layout) are undocumented in Kotlin — read `native_epub_jni.cpp` before writing the desktop shim, not after.
- **`ReaderViewModel.onPageSelected` is a single funnel**; a desktop viewer that updates history itself will double-count or skip stats/preload.
- **Novel progress is stored as a fraction but restored as an offset** — “simplifying” to page-number persistence breaks relayouts after font-size changes.
- **Strict-hit text lookup**: points off-glyph must return no-hit. A nearest-character convenience changes dictionary behaviour visibly.
- **Bitmap recycling discipline** in `NativeReaderSession` (old bitmap recycled only after new doc installs; token guards superseded layouts) — the desktop blitter needs the equivalent lifecycle or it will crash/leak under fast theme dragging.
- **SSIV replacement fidelity**: tiled decoding of huge webtoon strips and `PAN_LIMIT_INSIDE` clamping are the two behaviours users will notice first if approximated.
- **`textAround` has no caller** — confirm with the engine owner before dropping it from the desktop JNI surface; it may serve the (non-reader) dictionary/TTU paths.

---

## Appendix: trees not counted above but required by the readers

| Path | Why it matters |
|---|---|
| `app/src/main/java/chimahon/novel/data/NovelReaderSettings.kt` (561) | Novel settings contract (§2.7) |
| `app/src/main/java/chimahon/nativeepub/NativeEpub.kt` (80), `LongPressGate.kt` (109) | JNI face + long-press state machine |
| `chimahon/src/main/cpp/native_epub_jni.cpp` (1,274), `CMakeLists.txt` | JNI exports; `dictionary_core` single-library build |
| `tachiyomi.core.common.util.system.ImageUtil` (core/common) | `splitInHalf/mergeBitmaps/splitAndMerge/isWideImage/addHorizontalCenterMargin`, panel detection — manga bitmap prep depends on it; already multiplatform-leaning core code |
| `tachiyomi.decoder.ImageDecoder` + C++ `borders.cpp` | Border-crop detection behind Coil `cropBorders` and `OcrCoordinateMapper.detectCropRect` |
| `eu/kanade/tachiyomi/ui/dictionary/` (ChimaReaderActivity, OcrSelectionPanel) | Host hooks that realise the novel/manga lookup popups (`NovelReaderActivity.PopupOverlay` etc.) |
