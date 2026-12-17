# Reader hybrid port — design

> **Status update (2026-12-15):** the Compose pager/webtoon shell described in
> L3 below is **superseded**. `apprun/.../desktop/reader/DesktopReaderScreen.kt`
> now drives the real `ReaderViewModel` and hosts the **real**
> `PagerViewer`/`WebtoonViewer`/`ReaderPageImageView`/SSIV hierarchy through a
> desktop `ReaderActivity` leaf; the hierarchy renders into a Skia surface
> that Compose draws on its own canvas (see
> [test-results.md](test-results.md) §36 and [architecture.md](architecture.md)).
> L0–L3 are retained as the original design rationale and behaviour map, not
> as the current rendering plan.

Hybrid = **verbatim logic core + salvaged decision logic + new display shell +
verbatim native engine**, all in one KMP codebase (Android and desktop targets
share `commonMain`; nothing is forked). Chimahon files in `mihon/` are never
edited — copies live in pc-port, hash/diff-audited. Sources:
[reader-deep.md](reader-deep.md), [reader-port-methods.md](reader-port-methods.md).

## Layers

### L1 — Verbatim (byte-identical, `commonMain`)

69/100 reader files compile unchanged for CMP desktop after artifact swaps
(Tier A clean + Tier A* `LocalContext` shim + Tier B symbol-shim-only):

- `ReaderViewModel` (manga 3,247 lines, novel 1,717) — the state machines.
  Single behaviour funnel: `onPageSelected` (manga) / `ReaderCommand` bridge +
  `ScrollPos` offset restore (novel). Every viewer must call these; shells do
  not reimplement them.
- Loaders (incl. priority-queue `HttpPageLoader`), `model/*`, settings
  (`ReaderPreferences`, `NovelReaderSettings` — all option keys/defaults),
  `PagerConfig`/`WebtoonConfig`, navigation-zone maths.
- `presentation/reader/**` Compose components (ChapterTransition,
  ReadingModePage, ChapterNavigator…) and novel Compose sheets/screens host.
- `OcrCoordinateMapper`, `OcrTextBlock`, panel-zoom geometry.
- `NativeEpub.kt` (81 lines, zero android imports) — JNI surface verbatim;
  desktop library shipped under the same name `dictionary_core`.

Boundary leaves (desktop source set only) make L1 compile unedited. The
current product leaf is `eu.kanade.tachiyomi.ui.reader.ReaderActivity`
(`DesktopHostReaderActivity.kt`, compiled in place of the excluded Android
activity shell); it only supplies activity callbacks the real viewers call.
The earlier compile-only `PagerViewer`/`WebtoonViewer`/SSIV boundary stubs
were planning artifacts for the Compose-shell attempt and are not the current
reader path.

### L2 — Salvage (copy-adapted, diff-auditable)

Copied into pc-port; decision logic stays textually identical, only
platform leaves (View/Bitmap/MotionEvent) are swapped. The diff is the audit trail:

- `PagerViewer` logic: preload checks, chapter-advance rules, panel advance,
  dual-page split, key-turn policy (~40% of file).
- `WebtoonViewer`: current-page detection, preload/threshold computation.
- `PagerPageHolder.process()`: rotate/merge/wide/split pipeline (Okio-only;
  Bitmap decode leaf → Skiko decode). Panel zoom centre/scale maths.
- `NativeReaderSession` (~1,860 lines inside `NativeReaderView.kt`): handle
  lifecycle, layoutChapter maths, scroll-window policy, tap/selection/highlight
  logic, progress reporting. ~85% identical; View wiring replaced.
  **Keep token discipline (`pagedRenderToken`/`layoutToken`) byte-identical** —
  only allocation changes (bitmap pool dropped; Compose owns lifetime).
- `LongPressGate` state machine re-hosted on `pointerInput`.
- Crop detection: native `borders.cpp`/`ImageDecoder` reused as C++ (below).

### L3 — New shell (additive pc-port code only)

The only new code. Android originals are *excluded from the desktop
compilation*, never edited:

