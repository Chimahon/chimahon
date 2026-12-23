# Current architecture (as built)

This page records the desktop architecture **as it stands now (2026-12-23)**, replacing earlier planning/audit guesses where they conflict. Historical analysis stays in [module-audit.md](module-audit.md), [reader-deep.md](reader-deep.md), [reader-port-methods.md](reader-port-methods.md), and [native-packages.md](native-packages.md); measured outcomes are in [test-results.md](test-results.md). Read [constraints.md](constraints.md) and root [AGENTS.md](../../AGENTS.md) first for the active rules.

## Product shape & Gradle topology

- **Flag-gated unified Gradle build (`-Pchimahon.desktop=true`):**
  - Root `settings.gradle.kts` only includes `desktop/build-logic`, `desktopLibs` (`desktop/gradle/desktop.versions.toml`), the `mpvDesktopReleases` Ivy repo, and the 9 desktop subprojects when `-Pchimahon.desktop=true` is passed.
  - Without that flag, standard Android builds (`:app:assembleDebug`, `:app:assembleRelease`, Android Studio sync, `.github/workflows/release.yml`) never load desktop modules.
- **Desktop modules (`desktop/`):**
  - `:desktop:app` — Compose Multiplatform Desktop host (`Main.kt`), desktop screens, readers, MPV player, OCR downloader, AnkiConnect bridge, Google Drive OAuth loopback, and `desktop-r8.pro`. Compiles upstream `app/` Kotlin sources directly at JVM 17 target (with minimal Android-OS-only `appExcludes`).
  - `:desktop:android-shims` — Minimal `android.*`, `androidx.*`, `dalvik.*`, `org.json.*`, and `desktopand.*` JVM shim library (`bridgeApiElements` exposes compile-time APIs without shadowing full AndroidX AAR signatures).
  - `:desktop:build-logic` — Convention plugin (`chimahon.desktop.aar-bridge`), ASM bytecode patchers (`PatchCoilJvm`, `PatchMokoJvm`, `PatchWorkJvm`), `GenDesktopStubsTask`, `CheckAndroidLinkageTask`, and `ShrinkDesktopReleaseTask`.
  - `:desktop:bridges:core` — Single merged JVM bridge compiling 6 upstream modules (`core:common`, `core:archive`, `core:metadata`, `source-api`, `source-local`, `domain`).
  - `:desktop:bridges:data` — JVM SQLDelight bridge over `JdbcSqliteDriver` wrapped by `AndroidSqliteDriver`.
  - `:desktop:bridges:i18n`, `i18n-sy`, `i18n-ank`, `i18n-kmk` — JVM MOKO resource bridges.
  - `:desktop:dex2jvm` — Gradle wrapper around the pinned Apache-2.0 `desktop/dex2jvm-src` submodule for in-process `.apk` -> `.jar` extension conversion.
  - `desktop/native-build/` — CMake build for `dictionary_core`, `word_audio_jni`, and `chimahon_screenai_jni`.
- **Boot & DI (verbatim `AppModule` / `SourceManager`):**
  - `desktop/DesktopBoot.kt` imports upstream `PreferenceModule`, `AppModule(application)`, `DomainModule`, `AnimeDomainModule`, `KMKDomainModule`, `SYPreferenceModule`, and `SYDomainModule` in `App.onCreate` order and hosts the real `HomeScreen` in `TachiyomiTheme`.
  - `ResourceTable` defers drawable ID reflection scans until first use, `ExtensionLoader` caches `cachedSources` metadata in `meta.json`, and `DesktopBoot` checks `ExtensionStoreRepository` asynchronously on `Dispatchers.IO`.

## 3-Tier PC UI Architecture

1. **Tier 1 — Shared tweaks (`LocalIsDesktop` + `LayoutTokens`):**
   - Defined in `presentation-core/src/main/java/tachiyomi/presentation/core/util/DesktopUiPlatform.kt` (Android defaults preserved verbatim).
   - Provided once for PC in `desktop/app/src/jvmMain/kotlin/desktop/Main.kt`.
