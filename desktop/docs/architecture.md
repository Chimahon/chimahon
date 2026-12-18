# Current architecture (as built)

This page records the design **as it stands now (2026-12-18)**, replacing earlier
planning/audit guesses where they conflict. Historical analysis stays in
[module-audit.md](module-audit.md), [reader-deep.md](reader-deep.md),
[reader-port-methods.md](reader-port-methods.md), and
[native-packages.md](native-packages.md); measured outcomes are in
[test-results.md](test-results.md). Read [constraints.md](constraints.md)
first for the least-work doctrine.

## Product shape

- **Runtime:** JVM 17 / Compose Multiplatform Desktop (`2026-12-18`). The runnable module is
  `:apprun` (`desktop/apprun/`), which compiles the **real** Chimahon app and shared modules
  directly from `mihonDir()` (`<repo-root>/` by default, or `-PmihonDir` / `CHIMAHON_MIHON_DIR` —
  no copies, upstream code never edited) at JVM target 17, plus desktop leaves under
  `apprun/src/jvmMain`, `GenDesktopStubsTask` (`build/generated/desktop-stubs`), module
  `desktopMain/` overrides, and the `:desktopand` Java runtime-leaf module (`479` compiled classes).
- **Boot & DI (verbatim `AppModule` / `SourceManager`):**
  `desktop/DesktopBoot.kt` imports upstream `PreferenceModule`,
  `AppModule(application)`, `DomainModule`, `AnimeDomainModule`,
  `KMKDomainModule`, `SYPreferenceModule`, and `SYDomainModule` in `App.onCreate`
  order and hosts the real `HomeScreen` (starting on **Library**) in
  `TachiyomiTheme`. Duplicated `DesktopAppModule.kt` and
  `DesktopSourceManager.kt` were deleted after providing a JDBC-backed
  `app.cash.sqldelight.driver.android.AndroidSqliteDriver` over `JdbcSqliteDriver`.
- **Fast startup (`1546ms` cold `VerifySuite`):** `ResourceTable` defers
  drawable ID reflection scans until first use (`ensureDrawableIds()`),
  `ExtensionLoader` caches `cachedSources` metadata in `meta.json`
  for lazy extension initialization, and `DesktopBoot` checks
  `ExtensionStoreRepository` asynchronously (`Dispatchers.IO`).

## Images / Coil (covers)

- **Reuse, don't fork:** `DesktopBoot` calls the real
  `eu.kanade.tachiyomi.App().newImageLoader(application)` and installs the
  result with `coil3.SingletonImageLoader.setUnsafe(loader)`. All of
  Chimahon's fetchers/keyers/decoders (network, `TachiyomiImageDecoder`,
  `SvgDecoder`, `BufferedSourceFetcher`, `MangaCoverFetcher` /
  `AnimeImageFetcher` / `PagePreviewFetcher`, `MangaCoverKeyer` / `MangaKeyer`)
  are therefore registered verbatim.
- **Patching:** JVM Coil needs Android-signature bridges so code compiled
  against the Android artifacts links on the JVM runtime. `PatchCoilJvm`
  (in `desktop/buildSrc`) generates `coil-core-jvm-patched.jar` /
  `coil-jvm-patched.jar`: `ImageRequest` / `ImageLoader` `Builder(Context)`
  ctors, `SingletonImageLoader.get(Context)`, `Options.getContext()` Android
  getter, `MemoryCache$Builder` `maxSizePercent(Context, ...)` overloads,
  `BitmapImage(Bitmap, boolean)` / `getBitmap()` Skia bridges, and a generated
  `ImageRequests_androidKt` (`crossfade` delegates to JVM
  `ImageRequests_nonAndroidKt`, Android-only flags are no-ops). In the same way,
  `PatchMokoJvm` + `desktopand.MokoBridge` bridge MOKO `resources-android` compile
  signatures onto the real `resources-jvm` bundles at runtime.
- **Headers / User-Agent (matches Android):**
  `NetworkPreferences.defaultUserAgent()` (key `default_user_agent`,
  user-editable in Settings → Advanced) is the single source.
  `HttpSource.headersBuilder()` seeds `User-Agent` from it,
  `NetworkHelper.defaultUserAgentProvider()` reads it, and
  `UserAgentInterceptor` only fills requests without a UA. Desktop seeds
  `Mihon/0.19.0` **only when unset** (`isSet()` guard). User-chosen custom UA
  values are preserved and honored everywhere; no source is special-cased.
- **Runtime leaves it links against:** see §E in [stub-registry.md](stub-registry.md)
  (ActivityManager/MemoryInfo, Bitmap/Color/Rect, `tachiyomi.decoder` ImageIO
  shims, AsyncTask, SparseBooleanArray, `Resources.getSystem()`, `Settings.Global`,
  desktop `CbzCrypto`).

