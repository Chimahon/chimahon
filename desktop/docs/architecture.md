# Current Architecture (as built)

Updated **2026-12-29**. Read [constraints.md](constraints.md) and root [AGENTS.md](../../AGENTS.md) first for the active rules.

## Product shape & Gradle topology

- **Flag-gated unified Gradle build (`-Pchimahon.desktop=true`):**
  - Root `settings.gradle.kts` only includes `desktop/build-logic`, `desktopLibs` (`desktop/gradle/desktop.versions.toml`), the `mpvDesktopReleases` Ivy repo, and the 9 desktop subprojects when `-Pchimahon.desktop=true` is passed.
  - Without that flag, standard Android builds (`:app:assembleDebug`, `:app:assembleRelease`, Android Studio sync, `.github/workflows/release.yml`) never load desktop modules.
- **Desktop modules (`desktop/`):**
  - `:desktop:app` — Compose Multiplatform Desktop host (`Main.kt`), desktop screens, readers, MPV player + overlay + video OCR, OCR downloader, AnkiConnect bridge, Google Drive OAuth loopback, modular hot updater (`desktop/updater/`), Coil 3 SPI fetchers, and `desktop-r8.pro`. Compiles upstream `app/` Kotlin sources directly at JVM 17 target (with minimal Android-OS-only `appExcludes`).
  - `:desktop:android-shims` — Functional `android.*`, `androidx.*`, `dalvik.*`, `org.json.*`, and `desktopand.*` JVM runtime leaves (`View`, `Canvas`, `Bitmap`, `WebView`, `CookieManager`, `AssetManager`, `ResourceTable`, SQLite, `SharedPreferences`, `PackageManager`, etc.).
  - `:desktop:build-logic` — Convention plugin (`chimahon.desktop.aar-bridge`), ASM bytecode patchers (`PatchCoilJvm`, `PatchMokoJvm`, `PatchWorkJvm`), `GenDesktopStubsTask`, `ResolveAndroidStubsTask` (dynamic compile-time + runtime Android SDK class extraction & member grafting from `android.jar`), `CheckAndroidLinkageTask`, and `ShrinkDesktopReleaseTask`.
  - `:desktop:bridges:core` — Single merged JVM bridge compiling 6 upstream modules (`core:common`, `core:archive`, `core:metadata`, `source-api`, `source-local`, `domain`).
  - `:desktop:bridges:data` — JVM SQLDelight bridge over `JdbcSqliteDriver` wrapped by `AndroidSqliteDriver`.
  - `:desktop:bridges:i18n`, `i18n-sy`, `i18n-ank`, `i18n-kmk` — JVM MOKO resource bridges.
  - `:desktop:dex2jvm` — Gradle wrapper around the pinned Apache-2.0 `desktop/dex2jvm-src` submodule for in-process `.apk` → `.jar` extension conversion.
  - `desktop/native-build/` — CMake build for `dictionary_core` (`hoshidicts` + `dictionary-renderer-core` + `native_epub`), `word_audio_jni`, `chimahon_screenai_jni`, `chimahon_webview_jni` (WebView2 on Windows / WebKitGTK on Linux), and the native `Chimahon.exe` / `Chimahon` launchers (`launcher/chimahon_launcher.cpp`).
- **Boot & DI (verbatim `AppModule` / `SourceManager`):**
  - `desktop/DesktopBoot.kt` imports upstream `PreferenceModule`, `AppModule(application)`, `DomainModule`, `AnimeDomainModule`, `KMKDomainModule`, `SYPreferenceModule`, and `SYDomainModule` in `App.onCreate` order and hosts the real `HomeScreen` in `TachiyomiTheme`.
  - `ResourceTable` defers drawable ID scans until first use and renders `<vector>` XML drawables directly via Skia; `ExtensionLoader` caches source metadata in `meta.json`.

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
   - Reserved in `desktop/app/build.gradle.kts` for Android-only OS/Activity/IPC files (`WebViewScreen`, `ReaderActivity`, `ExtensionLoader`, `ExtensionInstaller`, `ShizukuInstaller`, `ModelDownloader`, `NativeEpub`, `AnkiApp`, `AnkiDroidBridge`, `SettingsAnkiScreen`, `AppUpdateDownloadJob`).
   - Because Gradle's `srcDir(...).exclude(...)` applies across the entire `SourceDirectorySet`, replacement files under `desktop/app/src/jvmMain/` use a distinct path or filename while keeping the same package and class/object names.

## Images / Coil, MOKO, WebView & Background Jobs