2. **Tier 2 — Full desktop screen layouts (`LocalDesktopUiOverrides`):**
   - Defined in `app/src/main/java/eu/kanade/presentation/util/DesktopUiOverrides.kt` (all slots default to `null` on Android).
   - Active desktop screens under `desktop/app/src/jvmMain/kotlin/desktop/`:
     - `manga/DesktopMangaScreen.kt`
     - `anime/DesktopAnimeScreen.kt`
     - `novel/DesktopNovelDetailScreen.kt`
   - Each reuses upstream `ScreenModel`s, state, and dialogs verbatim while rendering a wide two-column desktop layout.
3. **Tier 3 — `appExcludes` (non-portable Android OS/IPC boundaries only):**
   - Reserved in `desktop/app/build.gradle.kts` for Android-only OS/Activity/IPC files (`WebViewScreen`, `ReaderActivity`, `ExtensionLoader`, `ExtensionInstaller`, `ShizukuInstaller`, `ModelDownloader`, `NativeEpub`, `AnkiApp`, `AnkiDroidBridge`, `SettingsAnkiScreen`).
   - Because Gradle's `srcDir(...).exclude(...)` applies across the entire `SourceDirectorySet`, replacement files under `desktop/app/src/jvmMain/` MUST use a distinct filename (e.g., `DesktopAnkiDroidBridge.kt`, `DesktopSettingsAnkiScreen.kt`) with the same package and class/object names as the excluded upstream file.

## Images / Coil, MOKO, & Background Jobs

- **Coil 3 covers:** `DesktopBoot` calls upstream `App().newImageLoader(application)` and installs it with `SingletonImageLoader.setUnsafe(loader)` so all Chimahon fetchers/keyers/decoders run verbatim. `PatchCoilJvm` bridges Android `Context`/`BitmapImage` signatures onto JVM Coil.
- **MOKO resources:** `PatchMokoJvm` + `desktopand.MokoBridge` bridge MOKO `resources-android` compile signatures onto `resources-jvm` bundles and route plural selection to `desktopand.PluralKeyword` (eliminating `icu4j`).
- **Background jobs (`DesktopWorkManager` + `PatchWorkJvm`):** `PatchWorkJvm` delegates `WorkManager.getInstance` to `desktop.work.DesktopWorkManager`, which runs `CoroutineWorker.doWork()` on `Dispatchers.IO`.
- **Clickable desktop notifications:** `NotificationManager` exposes a `Listener` hook wired to `desktop/ui/DesktopNotificationOverlay.kt` in `Main.kt` (`Alignment.TopEnd`), rendering clickable banners for sync summaries, missing extensions/sources log viewing (with **Open Extensions** navigation), and shortcut actions.

## Sync & Anki Mining on Desktop

- **Google Drive Sync (`DesktopOAuthLoopback.kt`):**
  - Uses a Google Cloud **"Desktop app"** OAuth JSON placed at `<root>/assets/client_secrets.json` (same Cloud project as Android so both share `appDataFolder` / `Chimahon_sync.proto.gz`; never committed to git).
  - Spins up a local loopback HTTP server (`http://127.0.0.1:<port>/oauth2redirect`), launches the system browser, and passes the matching `loopbackRedirect` to `GoogleAuthorizationCodeTokenRequest`.
  - Ships required JVM Google API runtime artifacts (`opencensus-api`, `opencensus-contrib-http-util`, `grpc-api`, `google-auth-library-credentials`, `google-auth-library-oauth2-http`).
- **Anki Mining via AnkiConnect v6 (`chimahon/anki/`):**
  - `DesktopAnkiDroidBridge.kt` & `DesktopAnkiApp.kt` implement Chimahon's Anki bridge over AnkiConnect v6 JSON-RPC (`http://127.0.0.1:8765`, configurable in `SharedPreferences`), supporting deck/model discovery, note export, media uploads, and duplicate checks.
  - `DesktopSettingsAnkiScreen.kt` reuses upstream `SettingsDictionaryScreen.ankiPreferences()` verbatim and replaces only the Android `AnkiDroid`/`kuma3` selector with a PC AnkiConnect status card (**Test connection** + **Change URL**).

## Build-Time Linkage Gate & R8 Release Shrinking