## Reader (real Chimahon viewers hosted on desktop)

- **Single behaviour funnel:** `ReaderViewModel` (`SavedStateHandle`) is
  instantiated by `apprun/.../desktop/reader/DesktopReaderScreen.kt`;
  `init(mangaId, chapterId, page)` loads manga/source/chapter
  list/`ChapterLoader` just as `ReaderActivity` does, and all page changes go
  through `onPageSelected(page, currentPageText, hasExtraPage)`.
- **Real viewers:** `ReadingMode.toViewer` constructs `R2LPagerViewer` /
  `L2RPagerViewer` / `WebtoonViewer`. `DesktopHostReaderActivity.kt` supplies
  the `ReaderActivity` surface compiled in place of the Android activity shell.
  `PagerViewerAdapter` / `PagerPageHolder` / `ReaderPageImageView` and the real
  SSIV fork render unmodified.
- **Skia rendering:** `desktopand.ViewHooks.render(root, skiaCanvas, w, h)`
  draws the Android view hierarchy directly onto Compose's live Skia canvas.
  `android.graphics.Canvas` and `Bitmap` are Skia-backed.
- **DPI:** `DisplayMetrics` initializes from AWT screen scale/bounds and updates
  on resize before measuring.
- **Real presentation & input:** `ReaderAppBars`, `ReaderPageIndicator`,
  `ReaderSettingsDialog`, `ReadingModeSelectDialog`, `OrientationSelectDialog`,
  `ChapterListDialog`, and page actions render VM state above the Skia surface;
  pointer/wheel events translate into `MotionEvent` through `dispatchTouchEvent`.

## Dependency resolution, background jobs, & bundle audit

- **Catalog-resolved dependencies:** all machine-local jar directories and
  pre-migration dev scratch builds have been deleted.
  Dependencies resolve through `<repo-root>/gradle/*.versions.toml` plus `desktop/gradle/desktop.versions.toml` (`desktopLibs`) with `buildSrc`
  `AarToJar` and KMP JVM variant matching.
- **Background jobs (`DesktopWorkManager` + `PatchWorkJvm`):**
  `PatchWorkJvm` rewrites `androidx.work.WorkManager$Companion` to delegate to
  `desktop.work.DesktopWorkManager` and patches `CoroutineWorker.setForeground`
  / `setProgress` as no-ops (avoiding missing `androidx.concurrent.futures.ListenableFutureKt`).
  `DesktopWorkManager` runs `CoroutineWorker.doWork()` on `Dispatchers.IO`,
  backed by `ConnectivityManager`, `WifiManager`, `StatFs`, `Process`,
  `Binder`, `AppOpsManager`, `Notification$Builder`, `NotificationManager`,
  `Icon`, `Shader`/`BitmapShader`, and `PorterDuff` leaves.
- **Direct `:desktopand` compilation & ASM linkage gate (zero Robolectric):**
  `org.robolectric:android-all` (`desktopLibs.androidFrameworkStubs`) has been
  removed from all desktop modules and `desktop.versions.toml`. All desktop
  modules compile directly against `:desktopand`'s `bridgeApiElements`
  (`apiJar`, exposing `android/**`, `dalvik/**`, `javax/microedition/**`,
  `org/json/**`, and `desktopand/**` while keeping runtime-only `androidx/**`
  and `tachiyomi/**` overrides off compile classpaths so full AndroidX/decoder
  AAR signatures are not shadowed). `CheckAndroidLinkageTask` (`buildSrc`,
  registered as `:apprun:checkAndroidLinkage` and wired into `check`,
  `prepareRelease`, `desktopRun`, and `desktopShow`) scans all `18,141` compiled
  app + project module classes via ASM 9.8 against `:desktopand` (`479` classes)
  and fails the build on any missing `android.*`/`dalvik.*`/`javax.microedition.*`
  class, method, or field (`0` gaps).
