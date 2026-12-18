# Chimahon / Mihon — Module Audit for a JVM Desktop Port (Least-Work Principle)

> **Handoff notice (2026-12-18):** historical pre-port audit. All shared modules now compile directly from `<repo-root>/` (`mihonDir()`) via `<repo-root>/desktop/`; see [architecture.md](architecture.md), [handoff.md](handoff.md), and [test-results.md](test-results.md) for current build, download, OCR, dictionary, novel, and anime status.

**Source tree audited (baseline upstream tree):** `<repo-root>/` (root project name `Komikku`)
**Target assumed throughout:** Kotlin Multiplatform `jvm("desktop")` library modules + a Compose Desktop application module, Kotlin **2.4.0** (unchanged), JVM target **17**. Android targets are dropped in the port tree rather than dual-maintained; where a module is already KMP, its `androidMain` is simply not compiled and a `desktopMain` actual is added.

## How the numbers were measured

- File counts: every `*.kt` / `*.java` under each module's `src/**`, excluding `build/` outputs. `ref/` vendored trees inside the repo are excluded from app-wide pattern counts where noted.
- "android files / imports" = files with ≥1 `import android.*` (excluding `androidx.*`), and total such import lines / distinct FQCNs. Same for `androidx.*`. `androidx.compose.*` is **reported separately** because Compose is multiplatform and is *not* a desktop blocker; "non-Compose AndroidX" is the real signal.
- "Clean" = no `android.*` and no `androidx.*` import at all (Compose counts as dirty in that raw number — presentation modules look dirty by this metric but are nearly clean for desktop; the split columns are authoritative).
- Blocker pattern counts (WorkManager, UniFile, Voyager…) = files whose text matches the pattern, counted by script, not estimated.

## Cross-cutting versions (from `gradle/libs.versions.toml` + sibling catalogs)

| Area | Pin | Desktop relevance |
|---|---|---|
| AGP | `8.13.2` (`gradle/androidx.versions.toml`) | Drop entirely on desktop modules |
| Kotlin / coroutines / serialization | `2.4.0` / `1.11.0` / `1.11.0` (`gradle/kotlinx.versions.toml`) | All multiplatform — keep as-is |
| Compose BOM | `2026.06.01` (`gradle/compose.versions.toml`) | Multiplatform; but catalog also pins Android-only `activity-compose:1.13.0`, `glance-appwidget:1.1.1` — just stop depending on them |
| SQLDelight | `2.2.1`, dialect `sqlite-3-38-dialect:2.3.2` | Plugin & generated code are KMP; only the *driver* is Android (`android-driver`) |
| `androidx.sqlite` (framework/ktx) | `2.6.2` | Android only — driver swap removes it |
| Paging | `3.4.1` (`paging-runtime`/`paging-compose`) | Split: `PagingSource` types are multiplatform (`paging-common`); `LazyPagingItems`/`collectAsLazyPagingItems` are Android-UI only |
| Lifecycle | `2.10.0` | Android only as pinned; desktop needs no lifecycle (Voyager `ScreenModel` scope replaces most uses) |
| WorkManager | `androidx.work:work-runtime:2.11.2` | **No desktop equivalent exists** — shim or scheduler rewrite (app only) |
| DataStore (preferences) | `1.1.2` | `datastore-preferences` is Android-only; `datastore-core` is KMP but the port already has a better seam (see `core/common`) |
| Core-ktx / appcompat / preference-ktx / annotation | `1.17.0` / `1.7.1` / `1.2.1` / `1.10.0` | Android only; used in small, enumerable places except in `app` |
| Coil | BOM `3.5.0` (`coil`, `coil-gif`, `coil-compose`, `coil-network-okhttp`, `coil-svg`) | Coil 3 is KMP with desktop image support, but this codebase's *custom* fetchers/decoders are built on `android.graphics.Bitmap`/`Drawable` — those files are the blocker, not Coil itself |
| Voyager | `cafe.adriel.voyager:*:1.1.0-beta03` (navigator, screenmodel, tab-navigator, transitions) | Already a Compose-Multiplatform library; verify desktop artifacts exist at this beta pin before committing to it (see app §) |
| moko-resources | `0.26.4` | Plugin supports a JVM target; the *Context*-based `StringDesc` overload used in `core/common` does not |
| Injekt | `com.github.mihonapp:injekt:91edab2317` (`uy.kohesive.injekt`) | Plain JVM service locator (kotlin-reflect based). Same bytecode on desktop — **no DI rewrite needed** |
| OkHttp / OkIO / Jsoup / RxJava 1 | `5.3.2` / `3.17.0` / `1.22.2` / `1.3.8` | Pure JVM — untouched |
| UniFile | `com.github.komikku-app:UniFile:084a54140a` (`com.hippo.unifile`) | Android SAF/`ContentResolver` wrapper — **the single biggest cross-cutting blocker** (see Strategy) |
| libarchive | `me.zhanghai.android.libarchive:library:1.1.6` | Android JNI — no desktop artifact |
| quickjs-kt | `io.github.dokar3:quickjs-kt:1.0.0-alpha13` | Ships Android `libquickjs.so` — no desktop artifact |
| image-decoder | `com.github.yomihon:image-decoder:da05c859ff` | Android `BitmapFactory` replacement — no desktop artifact |
| Glance | `androidx.glance:glance-appwidget:1.1.1` | Android home-screen widgets — meaningless on desktop |
| Desugar | `com.android.tools:desugar_jdk_libs_nio:2.1.5` | AGP-only; desktop JVM 17 needs no desugaring |
| XML serialization | `io.github.pdvrieze.xmlutil:core-android:0.91.3` (+ `serialization`) | Artifact named `core-android`; JVM twin is `core` — artifact swap only, source untouched |
| ExifInterface | `androidx.exifinterface:exifinterface:1.4.2` (`gradle/sy.versions.toml`) | Android only — one file in `core/common` |
| LiteRT | `com.google.ai.edge.litert:litert:2.1.6` | Android AAR + runtime-downloaded `.so`s — 1 file in `data` |
| Shizuku / MPV / Chimahon-ffmpeg / torrentserver / cast / media-router / Firebase BOM `34.15.0` | `13.1.5` / `8.1.2.mpv4` / `v8.1.1.10` / jitpack pins / `22.1.0` / `1.8.1` | All Android-only; app-only, droppable for v1 |

## Summary table (measured)

| Module | Plugins today | Source layout | Kt (+Java) files | android.* files (imports/distinct) | non-Compose AndroidX files (imports/distinct) | Compose files (imports) | Clean files (no android/androidx) | Other measured |
|---|---|---|---|---|---|---|---|---|
| `i18n` | KMP + moko | `commonMain/moko-resources` only | 0 | 0 | 0 | 0 | — | 135 moko XML, 70 locales, base `strings.xml` = 1718 `<string>` |
| `i18n-ank` | KMP + moko | same | 0 | 0 | 0 | 0 | — | 27 XML, 27 locales, base = 207 strings |
| `i18n-kmk` | KMP + moko | same | 0 | 0 | 0 | 0 | — | 36 XML, 35 locales, base = 306 strings |
| `i18n-sy` | KMP + moko | same | 0 | 0 | 0 | 0 | — | 49 XML, 28 locales, base = 652 strings |
| `core/common` | android lib | `src/main/kotlin` (62) + `src/main/java` (5) | 69 (+2 test) | 23 (62/32) | 9 (18/16) | 0 | 45/69 | UniFile in 4 files; WebView in 4 |
| `source-api` | **KMP (androidTarget only)** | `commonMain` 85 + `androidMain` 3 + `src/main/java` 9 | 97 | 16 (24/6) | 2 (2/2) | 2 (2) | 78/97 | 2 `expect class PreferenceScreen` |
| `core-metadata` | android lib | `src/main/java` 4 | 4 | 0 | 0 | 0 | 4/4 | xmlutil consumer |
| `domain` | android lib | `src/main/java` 356 (+5 test) | 361 | 6 (14/13) | 3 (5/4) | 2 (2) | 352/361 | PagingSource in 2 repo interfaces |
| `core/archive` | android lib | `src/main/kotlin` 8 | 8 | 5 (18/11) | 0 | 0 | 3/8 | libarchive in 3 files |
| `data` | android lib + SQLDelight | `src/main/java` 87 | 87 | 10 (16/9) | 9 (11/3) | 0 | 69/87 | 56 `.sq` + 60 `.sqm` |
| `source-local` | **KMP (androidTarget only)** | `commonMain` 10 + `androidMain` 12 | 22 | 8 (8/1) | 0 | 0 | 14/22 | 8 `expect` classes; UniFile in 16 files |
| `presentation-core` | android lib + compose | `src/main/java` 50 | 50 | 2 (2/1) | 3 (5/5) | 49 (817) | 1/50* | 40 `res/values/colors_*.xml` |
| `chimahon` | android lib + compose | `src/main/java` 101 (+13 test) | 114 | 28 (81/35) | 2 (2/2) | 11 (62) | 79/114 | 3,940 files under `src/main/cpp` (vendored) |
| `presentation-widget` | android lib + compose | `src/main/java` 12 | 12 | 7 (10/6) | 11 (89/41) | 8 (24) | 0/12 | 23 res files; Glance in 11 files |
| `flagkit` | android lib | `src/main/res/drawable` 254 | 0 | 0 | 0 | 0 | — | 254 flag vector drawables, 1 app consumer file |
| `chimahon-local-ocr` | android lib (+CMake) | `src/main/java` 5 | 3 (+2 Java) | 4 (14/5) | 0 | 0 | 1/5 | 2 cpp files |
| `app` | android application + compose + parcelize + aboutLibraries | `src/main/java` 1593 (+28 test, +3 debug) | 1624 | 498 (1381/179) | 347 (1006/232) | 708 (11,720) | 564/1624** | 251 res files; 20 activities / 7 services / 8 receivers / 2 providers in manifest |