- **Coil 3 covers & SPI:** `DesktopBoot` installs upstream `App().newImageLoader(application)` directly (`SingletonImageLoader.setUnsafe(loader)`). Desktop-only fetchers (`DesktopLocalFileFetcher`, `DesktopDrawableFetcher`, `DesktopBitmapFetcher`) auto-register via Coil 3's `META-INF/services/coil3.util.FetcherServiceLoaderTarget` SPI. `PatchCoilJvm` bridges Android `Context`/`BitmapImage` signatures onto JVM Coil.
- **MOKO resources:** `PatchMokoJvm` + `desktopand.MokoBridge` bridge MOKO `resources-android` compile signatures onto `resources-jvm` bundles and route plural selection to `desktopand.PluralKeyword` (eliminating `icu4j`).
- **Native WebView (`chimahon_webview_jni`):** Lightweight WebView2 (Windows) / WebKitGTK (Linux) JNI backend supporting cookies (including HttpOnly & deletion), HTTP error reporting (`onReceivedHttpError`), `loadDataWithBaseURL` origin, `Referer` headers, and automatic hiding when covered by Compose menus, dialogs, or the video player.
- **Background jobs & notifications:** `PatchWorkJvm` delegates `WorkManager.getInstance` to `desktop.work.DesktopWorkManager` (`CoroutineWorker.doWork()` on `Dispatchers.IO`). `NotificationManager` feeds clickable banners in `DesktopNotificationOverlay.kt`.

## Sync, Anki Mining, Readers, Video Player & Extensions

- **Google Drive Sync (`DesktopOAuthLoopback.kt`):** Local loopback HTTP server (`http://127.0.0.1:<port>/oauth2redirect`) sharing Android's `appDataFolder` (`Chimahon_sync.proto.gz`). Credentials live at `<root>/assets/client_secrets.json` (never committed).
- **Anki Mining (`chimahon/anki/`):** `DesktopAnkiDroidBridge.kt` & `DesktopAnkiApp.kt` talk to Anki Desktop via AnkiConnect v6 JSON-RPC (`http://127.0.0.1:8765`, configurable in Settings).
- **Manga Reader:** `DesktopReaderScreen.kt` hosts upstream `ReaderViewModel` + real `R2LPagerViewer` / `L2RPagerViewer` / `WebtoonViewer` + SSIV drawn onto Skia via `desktopand.ViewHooks.render(...)`, with in-process `PaddleOcrEngine` + Chrome ScreenAI `v2.9` OCR.
- **Anime & Native MPV Player:** `Chimahon/aniyomi-mpv-lib` (`8.1.2.mpv6`) supplies desktop `mpv` + `libplayer` + shared FFmpeg natives (including Linux X11/EGL/ALSA/PulseAudio outputs and X11 error handler restore). `DesktopPlayerScreen.kt` + `PlayerOverlayWindow.kt` + `DesktopPlayerVideoOcrOverlay.kt` deliver full Android overlay parity, subtitle lookup, and video OCR lookup.
- **Novels, Dictionary & Word Audio:** `dictionary_core` (`hoshidicts` + `dictionary-renderer-core` + `native_epub`), `word_audio_jni`, and `DesktopNovelReaderScreen` (paginated + `NativeContinuousView` with wheel scroll and direction-aware keyboard navigation) + `android.media.MediaPlayer` audio playback.
- **Extensions:** In-process JVM loading via `URLClassLoader` (`.jar` releases or `.apk` conversion via `:desktop:dex2jvm`) for Manga (`Keiyoushi`), Anime (`Yuzono`), and Novel (`LNReader` via `QuickJS-JVM`).

## Linkage Gate, R8 Shrinking, Native Launchers & Hot Updates

- **Dynamic stub resolution & linkage gate:** `ResolveAndroidStubsTask` extracts missing Android SDK classes and grafts missing members from `android.jar` into `android-shims-resolved.jar`; `:desktop:app:checkAndroidLinkage` enforces `0 android gaps; 0 androidx gaps`.
- **R8 `--classfile` release shrinking:** `ShrinkDesktopReleaseTask` (`com.android.tools:r8`, `-Xmx3g`, `desktop-r8.pro`) shrinks `app.jar` + `lib/` by ~50% while preserving Compose Skia interfaces and SPI targets (`FetcherServiceLoaderTarget`, `ListenableWorker`, `java.sql.Driver`).
- **Native launchers & bundled `jlink` JRE:** `Chimahon.exe` (Windows GUI subsystem, zero console, embedded `chimahon.ico`) and `Chimahon` ELF + `Chimahon.desktop` (Linux) launch the bundled `jre/` with `-Xmx2g -Xss4m` and apply staged modular updates (`updates/pending.env` → `updates/current.env`).
- **CI releases (`.github/workflows/desktop-release.yml`):** Tracks Android `v*` tags (and `workflow_dispatch`), builds Windows `.zip` and Linux `.tar.gz` archives, and publishes delta module blobs + `desktop-manifest.json` to the rolling `desktop-channel` release.