- **Standalone build & measured bundle size (`183.96 MB` unpacked incl. bundled JRE + natives, §§47–57):**
  - `:apprun:prepareRelease` writes [chimahon-desktop](file:///F:/sohil/github/mihon-desktop/desktop/apprun/build/release/chimahon-desktop), and `:apprun:installDesktop` syncs [desktop/build/install/chimahon-desktop](file:///F:/sohil/github/mihon-desktop/desktop/build/install/chimahon-desktop)
    (`chimahon.bat` / `chimahon.sh` prefer the bundled trimmed `jre/` (47.71 MB, JDK `jlink`), else `JAVA_HOME`/PATH;
    `app/` is a single compressed `app.jar` (`38.01 MB`, was 90.28 MB loose), `lib-first/` `1.71 MB`,
    `lib/` `83.36 MB` (sqlite-jdbc stripped to Windows/Linux x64/aarch64 natives;
    includes vendored dex2jvm, 392 KB, for APK-only extension repos — §55, `mp3spi`/`vorbisspi`/`concentus` for word audio, plus `datastore-android` for `NovelReaderSettings`),
    allowlisted jars closure-trimmed by `:apprun:trimLibJars`), `native/` `10.97 MB`
    (`dictionary_core.dll` `8,774.0 KB` — renderer + hoshi lookup + EPUB engine; `word_audio_jni.dll` `1,342.2 KB` — SQLite amalgamation lookup; `chimahon_screenai_jni.dll` `1,058.6 KB` — ScreenAI JNI loader; `libwinpthread-1.dll` `55.0 KB`),
    `res/` `2.20 MB`. No `transpiler/` and no Rhino jar ship anymore (direct JVM extensions, §44).
    Launchers pass `-Djava.library.path` at `native/` (§50).
  - Cleanup applied (§§45–46): unused upstream `mihon.*` convention plugins/buildlogic deleted from `buildSrc`;
    version catalogs single-sourced from `mihon/gradle/*.versions.toml` (desktop additions live in `desktopLibs`);
    `src/shims` + `src/stubs` merged into `:apprun` `jvmMain`; `R`/`BuildConfig`/ViewBinding stubs now generated
    by `GenDesktopStubsTask` from `mihon/` resources/layouts; mobile APK installer chain excluded
    (single `DesktopAnimeExtensionInstaller` leaf instead).
  - Packaging findings (§46–47):
    - **Applied in §47:** `:apprun:trimLibJars` closure-trims allowlisted jars to app-reachable classes
      (byte-scan edges + descriptor pattern + polluted-token recovery + inner/outer fixpoint;
      `material-icons-extended-desktop` 36.02 MB → 0.68 MB), and Android-variant duplicate jars
      (guava-android, compose `runtime.jar`, `paging-common`, navigationevent) plus the dead
      `android-image-cropper` jar are dropped. Deterministic per-jar trimming instead of whole-app R8
      (extensions load reflectively against the host API surface).
    - Exclude `moko` transitives `icu4j` (`13.89 MB`) and `batik` +
      `xmlgraphics-commons` (`3.88 MB`): **ICU done in §49** — its only use was MOKO plural
      selection; `PatchMokoJvm` now routes it to `desktopand.PluralKeyword` (hand CLDR integer
      rules, 2948/2948 keyword-identical to ICU4J; `java.text.PluralFormat` does not exist in the
      JDK). Batik still **rejected as-is** — `javap` shows `ImageResource` rasterizes `.svg`
      via Batik; closure-trimmed to the reachable subset in §50 (full exclusion would still
      need a Coil-SVG rewrite of `readSvg`).
      Move remaining mobile-only SDKs to `compileOnly` (`5.24 MB`): deferred, needs dedicated
      runtime verification (SDK-touching screens may link them). Cutting the remaining compose
      fat further requires release-only R8 (`r8-9.1.29` in CI so dev builds stay fast).
    - **Bundled `jlink` runtime (applied, §44):** `:apprun:generateJlinkRuntime`
      builds a trimmed runtime from the build JDK (`13` modules incl.
      `java.prefs`, `--strip-debug --compress=zip-6 --no-header-files --no-man-pages`)
      at **`47.71 MB` raw**; launchers prefer `jre/bin/java` when present, so
      Windows/Linux installs need no user-installed Java.

## Extensions (direct JVM loading; TeaVM/Rhino removed)

- **Install flow (generic, no per-extension code):** Keiyoushi repo seeded
  via real `AddExtensionStore`; real Extensions screen lists the catalogue;
  desktop `ExtensionInstaller` downloads the JAR (derived from repo `apkUrl`:
  `.apk` → `.jar`) directly into `filesDir/exts/<pkgName>/` as `source.jar`,
  extracts its resources, caches the icon, and writes `meta.json`. No
  transpilation, no JS engine, no child processes.
- **Extension installer/loader bugs fixed (§42):**
  1. `DesktopExtensionInstaller.stripSourceIdSuffix` strips the synthetic
     `-${sourceId}` suffix appended by `GetExtensionsByType` before writing
     `meta.json`, downloading `.jar`, and firing install broadcasts (and
     `DesktopExtensionLoader` migrates legacy suffixed bundle folders on load),
     so installed extensions match repo `pkgName` and disappear from Available.
  2. `DesktopExtensionLoader` sets `isShared = true` so installed desktop
     bundles do not show the mobile `"Private"` badge.
- **Direct JVM loading (implemented, §44):** `DesktopExtensionLoader` mirrors
  upstream Android instantiation in-process — parse the jar's
  `AndroidManifest.xml` for `tachiyomi.extension.class`, load it with a
  child-first-preferring parent-shared `URLClassLoader` (app `source-api`
  classes win via the parent), invoke the no-arg constructor, and collect
  `Source` / `SourceFactory.createSources()` results (e.g. MangaDex's
  `keiyoushi.source.Generated` → 62 sources). Keiyoushi `extensions-lib`
  probes optional 1.6 APIs at runtime via `Class.getMethod(...)`, so unpatched
  upstream `mihon/source-api` suffices — the TeaVM-only `source-api-patched.jar`
  shims are gone. `JsSource`/`ExtensionBridge`/Rhino and the bundled
  `transpiler/` were deleted; installs are download-only (~1s vs 17–30s),
  extension bundles stay at raw `source.jar` size, and `ConfigurableSource`
  settings work natively. Trust model matches Android Mihon (full-process JVM
  code from the repo the user subscribed to). Anime factories are logged and
  skipped by the manga loader for now.

## Non-manga subsystems status (2026-12-18)

- **Novels (`237` files in `mihon/`):** `dictionary_core` includes `native_epub` + `native_epub_jni.cpp` (`android/log.h` shim); `androidx.datastore:datastore-android:1.3.0` supplies `DataStoreFile` for `NovelReaderSettings`; `DesktopNovelReaderScreen` + `DesktopNovelVoyagerScreen` host upstream `ReaderScreen` and `OcrLookupPopup`, routed from `Main.kt` (`ActivityStarter` + `noveldir:`) through `ScrollView` / `HorizontalScrollView` / `AndroidView` / `ViewHooks`.
- **Dictionary & Word Audio (`290` files in `mihon/`):** `dictionary_core` compiles `hoshidicts` + `dictionary-renderer-core` portable renderer + host font enumeration; `word_audio_jni` compiles `word_audio_desktop.cpp` against `desktop_sqlite_amalgamation` (`chimahon/src/main/cpp/sqlite/sqlite3.c`), paired with desktop `ParcelFileDescriptor` and in-process `android.media.MediaPlayer` (`javax.sound.sampled` + `mp3spi` + `vorbisspi` + `concentus`).
- **OCR (`75` files in `mihon/`):** `GenDesktopStubsTask` sets `HAS_LOCAL_OCR = true`; `DesktopModelDownloader` downloads/imports `v2.9` platform zips (`screenai-<platform>.zip` with Chromium `gocr/gocr_models/` multiscript assets, `paddle-ocr-<platform>.zip`) with floating `ToastHooks` / `DesktopToastOverlay` notifications; `DesktopReaderScreen` wires full reader OCR controls (`ReaderAppBars` OCR button/source menu, `OcrProgressHud`, `OcrRegionSelector`, `OcrSelectionPanel`, `OcrSearchDialog`, `OcrLookupPopup`); `PaddleOcrEngine` and `LensEngine` + `desktop.ocr.ScreenAiNative` (`chromescreenai.{dll,so}`) are both live-verified (§57).
- **Anime (`573` files in `mihon/`):** UI, library, episode lists, and downloads run on JVM (`DesktopAnimeExtensionLoader` + `dex2jvm`); playback is still unimplemented. WIP (paused, `test-results.md` §59): fork `Chimahon/aniyomi-mpv-lib` CI publishes desktop patched libmpv + libplayer zips on the `8.1.2.mpv4` release (Linux asset verified; Windows asset currently invalid from a false-green run), consumed at build time via an Ivy release repo in `desktop/settings.gradle.kts` + `extractMpvDesktop` (uncommitted). Remaining: verify Windows CI, native window `wid` embedding host, `PlayerActivity` desktop route.

## Deprecated / superseded (do not follow)

- **Node + `bridge.js` + curl extension host, GraalJS, TeaVM/Rhino `transpiler/`, dex2jar** — deleted/retired. Direct JVM `URLClassLoader` + in-process `dex2jvm` runs extensions directly.
- **`DesktopAppModule.kt`, `DesktopSourceManager.kt`, `transpiler-home.zip`, `work/test-gradle-domain/`, standalone `pc-port` worktree** — deleted; upstream `AppModule.kt` / `AndroidSourceManager.kt` compile directly inside `<repo-root>/desktop/`.
- **Dev `ReaderShellContent` / hardcoded `ReadingMode.WEBTOON` shell / Compose SwingPanel host** — superseded by `DesktopReaderScreen` driving the real VM + Skia hierarchy rendering.
- **GraalJS, Rhino `host-modes`/Node fallback cache, `:uidemo` demo modules** — history only.
- **Module-audit / reader-deep / reader-port-methods predictions** — where they conflict with `test-results.md` or this page, this page and `test-results.md` win.