\* Raw "clean" counts every `androidx.compose.*` import as dirty. For `presentation-core`, 49/50 files import Compose (fine on desktop); only 3 import non-Compose AndroidX and 2 import `android.*`.
\*\* Same caveat for `app`: of its 1,060 "dirty" files, the large majority are Compose-only. The honest blockers are the 498 `android.*` files and 347 non-Compose-AndroidX files (overlap exists).

## Project dependency graph (from each `build.gradle.kts`)

```
i18n, i18n-ank, i18n-kmk, i18n-sy, flagkit        (no project deps)
core/common        -> i18n, i18n-sy
source-api         -> i18n, i18n-sy            (commonMain) ; core/common (androidMain only)
core-metadata      -> source-api
domain             -> source-api, core/common
core/archive       -> core/common
data               -> source-api, domain, core/common
source-local       -> source-api, i18n, i18n-sy (commonMain) ; core/archive, core/common, core-metadata, domain (androidMain)
presentation-core  -> core/common, i18n, i18n-sy
chimahon           -> core/common              (+ native CMake: dictionary-renderer-core, hoshidicts — not Gradle modules)
presentation-widget-> core/common, domain, presentation-core, i18n
chimahon-local-ocr -> chimahon, presentation-core, domain
app                -> everything above (chimahon, chimahon-local-ocr?, i18n*, core/archive, core/common,
                      core-metadata, source-api, source-local, data, domain, presentation-core,
                      presentation-widget, flagkit)
```

## Recommended least-work conversion strategy (applies to every module below)