- **Strict linkage gate (`CheckAndroidLinkageTask`):**
  - Zero Robolectric (`org.robolectric:android-all` removed). All desktop modules compile directly against `:desktop:android-shims`.
  - `:desktop:app:checkAndroidLinkage` runs with `failOnAndroidxGaps = true`, scanning `17,574` compiled app/module classes plus wrapper methods inside shipped runtime jars against `:desktop:android-shims` and failing on any missing `android.*`, `androidx.*`, `dalvik.*`, or `javax.microedition.*` symbol (`0 android gaps; 0 androidx gaps`).
- **R8 `--classfile` release shrinking (`ShrinkDesktopReleaseTask`):**
  - Wired into `:desktop:app:prepareRelease` as `shrinkRelease` (default `chimahon.r8=true`; pass `-Pchimahon.r8=false` to bypass).
  - Merges program jars in precedence order, strips legacy `javax/xml/`, `org/w3c/dom/`, and `org/xml/sax/` from `xml-apis` to avoid shadowing JDK `java.xml`, combines `META-INF/services/*`, and runs `com.android.tools:r8:8.13.25` (`--release --classfile`).
  - Inherits upstream `app/proguard-rules.pro` plus `desktop/app/desktop-r8.pro` (`-dontobfuscate`, `-dontoptimize` so Compose Skia interfaces are preserved while dead bytecode is stripped).
  - Measured shrinkage: **`150.9 MB -> 75.7 MB` (`49.8%` saved)** across `app.jar` + `lib/`.
- **Bundled `jlink` JRE:** `:desktop:app:generateJlinkRuntime` builds a trimmed 13-module JRE (`47.7 MB` raw) into `jre/` so end-user machines require no pre-installed Java.

## Readers, Video Player, Extensions, & Native Subsystems

- **Manga Reader:** `DesktopReaderScreen.kt` hosts upstream `ReaderViewModel` + real `R2LPagerViewer` / `L2RPagerViewer` / `WebtoonViewer` + SSIV rendered onto Compose's live Skia canvas via `desktopand.ViewHooks.render(...)`. Full OCR controls (`PaddleOcrEngine` + Chrome ScreenAI `v2.9` multiscript `gocr`) run in-process.
- **Anime & Native MPV Player:** `Chimahon/aniyomi-mpv-lib` (`8.1.2.mpv4`) supplies desktop `mpv` + `libplayer` natives consumed via Ivy release repo (`extractMpvDesktop`). `DesktopPlayerScreen.kt`, `Surface.nativeHandle`, `SurfaceView`, and `MpvStreamProxy.kt` deliver in-process playback for local files and HLS streams.
- **Novels, Dictionary & Word Audio:** CMake builds `dictionary_core` (`hoshidicts` + `dictionary-renderer-core` + `native_epub`), `word_audio_jni` (SQLite amalgamation), and `chimahon_screenai_jni`. `DesktopNovelReaderScreen` + `OcrLookupPopup` + in-process `android.media.MediaPlayer` (`mp3spi`/`vorbisspi`/`concentus`) run natively.
- **Extensions:** Direct in-process JVM loading via `URLClassLoader` (`.jar` downloads or in-process `.apk` conversion via `:desktop:dex2jvm`) for Manga (`Keiyoushi`), Anime (`Yuzono`), and Novel (`LNReader` via `QuickJS-JVM`).

## Deprecated / superseded (do not follow)

- **Separate `desktop/settings.gradle.kts`, `:apprun`, `:desktopand`, `desktop/buildSrc`, `installDesktop`** — replaced by the flag-gated root build (`-Pchimahon.desktop=true`), `:desktop:app`, `:desktop:android-shims`, `desktop/build-logic`, and single-output `prepareRelease` (`desktop/build/chimahon-desktop/`).
- **Node + `bridge.js`, GraalJS, TeaVM/Rhino `transpiler/`, dex2jar** — deleted/retired in favor of direct JVM `URLClassLoader` + `:desktop:dex2jvm`.
- **Full-file presentation UI copies in `desktop/overrides/`** — replaced by the 3-tier PC UI architecture (`LocalIsDesktop` / `LayoutTokens` / `LocalDesktopUiOverrides`).