| Android piece | Historical Compose-shell idea | Current desktop implementation |
|---|---|---|
| `DirectionalViewPager` + `PagerViewer` + adapter | `HorizontalPager`/`VerticalPager`, `PagerState` | **Real classes hosted** through `desktopand` `ViewPager`/`View` leaves and `ReaderActivity`; Skia surface |
| `WebtoonViewer` + RecyclerView | `LazyColumn` (stable keys) in zoomable container | **Real `WebtoonViewer` + `RecyclerView` leaf** + Skia surface |
| `ReaderPageImageView` + SSIV + PhotoView | Coil3 `AsyncImage` | **Real `ReaderPageImageView` + SSIV fork** (`ssiv-fork.jar`) drawing to the same Skia surface |
| OCR overlay `onDraw` | Compose `Canvas` overlay fed by verbatim `OcrCoordinateMapper` | still real `OcrSubsamplingImageView`/`StaticLayout` path; OCR UI not yet acceptance-tested on desktop |
| `NativePageView`/`NativeReaderContainer`/ScrollViews | Paged: `Box`+`Image`+`pointerInput`; continuous `LazyColumn`/`LazyRow` | novel reader Compose shell remains separate/not part of the manga viewer host |
| Tap-zone overlay View | Compose overlay from verbatim zone maths | real `ReaderNavigationOverlayView`/viewer touch dispatch (manual input verification pending) |

The original size estimate (manga shell ~2.5–3.5k lines, novel shell
~1.2–1.8k) applied to the rejected Compose-pager approach. The current manga
viewer host is a small `DesktopReaderScreen` + `ReaderActivity` leaf plus the
existing Android runtime leaves; desktop input routing (pointer/wheel/key)
remains to be verified manually, and one-device mouse-first differences are
isolated in the host.

### L0 — Native engine verbatim

`native_epub` C++ + dictionary renderer: compile for desktop via existing
portable CMake (`DC_PORTABLE_RENDERER`); only glue added is an
`android/log.h`→stdio shim header (~30 lines) and CMake link delta.
Layout, pagination, page anchors (`pageForSource`), vertical writing,
furigana, selection rects — all engine-produced, zero drift by construction.

## Behaviour changes: where they land (and why options survive)

All reader options live in L1/L2, so they carry over automatically and stay
freely changeable in the original Chimahon code (single `commonMain` copy —
a change applies to Android and desktop alike, no divergence):

| Behaviour family | Owner (layer) | Change freedom |
|---|---|---|
| Reading modes (L2R/R2L/vertical pager, webtoon, paginated/continuous novel) | `ReadingMode` + configs (L1), `NovelReaderSettings.continuousMode` (L1) | Full — edit originals |
| Dual-page split/merge/order, RTL, panel advance | `PagerPageHolder` pipeline + VM (L2/L1) | Full — diff-auditable copies |
| Chapter transitions, preload windows, current-page detection | VM + loader priority queue (L1), viewer logic (L2) | Full |
| Tap zones, long-press, selection/highlights, lookup | Zone maths (L1), `LongPressGate`/session (L2) | Full for policy; input mechanics in L3 |
| Crop borders | Native `borders.cpp` (L0) | Full (engine param) |
| Brightness/volume-keys/wakelock | `ReaderActivity` shell (L3 leaves) | Desktop equivalents (window brightness n/a → overlay dim; media keys) |
| E-ink refresh/flash, instant swipe | Activity/pager shell (L3) | Desktop: no-op leaf (no e-ink hardware); instant-page-turn kept in shell config |
| Themes/fonts/line-height/margins, vertical writing | `NovelReaderSettings` (L1) → engine `openDocument` params (L0) | Full — engine parameters, unchanged |
| Position restore | Novel: native source offsets (L0/L2 `ScrollPos` maths) | Full — offset identity preserved |

Rule: **if a behaviour exists in L1/L2, never reimplement it in L3.** The
shell only renders and forwards input through the existing seams
(`onViewerLoaded`, `onPageSelected`, `ReaderCommand` bridge, config objects).

## Anti-drift discipline (reader is the drift hotspot)

1. Port/write the 4 characterization tests flagged in reader-deep §4
   (viewer logic, both VMs' page-selection, session restore) **before**
   shell work; keep them green.
2. Behaviour checklist extracted from settings screens (above) as QA spec;
   side-by-side Android-vs-desktop runs on fixture chapters (paged,
   dual-page RTL, long-strip webtoon, vertical novel, image-only chapter).
3. L2 copies: diff-review discipline — changes confined to platform leaves,
   token checks byte-identical.
4. Shell-only behaviours that must differ (pager snap feel, LazyList
   prefetch timing, mouse zoom) are isolated in L3 and documented as
   platform-forced, never silently divergent.

## Sequence

Tier-A toolchain proof → boundary stubs → **novel end-to-end** (engine +
session copy-adapt + Compose display; proves JNI+Canvas path) → manga pager
shell → manga webtoon shell → OCR overlay. (Detail: reader-port-methods §7.)