1. **One new convention plugin** in the port's `buildSrc` (see §buildSrc): `kotlin("multiplatform")` + `jvm("desktop")`, `applyDefaultHierarchyTemplate()`, JVM 17, Compose compiler plugin where the module used `mihon.library.compose`, Spotless/ktlint and JUnit-platform test setup carried over, `-Xexpect-actual-classes` where already used. Per-module build files then shrink to: namespace-less `kotlin { jvm("desktop") … }`, `desktopMain { dependencies { … } }`, and `sourceSets { desktopMain { kotlin.srcDir("src/main/java") } }`-style mappings so **files do not move** in v1.
2. **Move-don't-rewrite:** clean files keep their exact path/content; they are merely re-rooted from `src/main/java|kotlin` into `commonMain` (if they use no platform APIs at all) or `desktopMain` (if they use `java.*`, which is fine on JVM desktop). Only files importing `android.*`/non-Compose `androidx.*` are excluded from the desktop source set and replaced by a `desktopMain` actual/shim.
3. **Shim at the seam, same FQCN where possible.** The three shims that unlock the most modules, in order:
   - `PreferenceStore` desktop implementation (properties-file backed) — the interface (`tachiyomi.core.common.preference.PreferenceStore`, ~all of `domain`'s preferences) is already platform-free; only `AndroidPreferenceStore`/`AndroidPreference` are Android. An `InMemoryPreferenceStore` already exists in the same package as a pattern to copy. This one shim makes ~every `*Preferences.kt` in `domain`/`app` compile unchanged.
   - File-backed `com.hippo.unifile.UniFile` desktop shim (same package/class name, backed by `java.io.File`: `fromFile`, `fromUri(Any?, …)` variants actually called, `listFiles`, `findFile`, `createDirectory`, `createFile`, `openInputStream`, `openOutputStream`, `exists`, `isDirectory`, `isFile`, `name`, `uri`, `canRead`, `canWrite`, `delete` — these are the members used; see counts in `source-local`/`core/archive`). Call sites (16 files in `source-local`, `StorageManager` in `domain`, 41 files in `app`) then compile unchanged. The one unavoidable edit: `UniFile.fromUri(context, uri)` call sites pass an Android `Context`; in `desktopMain` copies of those (few) files the first arg becomes the shim's ignored parameter. Do **not** attempt a fake `android.content.Context` class hierarchy — it metastasises.
   - Moko `Localize` desktop actual: `tachiyomi.core.common.i18n.LocalizeKt` currently exposes `Context.stringResource(…)` overloads (4 functions). On desktop provide locale-based overloads (`StringDesc.toString(LocaleType.Custom(locale))`-style) and a Compose `stringResource` in `presentation-core` that reads the app-wide selected locale instead of `LocalContext`. Call sites that used the `Context` receiver are the hundreds of `MR.strings` usages — most already go through Compose (see `presentation-core`'s existing `@Composable fun stringResource`), so the blast radius is the non-Compose call sites in `domain`/`core/common`/`data` (measured small per module below).

---

## buildSrc conventions (`buildSrc/build.gradle.kts` + `src/main/kotlin/**/*.gradle.kts`)

**Today:** `kotlin-dsl` plugin; depends on `androidx.gradle` (AGP `8.13.2`), `kotlinx.gradle` (KGP `2.4.0`), `kotlinx.compose.compiler.gradle`, Spotless `8.8.0`. Six convention plugins:

- `mihon.library` → `com.android.library` + `mihon.code.lint`; `configureAndroid` (compileSdk/targetSdk from `AndroidConfig.kt`: COMPILE/TARGET `36`, MIN `26`, Java/JVM **17**, core-library desugaring *enabled* for every module, `-Xcontext-parameters`, opt-in `RequiresOptIn`) + `configureTest` (JUnit platform).
- `mihon.library.compose` → `mihon.library` + `configureCompose` (Compose compiler plugin, `buildFeatures.compose = true`, BOM platform dep).
- `mihon.android.application[.compose]` → `com.android.application` (+compose compiler), used by `app` and `macrobenchmark`.
- `mihon.benchmark` → `com.android.test`.
- `mihon.code.lint` → Spotless `8.8.0` + ktlint `1.8.0`, XML formatting, moko-resources exclusions.
- Helpers: `AndroidConfig.kt`, `BuildConfig.kt` (project-property flags), `Commands.kt` (git metadata for `app`), `ProjectExtensions.kt` (`configureAndroid`/`configureCompose`/`configureTest`, catalog accessors, `generatedBuildDir`), `tasks/LocalesConfigTask.kt` (used by `i18n`).

**Desktop conversion (new files, old ones untouched in the Android tree):**
- Add `mihon.jvm.library.gradle.kts`: `kotlin("multiplatform")`, `jvm("desktop") { compilerOptions { jvmTarget = JVM_17 } }`, `applyDefaultHierarchyTemplate()`, freeCompilerArgs carried over (`-Xcontext-parameters`, `-opt-in=kotlin.RequiresOptIn`), `mihon.code.lint` retained as-is (Spotless has no Android dependency).
- Add `mihon.jvm.library.compose.gradle.kts`: the above + `kotlin("plugin.compose")` (`org.jetbrains.kotlin.plugin.compose`, already pinned via `gradle/kotlinx.versions.toml:[plugins]`) + `implementation(platform(compose.bom))` in `commonMain` (or `desktopMain`), and Compose-Desktop runtime (`org.jetbrains.compose.desktop:desktop-jvm` / `compose.desktop.currentOs`) only in the app module, not libraries.
- Keep `configureTest` logic verbatim (JUnit Platform works identically on JVM).
- Drop, for the port: `configureAndroid`'s `CommonExtension` block, `coreLibraryDesugaring(libs.desugar)` for every module, and AGP itself. `AndroidConfig` constants are reused for `jvmTarget` only. Root `settings.gradle.kts` plugin-management hack that forces `com.android.tools.build:gradle` module resolution, `RepositoriesMode.FAIL_ON_PROJECT_REPOS`, and the four version catalogs can be copied; the `androidx` catalog file can remain (unused entries are harmless) — least work is not to prune it.

**Verdict:** *Copy-and-add conventions; zero existing convention logic needs rewriting except the two `CommonExtension` helpers, which are replaced wholesale by the KMP equivalents above.*

---

## `i18n`, `i18n-ank`, `i18n-kmk`, `i18n-sy`

- **Plugins/layout:** `mihon.library` + `kotlin("multiplatform")` + `libs.plugins.moko` (`dev.icerock.mobile.multiplatform-resources:0.26.4`), `androidTarget()` only, `applyDefaultHierarchyTemplate()`, `-Xexpect-actual-classes`. Zero `.kt` files; all content is `src/commonMain/moko-resources/<locale>/{strings,plurals}.xml` (i18n: 135 files/70 locales incl. base with 1,718 strings; i18n-ank: 27/27, 207; i18n-kmk: 36/35, 306; i18n-sy: 49/28, 652). The `android {}` block only re-points the Android res sourceSet at `src/commonMain/resources` (i18n also generates an locales-config via `LocalesConfigTask` into `generatedBuildDir/android/res`).
- **Blockers:** none in the module itself. The blocker lives in consumers: `core/common/.../i18n/Localize.kt` calls `StringDesc.Resource(...).toString(this: Context)` (Android overload) and `presentation-core/.../i18n/Localize.kt` calls it via `LocalContext.current`.
- **Minimal conversion:** add `jvm("desktop")` next to `androidTarget()` (or replace it in the port tree), delete the `android {}` block and (for `i18n`) the `LocalesConfigTask` wiring. Moko generates the JVM `MR`/`AMR`/`KMR`/`SYMR` string resources from the same XML — no XML edits. Provide the desktop `Localize` shim described in Strategy §3 in `core/common`/`presentation-core`, not here.
- **Untouched:** all 247 moko XML files across the four modules.

**Verdict:** *Trivial — one target line per module; the real (small) work is the `Localize` shim in `core/common`.*

---

## `core/common` (`core/common/build.gradle.kts`)

- **Plugins/layout:** `mihon.library` + `kotlin("android")` + serialization plugin. `src/main/kotlin` (62) + `src/main/java` (5 torrent-server files) + 2 tests. Namespace `eu.kanade.tachiyomi.core.common`.
- **Measured:** 69 kt total; 23 files import `android.*` (62 lines/32 distinct — top: `Context`×15, `Build`×4, `Rect`×4, `WebView`×3, `Toast`×3), 9 files import non-Compose AndroidX (18/16). 45 files are import-clean. Key deps: OkHttp bundle + OkIO (`api`), RxJava (`api`), `logcat:0.4` (`api`), `preferencektx:1.2.1` (`api`), Jsoup, `unifile`, `libarchive:1.1.6`, `image-decoder`, `quickjs-kt`, `injekt`, torrentserver (jitpack), `sylibs.xlog:1.11.1`, `sylibs.exifinterface:1.4.2`, `natural-comparator`. Project deps: `i18n`, `i18nSy`.
- **Blockers, grouped by the file (all under `core/common/src/main/kotlin/` unless noted):**
  1. *Preferences (the big win):* `tachiyomi/core/common/preference/AndroidPreference.kt` + `AndroidPreferenceStore.kt` (SharedPreferences/`PreferenceManager`). The interfaces `Preference.kt`/`PreferenceStore.kt` are clean and are what `domain` programs against. Desktop: one `JvmPreferenceStore` (properties file under the app data dir) implementing `PreferenceStore`; `InMemoryPreferenceStore.kt` in the same package is the template. **No `domain` file changes.**
  2. *WebView (4 files):* `eu/kanade/tachiyomi/network/AndroidCookieJar.kt` (`CookieManager`), `…/network/interceptor/CloudflareInterceptor.kt`, `…/network/interceptor/WebViewInterceptor.kt`, `…/util/system/WebViewUtil.kt`. Plus `…/network/JavaScriptEngine.kt` whose only Android use is an unused `Context` constructor param (body delegates to the QuickJS shim) — desktop copy drops the param. Desktop: exclude these 5; Cloudflare handling on desktop needs a JCEF/browser interstitial later — defer, do not shim a fake WebView.
  3. *QuickJS shim:* `app/cash/quickjs/QuickJs.kt` (+ `QuickJsException.kt`) is a *source-level* drop-in replacement of `app.cash.quickjs.QuickJs` delegating to `io.github.dokar3:quickjs-kt` native (`libquickjs.so`). The Kotlin wrapper code itself is pure JVM (reflection/`Proxy`), but the engine binding has no desktop artifact. Defer JS-evaluating sources in v1 (exclude `JavaScriptEngine` consumers), revisit with a desktop QuickJS (JNA) binding behind the same `app.cash.quickjs.QuickJs` surface later — the shim design means extensions' compiled-against API does not change.
  4. *Images:* `tachiyomi/core/common/util/system/ImageUtil.kt` is the module's one `android.graphics.*` hub (`Bitmap`, `BitmapFactory`, `BitmapRegionDecoder`, `Canvas`, `Matrix`, `Drawable`, `ExifInterface`…). `PanelTypes.kt` and `ReadingOrderSorter.kt` import `android.graphics.Rect`. Desktop: replace `Rect` usages with a small own `IntRect` data type (or Skia `IRect`) in these 3 files; `ImageUtil` needs a Skia-based rewrite or exclusion (it is consumed by `core/archive`'s `CbzCrypto` and panel detection) — budget as a real rewrite of *one* file, not a shim.
  5. *Small leaves:* `util/storage/DiskUtil.kt` (`Environment`, `StatFs`, `MediaScannerConnection`), `util/system/DeviceUtil.kt` (`Build`, `ActivityManager`), `ToastExtensions.kt`, `DensityExtensions.kt`, `exh/log/Logging.kt` (`android.util.Log`), `exh/log/EHLogLevel.kt` (`PreferenceManager`), `network/interceptor/RateLimitInterceptor.kt` (`SystemClock` → `System.nanoTime`/`currentTimeMillis`), `network/interceptor/MokuroOcrInterceptor.kt` + `network/NetworkHelper.kt` (`Context` params), `tachiyomi/core/common/storage/AndroidStorageFolderProvider.kt`, `UniFileTempFileManager.kt`, `util/lang/StringExtensions.kt` (`parseAsHtml` — one call site, replace with Jsoup text extraction), `i18n/Localize.kt` (see i18n §).
  6. *Android-only deps to drop:* `libarchive`, `image-decoder`, torrentserver (the 5 `src/main/java/eu/kanade/tachiyomi/torrentServer/*` files go with it), `exifinterface`, `xlog` (keep `logcat` — it is multiplatform and already the `api` logger; `Logging.kt`'s Android printer is the only `xlog`-adjacent code in this module).
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")`; `desktopMain.kotlin.srcDir("src/main/kotlin", "src/main/java")` minus exclusions above; keep OkHttp/OkIO/Jsoup/RxJava/`logcat`/`injekt`/coroutines/serialization deps byte-identical. ~44 of 67 main files move untouched; ~23 files are excluded or get the small shims listed.
- **Untouched:** `Preference.kt`, `PreferenceStore.kt`, `InMemoryPreferenceStore.kt`, `CheckboxState.kt`, `TriState.kt`, all of `util/lang/` except `StringExtensions.kt`, `network/{DohProviders,HttpException,NetworkPreferences,OkHttpExtensions,ProgressListener,ProgressResponseBody,Requests}.kt`, the syscall-free interceptors, `core/security/*`, `exh/util/*`, `mihon/core/common/extensions/JsonObject.kt`, etc.

**Verdict:** *Medium — the PreferenceStore seam makes it tractable, but this module concentrates WebView, QuickJS, ImageUtil and UniFile; plan 1 persistence shim + ~6 leaf exclusions + 1 ImageUtil/rewrite decision.*

---

## `source-api`

- **Plugins/layout:** already KMP — `mihon.library` + `kotlin("multiplatform")` + serialization; `androidTarget()` only. `commonMain` 85 files; `androidMain` 3; plus a stray Android-style `src/main/java` set of 9 novel-source files that AGP/KMP picks up on Android. Deps: commonMain `api` serialization-json, `injekt`, RxJava, Jsoup, `nanohttpd:2.3.1`, `i18n`+`i18nSy`, `kotlin-reflect`, Compose BOM + `compose.runtime` (2 files use `@Stable`); androidMain `preferencektx`, `core/common`, `kotlinx-coroutines-android`.
- **Measured:** 97 kt; 16 files import `android.*` (24/6 — `Context`×11, `Application`×4, `Uri`×4, `SharedPreferences`×3, `Bitmap`×1, `BitmapFactory`×1), but 12 of those are *commonMain* files referencing types only (`HttpSource.kt`, `ConfigurableSource.kt`, `Page.kt`, `Video.kt`, the `exh/metadata/metadata/*` search-metadata models…) — i.e. the KMP split was started but not finished: common code still names Android types. Non-Compose AndroidX: 2 files (`toUri`, `PreferenceScreen`). 78 files import-clean.
- **Blockers:**
  1. Two `expect class PreferenceScreen` (manga + anime packages, `commonMain/.../source/PreferenceScreen.kt`, `commonMain/.../animesource/PreferenceScreen.kt`) with `actual typealias … = androidx.preference.PreferenceScreen` in `androidMain`. Desktop actual: a minimal own `PreferenceScreen` class. Risk is API-compat, not compile-compat: compiled extension code calls methods on this type; on desktop there are no Android extension APKs anyway (see Verdict).
  2. `src/main/java/.../sourcenovel/NovelConfigurableSource.kt` imports `androidx.preference.PreferenceScreen` directly — route it through the expect type (1-line import change in the port copy) or exclude novels from v1. The other 8 `sourcenovel` files are clean except `java.io.Serializable` (fine on JVM).
  3. `commonMain` files naming `android.content.Context` / `Uri` / `Bitmap` in signatures (extent: the 12 files above). Desktop actuals for these are *type* replacements (`java.io.File`/String paths, Skia `ImageBitmap`) — this is the module's one genuinely invasive edit set; measure it as 12 files, mostly model classes (`Page`, `Video`, metadata models) where the Android type is a field type.
  4. `androidMain/.../util/RxExtension.kt` `actual suspend fun Observable.awaitSingle()` delegating to `core/common`'s bridge — a `desktopMain` actual is a copy-paste with the same delegation (RxJava is JVM).
- **Minimal conversion:** add `jvm("desktop")`; `commonMain` deps unchanged minus `compose.runtime`→keep (multiplatform) — the `androidMain`-only deps (`preferencektx`, `coroutines-android`) simply don't exist on desktop. Add `desktopMain` with the 2 `PreferenceScreen` actuals + `RxExtension` actual. Re-root `src/main/java` (9 novel files) into desktopMain and fix the one `PreferenceScreen` import.
- **Untouched:** ~78 import-clean commonMain files (all `Source`/`HttpSource` hierarchy, models, serializers, `exh/source/*`, torrent utils).

**Verdict:** *Easy-medium — KMP structure already exists; the work is the 12 commonMain files that leak Android types and the `PreferenceScreen` actual. Note the hard limit: desktop cannot load Android extension APKs (DexClassLoader), so `source-api` compiling ≠ extensions running; that is an app-level problem, not this module's.*

---

## `core-metadata`

- **Plugins/layout:** `mihon.library` + `kotlin("android")` + serialization. `src/main/java` 4 files (`comicinfo/ComicInfo.kt`, `tachiyomi/{AnimeDetails,EpisodeDetails,MangaDetails}.kt`). Dep: `sourceApi` + `kotlinx.bundles.serialization`.
- **Measured:** 4/4 import-clean (zero `android.*`/`androidx.*`).
- **Blockers:** exactly one — the bundle's `serialization-xml-core = io.github.pdvrieze.xmlutil:core-android:0.91.3`. Desktop uses `io.github.pdvrieze.xmlutil:core:0.91.3` (same version, JVM artifact). `ComicInfo.kt`'s `nl.adaptivity.xmlutil.serialization.*` imports are identical across variants. `data`/`app` also pull the android xml variant via the bundle (§app) — swap the single catalog entry in the port.
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")`, `desktopMain.kotlin.srcDir("src/main/java")`, serialization plugin retained, project dep on `:source-api` retained. No source edits.

**Verdict:** *Trivial — artifact-variant swap only; the cleanest module in the tree after the i18n modules.*

---

## `domain`

- **Plugins/layout:** `mihon.library` + `kotlin("android")` + serialization. `src/main/java` 356 (+5 test). Namespace `tachiyomi.domain`. Deps: `sourceApi`, `core.common`, coroutines+serialization bundles, `unifile`, `api(libs.sqldelight.android.paging)` (the `androidx-paging3-extensions` artifact), `compileOnly(compose.runtime.annotation)`.
- **Measured:** 361 kt; **352 import-clean** — the best ratio of any logic module. Only 9 files import anything Android/AndroidX: `storage/service/StorageManager.kt` (12 android imports — the module's one real blocker, see below), `panel/interactor/DetectPanels.kt` (`Bitmap`), `panel/model/PanelDetectionResult.kt` (`Rect` in `DebugPanelDetection.rect`), `panel/repository/PanelDetectionRepository.kt` (`Bitmap`), `eu/kanade/tachiyomi/extension/model/Extension.kt` (`Drawable?` icon field on `Installed`), `manga/model/Manga.kt` (`@SuppressLint` only), `source/repository/SourceRepository.kt` + `source/anime/repository/AnimeSourceRepository.kt` (`PagingSource` return types), plus Compose `@Immutable` in 2 files (fine).
- **Blockers:**
  1. `StorageManager` — constructs `UniFile.fromUri(context, …)`, SAF/permission flows (`ActivityResultContracts.OpenDocumentTree`, `Environment.isExternalStorageManager`, `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`…). Its *public API returns `UniFile?`* (`getDownloadsDirectory()`, `getLocalSourceDirectory()`, …) — with the file-backed UniFile shim (Strategy §3) every one of those signatures compiles unchanged; only this one file needs a `desktopMain` variant that resolves the stored path string to `File` and drops the permission/activity code (the `companion object` helpers `allowAccessStorage`/`directoryAccessible` are Android-UI responsibilities and are excluded).
  2. `PagingSource` in 2 repository interfaces (+ `data` implementations): types come from `paging-common` (multiplatform). On desktop depend on `androidx.paging:paging-common` JVM variant instead of `paging-runtime`/`sqldelight-android-paging`; signatures compile unchanged. (UI-side `LazyPagingItems` is `presentation-core`/`app`'s problem.)
  3. Panel detection trio (3 files): `Bitmap`/`Rect` in signatures. Replace with Skia `ImageBitmap`/`IRect` in the desktop copies, or exclude panel detection from v1 (its only implementation is the LiteRT file in `data` — see there). `Extension.Installed.icon: Drawable?` → make the desktop copy's field `Any?`/drop it (icon loading moves to Coil in `app`); 1 file.
  4. `api(libs.sqldelight.android.paging)` must leave the desktop dep graph (Android Paging artifact); nothing in `domain` source imports SQLDelight itself.
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")`; re-root `src/main/java`; swap `sqldelight-android-paging`→`paging-common`; `desktopMain` copies of the 5 files in (1)–(3). All `*Preferences`, interactors, models (except the 5 named) untouched — they already program against `core/common`'s `PreferenceStore` interface.
- **Untouched:** ~347 files, including every preference class, backup/download/library/history services.

**Verdict:** *Easy — 352/361 clean; one central file (`StorageManager`) to variant, unlocked by the UniFile shim; panel/Bitmap trio excludable.*

---

## `core/archive`

- **Plugins/layout:** `mihon.library` + `kotlin("android")` + serialization. `src/main/kotlin` 8 files. Deps: `core.common`, Jsoup, `libarchive:1.1.6`, `unifile`, `injekt`.
- **Measured:** 8 kt; 5 files import `android.*` (18/11: `ParcelFileDescriptor`×3, `Os`×3, `Context`×3, `OsConstants`×2, Keystore×2, `Base64`, `Bitmap`, `PdfRenderer`, `StructStat`), 0 AndroidX. 3 clean (`ArchiveEntry.kt`, `EpubReader.kt` — Jsoup/`java.io` only — and one more).
- **Blockers:**
  1. *libarchive JNI (3 files):* `ArchiveInputStream.kt`, `ArchiveReader.kt`, `ZipWriter.kt` import `me.zhanghai.android.libarchive.*`. ← **The module's purpose is largely this.** Desktop replacement: Apache Commons Compress (JVM, pure Java) behind the module's own `ArchiveReader`/`ZipWriter` interfaces — the Android files are thin wrappers, so the port rewrites these 3 files against Commons Compress with the same public API; `source-local`'s archive handling then compiles unchanged. (7z/RAR coverage may differ — verify against what `source-local` actually opens.)
  2. `ArchiveReader.kt`/`ZipWriter.kt` also use `android.system.Os`/`ParcelFileDescriptor`/`StructStat` for fd/stat — with Commons Compress these become `java.io.File`/`InputStream` (the desktop copies).
  3. `PdfReader.kt` uses `android.graphics.pdf.PdfRenderer` + `Bitmap` + `ParcelFileDescriptor` — no desktop equivalent in JDK; defer (desktop PDF via PDFBox later) and exclude this 1 file in v1.
  4. `CbzCrypto.kt` uses Android Keystore (`KeyGenParameterSpec`/`KeyProperties`), `android.util.Base64`, `ImageUtil` (core/common) and `SecurityPreferences`. Desktop: `java.security.KeyStore` file-backed + `java.util.Base64` — small rewrite of this 1 file (the crypto itself is `javax.crypto`, portable).
  5. `UniFileExtensions.kt` (`Context`/`ParcelFileDescriptor`/`UniFile`) — covered by the UniFile shim + `File` fd replacement.
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")`; swap `libarchive`→Commons Compress dep; desktop copies of the 5 dirty files as above. `EpubReader.kt`/`ArchiveEntry.kt` move untouched.

**Verdict:** *Medium-small but real — only 8 files, yet 5 need desktop versions (libarchive→Commons Compress is the load-bearing one) and `PdfReader` is deferred outright.*

---

## `data`

- **Plugins/layout:** `mihon.library` + `kotlin("android")` + serialization + `libs.plugins.sqldelight` (`app.cash.sqldelight:2.2.1`). Two databases: `Database` (`tachiyomi.data`, `src/main/sqldelight`: 35 `.sq` + 57 `.sqm`) and `AnimeDatabase` (`tachiyomi.mi.data`, `src/main/sqldelightanime`: 21 `.sq` + 3 `.sqm`); dialect `sqlite-3-38-dialect:2.3.2`; one `.db` schema snapshot. Deps: `sourceApi`, `domain`, `core.common`, serialization json/json-okio/protobuf, `api(libs.bundles.sqldelight)` (= android-driver + coroutines-extensions-**jvm** + androidx-paging3-extensions), `litert:2.1.6`, `core-ktx:1.17.0`.
- **Measured:** 87 kt; 69 import-clean; 18 dirty files (below). Zero Compose.
- **Blockers:**
  1. *Driver (the only structural one):* SQLDelight generated `Database`/`AnimeDatabase` code is platform-free; the driver is constructed **only** in `app/.../di/AppModule.kt` (`AndroidSqliteDriver(schema=…, callback=object : AndroidSqliteDriver.Callback …)` ×2, lines ~112–210). Desktop app constructs `JdbcSqliteDriver(url, schema, migrations)` (`app.cash.sqldelight:sqlite-driver:2.2.1`, Xerial SQLite JDBC) instead — `data` itself needs **no** driver change. The PRAGMA-setting callback (`SupportSQLiteDatabase`) becomes `JdbcSqliteDriver` connection config in the app module.
  2. *Paging (11 files reference paging):* `AndroidDatabaseHandler.kt`, `DatabaseHandler.kt`, `handlers/anime/AndroidAnimeDatabaseHandler.kt`, `handlers/anime/AnimeDatabaseHandler.kt`, `QueryPagingSource.kt`, `handlers/anime/QueryPagingAnimeSource.kt`, `source/SourcePagingSource.kt`, `source/anime/AnimeSourcePagingSource.kt` import `androidx.paging.PagingSource/PagingState`. These compile against `paging-common` (JVM) unchanged — drop `androidx-paging3-extensions` and `paging-runtime` from the desktop graph (keep `coroutines-extensions-jvm`, which is already the JVM artifact in the bundle).
  3. *Trivial Android-isms (6 files):* `@SuppressLint` ×3 (`NetworkExtensionStore`, `NetworkLegacyExtension`, `NetworkLegacyExtensionRepo`), `android.database.sqlite.SQLiteException` catches ×3 (`AnimeExtensionRepoRepositoryImpl`, `NovelExtensionRepoRepositoryImpl`, `CustomButtonRepositoryImpl`) → catch `java.sql.SQLException` (SQLDelight JDBC driver surfaces it; Android driver surfaces SQLiteException — the desktop copies catch the JDBC type), `ReleaseServiceImpl.kt` (`Build.VERSION` → `System.getProperty("os.name")`-style check or constant), `CustomMangaRepositoryImpl.kt`/`CustomAnimeRepositoryImpl.kt` (`Context` — used for files-dir access; desktop copies take the app-data `File` instead).
  4. *LiteRT (1 file):* `panel/PanelDetectionRepositoryImpl.kt` — `Context`, `Bitmap/Canvas/Paint`, `createBitmap`, LiteRT `Environment/CompiledModel`, runtime-downloaded `.so`s loaded by ABI. Exclude from v1 desktop (matches excluding `domain`'s panel trio).
  5. `AndroidDatabaseHandler`/`AndroidAnimeDatabaseHandler` are misnomers worth noting: they already program against `SqlDriver`/`Database` (with a `getCurrentDatabaseContext()` coroutine-context helper); only the `PagingSource` import and the class names are Android-flavoured — keep names, compile unchanged against `paging-common`.
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")` + keep `alias(libs.plugins.sqldelight)` with the same two `databases {}` blocks (schema/migration dirs re-pointed at the existing `src/main/sqldelight*` paths); deps: drop android-driver/paging3-extensions/`litert`/`core-ktx`, add `sqlite-driver`, keep `coroutines-extensions-jvm`. Desktop copies of ~7 files (items 3–4); the other ~80 files and all 116 `.sq`/`.sqm` files untouched.

**Verdict:** *Easy — generated SQLDelight code and 69/87 files are already portable; the work is one driver swap in `app`, a paging-artifact swap, and excluding one LiteRT file.*

---

## `source-local`

- **Plugins/layout:** already KMP — `mihon.library` + `kotlin("multiplatform")`, `androidTarget()` only, `-Xexpect-actual-classes`. `commonMain` 10 files (expect declarations + `io/Archive.kt`, `io/Format.kt`); `androidMain` 12 actuals. Deps: commonMain `sourceApi`, `i18n`/`i18nSy`, `unifile`; androidMain `core.archive`, `core.common`, `coreMetadata`, `domain`, serialization bundle.
- **Measured:** 22 kt; 8 files import `android.*` (all 8 are the single import `android.content.Context` in androidMain actuals); 0 AndroidX imports; 14 import-clean. UniFile appears in 16/22 files. 8 `expect` classes: `LocalSourceFileSystem`, `LocalAnimeSourceFileSystem`, `LocalCoverManager`, `LocalAnimeCoverManager`, `LocalAnimeBackgroundManager`, `LocalEpisodeThumbnailManager`, `LocalAnimeFetchTypeManager`, `LocalAnimeSource`.
- **Blockers:**
  1. *UniFile is in the `expect` signatures themselves* (e.g. `expect class LocalSourceFileSystem { fun getBaseDirectory(): UniFile?; … }` in `commonMain/.../io/LocalSourceFileSystem.kt`). With the file-backed UniFile shim, the expect declarations compile unchanged and the desktop actuals are near-copies of the androidMain ones with `StorageManager` (from `domain`, itself shimmed) and `File` semantics. Without the shim, this module forces an API redesign — the shim is strictly less work.
  2. `androidMain/.../LocalSource.kt` (the big `format` detection / chapter parsing actual logic — wait, `LocalSource` itself is androidMain-only, no expect counterpart) plus `metadata/EpubReaderExtensions.kt` (xmlutil — JVM artifact swap per `core-metadata` §) and `filter/OrderBy.kt` files that touch `Context` only via the managers above.
  3. `core/archive` dependency: `io/Archive.kt`/`Format.kt` (commonMain, clean) sit on top of `core/archive`'s libarchive wrapper — desktop viability follows the Commons Compress rewrite in that module.
- **Minimal conversion:** add `jvm("desktop")`; write `desktopMain` actuals for the 8 expect classes (adapted from `androidMain` copies: `UniFile.fromFile(File)` instead of `fromUri(context,…)`); `commonMain` untouched. `LocalSource.kt` (androidMain) needs a desktop copy with `Context`-free constructor (it uses `core/common`'s storage/preference facades).
- **Untouched:** all 10 `commonMain` files, verbatim.

**Verdict:** *Easy given the UniFile shim — the module was designed for this (expect/actual already drawn); without the shim it becomes the hardest module per line.*

---

## `presentation-core`

- **Plugins/layout:** `mihon.library` + `mihon.library.compose` + `kotlin("android")`. `src/main/java` 50 files. Deps: `api(core.common)`, `api(i18n)`, `api(i18nSy)`, Compose activity/foundation/material3/icons/animation/animation-graphics/ui-util/tooling-preview, `paging-runtime`+`paging-compose`, `kotlinx.immutables:0.4.0`.
- **Measured:** 50 kt; **49 files import Compose (817 import lines)**; only 3 files import non-Compose AndroidX (5 lines: `PagingData`/`LazyPagingItems`/`collectAsLazyPagingItems` in `PagingDataUtil.kt`, `BackHandler` ×1, `IntRange` ×1) and 2 files import `android.*` (`android.view.ViewConfiguration` ×2). Resources: 40 files, all `res/values/colors_*.xml` theme palettes (no drawables/layouts).
- **Blockers:**
  1. `components/VerticalFastScroller.kt` + `util/Scrollbar.kt`: `ViewConfiguration` (touch slop) and `Scrollbar.kt` also reads `LocalContext`. Desktop: `LocalDensity`-derived slop / `Scrollbar` already has a cross-platform ancestry (gist-based) — 2-file edit, no logic change.
  2. `util/PagingDataUtil.kt` (the *only* file): `collectAsLazyPagingItems()`. Desktop options in order of least work: (a) depend on Cash App's multiplatform Paging (`app.cash.paging:paging-compose`) which provides the same API shape for desktop and keep the file; (b) if avoiding a new dep, replace this 1 file with a simple `collectAsState`-based list adapter and adjust call sites in `app` (32 files match the paging pattern there — prefer (a)).
  3. `i18n/Localize.kt`: `LocalContext.current.stringResource(…)` — desktop version reads the selected locale from app state (Strategy §3); the `@Composable fun stringResource(PluralsResource/…) signatures stay identical, so all 49 Compose files' call sites are untouched.
  4. Deps: drop `compose.activity` (`activity-compose`, Android) — its only used member anywhere here is `BackHandler` (1 file; desktop back handling comes from Voyager), drop `paging-runtime` (Android) per (2). `material-icons-extended`, foundation, material3, animation, `ui-util` all have Compose-Multiplatform artifacts under the same BOM.
  5. `res/values/colors_*.xml` (40 files): code references them via Android resources in theme setup (in `app`'s theme code). Desktop: generate/parse these into Compose `Color` palette objects (script conversion, one-time) — no hand edits.
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")` + Compose compiler plugin; re-root `src/main/java`; desktop copies of the 4 files in (1)–(3), plus trivial one-liners in `components/AdaptiveSheet.kt` (`BackHandler` → Voyager/desktop back handling) and `components/material/Slider.kt` (`@IntRange` annotation → drop or own annotation). Everything else — all other `components/material/*` (the forked Material3 set), icons (incl. `FlagEmoji.kt`, see `flagkit`), screens — compiles untouched. Measured exactly: **44 of 50 files need zero edits**; 6 touched files are `PagingDataUtil.kt`, `AdaptiveSheet.kt`, `VerticalFastScroller.kt`, `material/Slider.kt`, `i18n/Localize.kt`, `util/Scrollbar.kt`.

**Verdict:** *Easy — this is a Compose-Multiplatform module wearing an Android plugin; 44 of 50 files need zero edits, the other 6 are listed by name above.*

---

## `chimahon`

- **Plugins/layout:** `mihon.library` + `mihon.library.compose` + `kotlin("android")` + serialization. `src/main/java` 101 (+13 test). **Native build is first-class:** `externalNativeBuild` CMake (`src/main/cpp/CMakeLists.txt`, NDK `29.0.14206865`, `abiFilters` all 4 ABIs, targets `dictionary_core` + `word_audio_jni`), `buildConfig=true`, `consumerProguardFiles`. The `cpp/` tree contains 3,940 files because it vendors `hoshidicts/` (with its `external/glaze` library), the native-epub engine, and a SQLite amalgamation; `dictionary_core` also `add_subdirectory`s `../../../../dictionary-renderer-core` — a standalone native CMake project (`project(dictionary_renderer_core)`, **not** a Gradle module, no settings.gradle entry) with an explicit `DC_PORTABLE_RENDERER` mode ("Build the portable font and raster backend", globs `cmake/portable_renderer.cmake`) which the Android CMake already enables (`set(DC_PORTABLE_RENDERER ON)`).
- **Measured:** 114 kt; 79 import-clean; 28 files import `android.*` (81/35: `Context`×10, `Bitmap`×8, `Log`×6, `Canvas/Paint`×5/5, `Build`×4, `Uri`×4…), 13 import AndroidX (mostly Compose UI: 62 compose import lines across 11 files; non-Compose AndroidX is just `FileProvider`×1 and `Keep`×1). UniFile in 1 file; DataStore dep declared (`datastore-preferences`) but unused in source (0 api hits — `SharedPreferences` pattern matches 2 files); Coil used in 1 pattern file. Deps: `core.common`, OkHttp core, `image-decoder`, `core-ktx`, coroutines, serialization json+protobuf, Coil bundle, `preferencektx`, `compose-webview:0.33.6`, Jsoup, `subsampling-scale-image-view`, `injekt`.
- **Blockers:**
  1. *Native (the module's centre of gravity):* `renderer/DictionaryCore.kt`, `audio/WordAudioDatabase.kt`, `HoshiDicts.kt` declare `external fun`s + `System.loadLibrary("dictionary_core" / "word_audio_jni")`. The good news: the renderer core is already portable C++ (`DC_PORTABLE_RENDERER ON`, links `android jnigraphics dl log` only in the JNI glue target via `android_dictionary_fonts.cpp`/`dictionary_core_jni.cpp`). Desktop path: build the same CMake tree as a desktop shared library (`.dll`/`.so`) with a small non-Android font/bitmap glue file replacing `android_dictionary_fonts.cpp`, load via absolute path, keep all Kotlin `external fun` signatures. Budget this as a native-build task, not a Kotlin rewrite; the vendored 3,940 files compile as-is on Windows/Linux with a host toolchain (verify MSVC vs GCC/glibc assumptions in `hoshidicts`/`glaze`).
  2. *Bitmap/Canvas Kotlin (9 `Bitmap` files):* `ocr/{ImageChunking,LensClient,LensImageProcessor,OcrBitmapDecoder,OcrTextOverlayPainter}.kt`, `util/ImageEncoder.kt`, `ui/dictionary/compose/{CssFilterSupport,NativeCardDocument,NativeDrawingCommands,NativeGlossaryDocument,NativePortableDrawing,NativeRecursiveSelection}.kt` — Android `Canvas/Paint/RenderEffect` drawing. Desktop equivalent is Skia (`org.jetbrains.skia.*` via Compose Desktop) — these 12-ish files need a drawing-backend port; `NativePortableDrawing.kt` suggests a portable command-buffer design already exists (port the executor, not the commands). The dictionary *logic* files (`dictionary/**` deinflectors for ~10 languages, `deinflection`, `RevisionComparator`, etc. — the bulk of the 79 clean files) are untouched.
  3. *Anki bridges (Android-bound, deferrable):* `anki/AnkiDroidBridge.kt` (ContentResolver/Intents to AnkiDroid), `anki/AnkiWebViewBridge.kt` (`@JavascriptInterface`), `anki/AnkiApp.kt` (PackageManager) — exclude on desktop; `AnkiCardCreator`/`AnkiSentenceAudio` logic (clean parts) stays.
  4. *Small leaves:* `DictionaryRepository.kt`/`DictionaryCommitter.kt`/`DictionaryTypes.kt` (`Log`/`Base64` → `java.util.Base64`), `audio/WordAudioService.kt` (`ParcelFileDescriptor` → `File`), `widget/ImmersionWidgetSignals.kt` (check Glance coupling in desktop copy), `NativeGlossaryView.kt` (22 android imports — the module's worst file; Android `View`/`ClipboardManager`/`Intent` — desktop copy is a Compose composable using Skia canvas + desktop clipboard API).
  5. Deps to drop on desktop: `compose-webview` (Android WebView wrapper — used by dictionary card rendering? if so, desktop needs JCEF behind the same call sites, defer), `subsampling-scale-image-view`, `image-decoder`, `preferencektx` (route through `core/common`'s desktop `PreferenceStore`), `core-ktx`. Coil bundle: keep (desktop Coil) but fetcher code is in `app`.
- **Minimal conversion:** `kotlin("multiplatform")` + `jvm("desktop")` + Compose; re-root `src/main/java`; exclude the AnkiDroid/WebView-bridge files; desktop copies for the OCR/native-drawing cluster (~12 files) + `NativeGlossaryView`; replace `externalNativeBuild` with a host-CMake build producing `dictionary_core`/`word_audio_jni` desktop libraries (buildSrc task or documented manual step — least work is an external CMake invocation from Gradle, not a Kotlin/Native rewrite).

**Verdict:** *Medium — pure-Kotlin dictionary logic (~79 files) ports free; the cost is concentrated and honest: one portable-C++ native build + Skia drawing executor for ~12 files + deferring AnkiDroid/WebView bridges.*

---

## `presentation-widget`

- **Plugins/layout:** `mihon.library` + `mihon.library.compose` + `kotlin("android")`. `src/main/java` 12 files. Deps: `core.common`, `domain`, `presentationCore`, `i18n`, `compose.glance` (`glance-appwidget:1.1.1`), `material:1.13.0`, `kotlinx.immutables`, Coil core, `api(injekt)`.
- **Measured:** 12 kt; 11 files import Glance (89 non-Compose-AndroidX lines/41 distinct — `GlanceAppWidget`, `GlanceAppWidgetReceiver`, `ImageProvider`, `LocalContext`…), 7 import `android.*`, 8 import Compose proper. 23 res files (widget layouts/preferences XML).
- **Blockers:** total, by design: every file implements Android home-screen widgets (`UpdatesGridGlanceWidget`, `…Receiver`, `WidgetManager` with `AppWidgetManager`). There is no desktop surface for this module to target.
- **Minimal conversion:** **do not convert.** Exclude the module (and its Gradle project) from the desktop build; in `app`'s desktop copy, remove/stub the two touchpoints (`WidgetManager` refresh calls after library updates, widget-settings screen). If desktop widgets are ever wanted, that is new work (tray/second-window), not a port.

**Verdict:** *Skip — exclude from the desktop build entirely; ~2 call-site stubs in `app` are the entire cost.*

---

## `flagkit`

- **Plugins/layout:** `mihon.library` + `kotlin("android")` only. Zero Kotlin/Java files; 254 vector drawables under `src/main/res/drawable/{ad,ae,…}.xml` + manifest. Sole consumer found in `app`: `eu/kanade/domain/extension/interactor/GetExtensionLanguages.kt`, which maps language→`R.drawable.<cc>` ints and renders via `painterResource`.
- **Blockers:** Android `R.drawable`/`painterResource(androidx)` resource linking — meaningless for a resource-only module on desktop JVM.
- **Minimal conversion (least work):** **drop the module.** `presentation-core` already ships `tachiyomi/presentation/core/icons/FlagEmoji.kt` (`FlagEmoji.getEmojiLangFlag(lang)`/`getEmojiCountryFlag(cc)`, pure Compose, zero resources) which renders the same flags as regional-indicator emoji. The desktop copy of `GetExtensionLanguages.kt` swaps its `when(lang) -> R.drawable.*` table for `FlagEmoji.getEmojiLangFlag(lang)` — one file, and arguably a fidelity *loss* (vector flag vs emoji glyph) to decide consciously. Alternative if vector fidelity matters: generate Compose `ImageVector`s from the 254 XMLs by script (mechanical, but strictly more work than emoji).

**Verdict:** *Skip the module; reuse `FlagEmoji` (already in `presentation-core`) in the one consumer file. Do not port 254 drawables.*

---

## `chimahon-local-ocr`

- **Plugins/layout:** `mihon.library` + `kotlin("android")`, CMake external native build (NDK `29.0.14206865`, `src/main/cpp/CMakeLists.txt`, C++17). 3 Kotlin + 2 Java files: `LensEngine.kt`, `LensResponseParser.kt`, `PaddleOcrEngine.kt`, `com/google/android/libraries/lens/ondevice/nativeapi/{OnDeviceEngineNativeApi,LodeSplitRegistry}.java`. Deps: `chimahon`, `presentation-core`, `domain`, coroutines, Compose foundation/material3.
- **Measured:** 5 files; 4 import `android.*` (14/5: `Log`×4, `Context`×3, `Bitmap`×3, `Build`×2, `SystemClock`×2); 0 AndroidX; 2 files declare JNI (`external fun` ×2 — the Google Lens on-device engine native API). The CMake builds only `lens_asset_init` (a shim that `dlopen`s the proprietary `liblens_ondevice_engine_play_ml.so` — an Android `.so` — and patches its MediaPipe `AssetManager` singleton via GOT patching; links `log`/`android`).
- **Blockers:** fundamental, not syntactic: the engine is a proprietary Android Lens/MediaPipe binary + Paddle (via Android natives). No source-level port exists; a desktop equivalent means tesseract/ONNX-runtime OCR behind `LensEngine`/`OcrEngine` interfaces defined in `chimahon` — new implementation work, explicitly out of "recompile as-is" scope.
- **Minimal conversion:** exclude the module from the desktop build (the `app` build already treats it as optional — `hasLocalOcr` guards its inclusion in `settings.gradle.kts:87-90` and `HAS_LOCAL_OCR` BuildConfig). `app` desktop copy keeps the `OcrEngine` interface from `chimahon` with a stub/no-op or external-process engine later.

**Verdict:** *Defer/exclude — keep the `OcrEngine` seam in `chimahon`, drop this module from v1 (codebase already treats it as optional).*

---

## `app`

- **Plugins/layout:** `mihon.android.application` + `mihon.android.application.compose` + `kotlin-parcelize` + serialization + `aboutLibraries` (`13.2.1`, offline mode) + `ben-manes.versions`. `src/main/java` 1,593 kt (packages: `eu.*` 1,228, `exh.*` 144, `chimahon.*` 111, `mihon.*` 110), `src/debug/java` 3 (dictionary benchmark harness), `src/test` 28 (5 java + 23 kotlin). `buildFeatures { viewBinding = true; buildConfig = true; aidl = true }`, 4 build types + ABI splits, NDK `29.0.14206865`, custom sourceSets for the dictionary harness. Manifest declares **20 activities, 7 services, 8 receivers, 2 providers**. Resources: 251 files (`drawable` 121, `layout` 29, `anim` 13, `xml` 11, mipmaps…, `values` 12). Assets: 8 files (`aniyomi.lua`, `js/vendor/{cheerio,protobuf}.js`, `lapis/*` Anki card templates).
- **Measured:** 1,624 kt; 498 files import `android.*` (1,381 lines/179 distinct — `Context`×282, `Uri`×80, `Application`×75, `Build`×67, `Intent`×63, `Bitmap`×41…); 347 files import non-Compose AndroidX (1,006/232 — `BackHandler`×56, `ContextCompat`×37, `PreferenceManager`×22, `CoroutineWorker`×21, `NotificationCompat`×21, `ActivityResultContracts`×18…); 708 files import Compose (11,720 lines). Pattern counts: Voyager in 294 files (283× `LocalNavigator`, 280× `currentOrThrow`, 136× `StateScreenModel`/`rememberScreenModel` — the *entire* navigation layer), Injekt in ~490+ files (`uy.kohesive.injekt.Injekt`/`api.get` — repo-wide 653 files import it, 3,117 occurrences of the word), `MR.strings` 474 files/3,453 occurrences, `R.drawable` 101 files/369, `LocalContext` 187 files/438 occurrences, `WorkManager` pattern 39 files, `WebView` pattern 78–79 files, `AndroidView` 32 files, ViewBinding inflate 17 files, Parcelize 6 files, Coil in 52 files (repo-wide Coil imports: `AsyncImage`×29, `ImageRequest`×29, `asDrawable`×28…), UniFile in 41 files, Paging pattern 32 files, Glance 14 files, `LocalUriHandler` 24 files, `LocalConfiguration` 25, `LocalDensity` 38, `LocalLifecycleOwner` 8.
- **Entry points (all Android, all replaced — not ported):** `eu/kanade/tachiyomi/App.kt` (`Application` + `Configuration.Provider` for WorkManager, Coil `SingletonImageLoader` setup, `patchInjekt()`), `ui/main/MainActivity.kt` (`ComponentActivity`, splash screen, edge-to-edge, `Navigator` host), `di/AppModule.kt` (Injekt module: `addSingleton<Context>(app)`, both `AndroidSqliteDriver`s, Coil setup), `di/PreferenceModule.kt` (`AndroidPreferenceStore(app)` + ~20 `*Preferences`), plus `SYPreferenceModule.kt`.
- **Blockers, by subsystem:**
  1. *WorkManager (20 worker classes, 39 files):* `LibraryUpdateJob`, `DownloadJob`, `AnimeDownloadJob`, `NovelDownloadJob`, `BackupCreateJob`, `BackupRestoreJob`, `MetadataUpdateJob`, `NovelUpdateJob`, `AnimeLibraryUpdateJob`, `SyncDataJob`, `AppUpdateJob`, `ModelUpdateJob`, `OcrJob`, `DictionaryUpdateJob`, `EHentaiUpdateWorker`, `DelayedTrackingUpdateJob`, `DelayedAnimeTrackingUpdateJob`, + `WorkerInfoScreen`. Each is a `CoroutineWorker` whose `doWork()` body is ordinary suspend logic. Least work: introduce a desktop shim with the same type names (`androidx.work.*` mini-API — `WorkManager.getInstance().enqueueUniqueWork(OneTimeWorkRequestBuilder<…>.build(), ExistingWorkPolicy…)`, `CoroutineWorker` base class executing `doWork()` on a `CoroutineScope(Dispatchers.IO)`, `Constraints`/`NetworkType` accepted-and-ignored, `ForegroundInfo` → no-op) in the *app* desktop source set; 20 job files compile unchanged against it. Losing OS-level scheduling/Doze semantics is irrelevant on desktop; periodic work becomes an in-process loop (lost on exit — acceptable v1, note it).
  2. *Notifications:* `NotificationCompat`×21 + `Notifications` helper + per-job notifiers (`NovelDownloadNotifier` etc. use `context.notificationManager`). Desktop: no-op shim class with the same builder surface used (title/text/channel ignored) or JNA tray notifications later. Call sites unchanged.
  3. *Voyager navigation (294 files):* keep Voyager if the `1.1.0-beta03` desktop artifacts resolve (it is a Compose-Multiplatform library; `Navigator`/`TabNavigator`/`StateScreenModel` are UI-toolkit-agnostic concepts). **Verify this one pin first** — it is the riskiest assumption in the app port. Fallback if artifacts are Android-only at this version: bump Voyager or vendor a minimal `Navigator`/`ScreenModel` source shim (the app uses `LocalNavigator.currentOrThrow`, `rememberScreenModel`, `screenModelScope` — a small, well-defined surface). Either way, `Screen`/`ScreenModel` *classes* (the logic) are untouched; only the host changes (`MainActivity` → Compose Desktop `Window { Navigator(…) }`).
  4. *Injekt (653 files repo-wide):* pure-JVM locator — works on desktop JVM as-is. `AppModule`/`PreferenceModule` are rewritten only where they touch `Context`/`AndroidSqliteDriver`/`AndroidPreferenceStore`/`ContextCompat.getMainExecutor` (the desktop `AppModule` registers `JdbcSqliteDriver`s, the properties-backed `PreferenceStore`, and File-typed storage roots instead of `Context`). Every `Injekt.get<T>()` call site is untouched.
  5. *Coil custom fetchers/decoders (52 app files, `data/coil/*`):* `MangaCoverFetcher`, `AnimeCoverFetcher`, `BufferedSourceFetcher`, `TachiyomiImageDecoder`, `*Keyer`s… implement Coil's `Fetcher`/`Keyer`/`Decoder` against Android `Bitmap`/`Drawable` (`coil3.asDrawable`×28, `allowRgb565`, `allowHardware`). Coil 3 core/`AsyncImage` transfer to desktop (Skia `ImageBitmap`); the custom fetchers need Skia-based decode (`Image.makeFromEncoded`) — rewrite the `data/coil` package (~10 files) against the same Coil interfaces, feed it `ByteArray` sources from `core/common`'s OkHttp layer. `SingletonImageLoader` setup in `App.kt` moves to the desktop entry point with `OkHttpNetworkFetcherFactory` kept (pure JVM) and `SvgDecoder` kept (multiplatform).
  6. *WebView (78–79 files):* browser screens (novel `NovelWebViewScreen`, source login/Cloudflare flows), `AndroidView`-embedded WebViews (32 files). Desktop: JCEF (Java Chromium Embedded) behind the same screens is *new integration work* — exclude WebView-dependent screens from v1 (they are leaf screens; navigator graph still compiles if the `Screen` classes are excluded together with their nav-graph references in `MainActivity`'s replacement host — budget this exclusion carefully, it touches the root nav graph file).
  7. *Android-only AAR surface (transitive via build file):* MPV (`libmpv`/ffmpeg-kit/torrentserver/cast/media-router/mpv-config), Shizuku, `conscrypt-android` (TLS for old Android — desktop JDK TLS suffices), `sqlite-android` (requery), `subsampling-scale-image-view` + `image-decoder` (reader zoom — desktop reader needs a Compose zoom surface; the *page loading* logic in `ui/reader/loader/*` is largely file/UniFile-based and ports with the UniFile shim), image-cropper, PhotoView, FlexibleAdapter, RecyclerView/ViewPager/AppCompat/Biometric/SplashScreen/ProfileInstaller, ZXing-embedded (camera QR — desktop: ZXing core `javase` exists, keep the decode logic, drop the Android scanner UI), Firebase (present in catalog/root plugins, `apply false` — not actually applied to `:app`; nothing to do), LeakCanary plumber (drop), AboutLibraries Android plugin (drop; About screen uses a static list on desktop), Glance widgets (§presentation-widget), `kotlin("plugin.parcelize")` (6 files use `@Parcelize` — desktop copies drop the annotation/plugin; objects pass in-memory, actually *simpler*).
  8. *Resources:* `R.string` 24 files/212 occ (migrate to `MR.strings` — mechanical), `R.drawable` 101/369 (Compose `painterResource` has no desktop `R`; map the ~121 drawable XMLs to Compose resources/`ImageVector`s by script, mipmaps→window icon only), 29 `layout/*.xml` + ViewBinding in 17 files (the remaining Android-View screens — these are the pre-Compose dialogs/activities; exclude or rewrite individually), `aidl = true` (drop; check which `.aidl` — Shizuku-related, goes with it).
  9. *Context everywhere (439 files mention `Context`/`LocalContext` pattern; 187 files/438 occ of `LocalContext`):* the desktop `AppModule` cannot hand out an Android `Context`. Practical approach per Strategy §3: most files use `LocalContext.current` to reach (a) `stringResource` → becomes moko JVM shim, (b) `filesDir`/`cacheDir` → becomes an app-data-dir `File` singleton (introduce `eu.kanade.tachiyomi.util.system.AppDirs` or reuse `StorageManager` roots — call-site edits in the affected files, measured as the `Environment/externalStorage` pattern: 64 files), (c) `contentResolver`/`Intent`/`startActivity` → those files are in the WebView/share/open-externally cluster; desktop copies use `java.awt.Desktop`/`ProcessBuilder` or are excluded. This is the app's long tail, not a single fix — budget per-file triage of the 498 `android.*` files, of which the script shows the top imports are heavily concentrated (`Context`, `Uri`, `Application`, `Build`, `Intent` = ~510 of 1,381 lines).
- **Minimal conversion (shape):** new Gradle module (e.g. `:app-desktop`) with `org.jetbrains.compose` application plugin, depending on all converted library modules; `desktopMain` source set re-roots `../mihon/app/src/main/java` with exclusions for: `App.kt`, `MainActivity.kt`, `ui/main/*` Android activities, `data/coil/*` (rewritten copies), WebView screens, Glance/widget glue, MPV/player UI cluster (77 files pattern-match `mpv|ffmpeg|litert|shizuku` — player *logic* in `domain` stays, Android MPV shell excluded), backup/restore *Android* notification glue (logic in jobs stays). New `main.kt` (Compose `application { Window { Navigator(HomeScreen) } }`, desktop `AppModule` wiring, Coil desktop loader, WorkManager shim registration). `di/PreferenceModule.kt` → desktop copy wiring `JvmPreferenceStore` + identical `*Preferences` constructions. BuildConfig fields (`COMMIT_SHA` etc. from `app/build.gradle.kts`) regenerated by a desktop equivalent or hard-coded in v1.
- **Untouched (the prize):** all `domain` interactors' implementations in `app` (`eu/kanade/domain/*`, `eu/kanade/tachiyomi/data/*` logic excluding coil/notifications), all `presentation/*` Compose screens that are pure Compose (the majority of the 708 Compose-importing files), `exh/*` logic, reader *logic* (page loaders, parsers), backup create/restore logic inside the Job classes, tracker/network/download engines. Realistically ~900–1,100 of 1,624 files compile with zero edits once the shims (WorkManager-API, notifications, UniFile, PreferenceStore, Localize) and re-rooting exist; the remaining are the enumerated clusters above.

**Verdict:** *Hard but mostly mechanical — do not port `:app` in place; create `:app-desktop`, re-root sources, and spend the effort on 5 shims (Worker-API, notifications, Coil-Skia fetchers, Localize/Context-dirs triage, Voyager-host) plus exclusions (WebView, MPV shell, widgets). The domain/presentation logic — the actual product — is already Compose/JVM-shaped. First spike: verify Voyager 1.1.0-beta03 desktop artifacts and Coil 3.5.0 desktop fetchers before committing the schedule.*

---

## Ranked conversion order (dependencies first, least risk per step)

| # | Module(s) | Why here / gate it unlocks |
|---|---|---|
| 0 | **buildSrc conventions** (`mihon.jvm.library[.compose]`) | Tooling prerequisite; nothing compiles without it. Also the Voyager-desktop-artifact + Coil-desktop + moko-JVM spikes (30-min checks that de-risk steps 5, 9, 12). |
| 1 | **`i18n`, `i18n-ank`, `i18n-kmk`, `i18n-sy`** | Zero deps, zero code. Validates moko JVM generation end-to-end. |
| 2 | **`core/common`** | Everything depends on it. Deliver its 3 shims here: `JvmPreferenceStore`, file-backed `UniFile`, desktop `Localize`. Exclusions: WebView×4, torrentserver×5, QuickJS engine (defer), `ImageUtil` (Skia decision). |
| 3 | **`source-api`** | Depends on step 2 types; add `desktopMain` (`PreferenceScreen` actuals, `RxExtension`). Fix the 12 commonMain Android-type leaks. |
| 4 | **`core-metadata`** | Depends on `source-api`; trivial xmlutil variant swap. Do immediately after 3 while it's cheap. |
| 5 | **`domain`** | 352/361 clean; `StorageManager` desktop variant + paging-common swap. Unlocks `data` and `source-local`. |
| 6 | **`core/archive`** | libarchive→Commons Compress rewrite of 3 files (independent of 5). `source-local` needs it. |
| 7 | **`data`** | SQLDelight KMP + `sqlite-driver` (driver injected from app later); exclude LiteRT panel file. Biggest single "free" win (116 SQL files untouched). |
| 8 | **`source-local`** | 8 desktop actuals over the UniFile shim (steps 2+6 done). |
| 9 | **`presentation-core`** | Compose port; `PagingDataUtil` decision (Cash Paging vs shim) gates the app's browse screens. |
| 10 | **`chimahon`** (Kotlin parts) | Dictionary logic ports at step 2's pace; native `dictionary_core` desktop build + Skia drawing executor are a parallel native track — start the CMake host-build spike early (step 0.5) because it's the long pole. |
| 11 | **`app` (new `:app-desktop`)** | Last, depends on all above. WorkManager/notifications shims, Coil-Skia fetchers, Voyager host, entry-point rewrite; exclusions for WebView/MPV/widgets/camera. |
| — | **`presentation-widget`, `flagkit`, `chimahon-local-ocr`** | **Never converted** (excluded): Glance widgets (no desktop surface), flag drawables (→ `FlagEmoji` in the 1 consumer), Lens OCR (proprietary Android binary; keep `OcrEngine` seam in `chimahon`, stub engine in app). |

**Critical-path note:** the two schedule risks are not Kotlin at all — they are (a) the host (Windows/Linux) CMake build of `chimahon`'s portable renderer + `hoshidicts` (3,940 vendored files, already built with `DC_PORTABLE_RENDERER ON` for Android, so a host build is plausible but unverified until tried), and (b) Voyager `1.1.0-beta03` desktop artifact availability. Spike both at step 0 before promising dates for steps 10–11.

## Least-work verdict roll-up

- **Free / near-free (re-root + target line):** `i18n*` (×4), `core-metadata`, and ~95% of `domain` (352/361 import-clean), ~90% of `data` (69/87 import-clean, plus driver swap in `app`), 44/50 of `presentation-core`.
- **Shim-unlocked (same-FQCN desktop shims, call sites untouched):** `core/common` (PreferenceStore/UniFile/Localize), `source-local` (UniFile in expect signatures), `domain.StorageManager`.
- **Small real rewrites:** `core/archive` (Commons Compress, 3 files; PDF deferred), `source-api` (12 type-leak files + `PreferenceScreen` actual), `chimahon` drawing executor (~12 files → Skia), `app/data/coil` fetchers (~10 files → Skia).
- **Excluded by design:** `presentation-widget`, `flagkit`, `chimahon-local-ocr`, WebView screens, MPV/Android player shell, Shizuku/cast/torrent Android glue, AboutLibraries/leakcanary/firebase-android.
- **No-rewrite-needed surprises:** Injekt (pure JVM — keep the exact pin), RxJava 1, OkHttp/OkIO/Jsoup, kotlinx-serialization (JSON/protobuf; XML needs the `core` vs `core-android` artifact swap), SQLDelight generated code + all 116 `.sq`/`.sqm` files, Coil core (only custom fetchers are Android-bound), Voyager *sources* (only its artifact variants need verification).

*Nothing under `F:\sohil\github\mihon` was modified for this audit; all counts were produced by reading the tree.*
