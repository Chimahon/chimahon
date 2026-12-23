# Chimahon Desktop Port — Handoff & Onboarding Guide

Updated on **2026-12-23** (`feat/desktop` in `mihon-desktop`). See root [AGENTS.md](../../AGENTS.md), [architecture.md](architecture.md), and [constraints.md](constraints.md) for the active architecture rules.

## 1. Setup for a new contributor

### Prerequisites
- **JDK 17+** (`JAVA_HOME` must point to a full JDK containing `jlink` / `bin/jlink.exe`; the app targets JVM 17 bytecode).
- **C/C++ build toolchain** for `:desktop:app:buildNativeLibs`:
  - `cmake` on `PATH` (or set `-Pchimahon.cmake=<dir>`, `cmake.dir` in `local.properties`, or `ANDROID_HOME/cmake/<ver>/bin`)
  - **Windows:** `ninja` (recommended) or MinGW-w64 `g++`/`gcc`/`strip` on `PATH` (`libwinpthread-1.dll` is copied automatically beside `g++.exe`)
  - **Linux / macOS:** GCC or Clang + `ninja`/`make` + `strip`
- **Git submodules** (`hoshidicts` + 9 `dictionary-renderer-core/third_party/*` + `desktop/dex2jvm-src` in `.gitmodules`):
  - Clone with `--recursive`, or let `:desktop:app:buildNativeLibs` auto-run `git submodule update --init --recursive` on first native build.

### Essential commands (run from `<repo-root>/`)
On Windows PowerShell 5.1, quote `-P` flags containing dots (`"-Pchimahon.desktop=true"`):
- **Fast dev launch (skips linkage/R8/jlink):**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:desktopRun`
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:desktopShow -Pscreen=manga:15`
- **Bytecode linkage check (`0` Android + `0` AndroidX gaps):**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:checkAndroidLinkage`
- **Incremental runnable release + bytecode linkage gate + R8 shrinking:**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:prepareRelease`
  - Pass `"-Pchimahon.r8=false"` to skip R8 during debugging.
- **Distributable zip (`desktop/build/chimahon-desktop.zip`):**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:packageRelease`
- **Normal Android builds (desktop completely excluded):**
  - `.\gradlew.bat :app:assembleDebug` / `:app:assembleRelease`

### Build outputs & runtime data layout
- **Single runnable release folder:** `<repo-root>/desktop/build/chimahon-desktop/`:
  - `app/app.jar` (R8-shrunk merged bytecode + resources: `150.9 MB -> 75.7 MB`, **49.8% reduction**), `native/` (`56.6 MB`: dictionary/audio/screenai + 12 MPV DLLs), `res/` (`8.5 MB`: app drawables + `mpv/cacert.pem` + `subfont.ttf`), `assets/` (`lapis/`, `js/`, `aniyomi.lua`), `jre/` (`47.7 MB` trimmed `jlink` runtime).
  - `chimahon.bat` / `chimahon.sh` prefer bundled `jre/`, falling back to `JAVA_HOME` / `PATH` `java`. Optional CLI route args: `extensions | source:<id> | manga:<id> | reader:<mangaId>:<chapterId> | noveldir:<path> | video:<pathOrUrl>`.
- **User profile / data directories (first launch):**
  - First run prompts for a Chimahon folder and stores the pointer in `~/.chimahon-desktop/chimahon.properties` (default `~/Chimahon`).
  - Internal app data (`databases`, prefs, installed `exts/`, `paddle_ocr/`, `screenai_models/`, `cache/`) writes to `<root>/.chimahon-desktop/`; user-facing downloads/local/backups write to `<root>/Chimahon/`.
  - **Google Drive Sync credentials (outside git):** place a Google Cloud **"Desktop app"** OAuth JSON from the same project as Android at `<root>/assets/client_secrets.json`.

## 2. Completed & verified systems

- **Unified flag-gated Gradle architecture (`-Pchimahon.desktop=true`):**
  - Root `settings.gradle.kts` gates `desktop/build-logic`, `desktopLibs`, `mpvDesktopReleases` ivy repo, and the 9 desktop subprojects (`:desktop:app`, `:desktop:android-shims`, `:desktop:dex2jvm`, `:desktop:bridges:core`, `:desktop:bridges:data`, `:desktop:bridges:i18n*`).
  - `desktop/bridges/core` collapses 6 upstream modules (`core:common`, `core:archive`, `core:metadata`, `source-api`, `source-local`, `domain`) into one JVM bridge.
  - `prepareRelease` uses incremental `Sync` (no `cleanRelease` wipe, no duplicate `installDesktop` copy).
- **Strict build-time bytecode linkage gate (`CheckAndroidLinkageTask`):**
  - `:desktop:app:checkAndroidLinkage` runs with `failOnAndroidxGaps = true`, scanning `17,574` compiled app/module classes plus wrapper methods inside shipped runtime jars against `:desktop:android-shims` and failing on any missing `android.*`, `androidx.*`, `dalvik.*`, or `javax.microedition.*` symbol (`0 android gaps; 0 androidx gaps`).
  - Switched `colorpicker-compose` to `com.github.skydoves:colorpicker-compose-desktop:1.2.0` to eliminate Android-only Compose UI dependencies.
- **R8 `--classfile` release shrinking (`ShrinkDesktopReleaseTask`):**
  - Wired into `prepareRelease` via `shrinkRelease` (enabled by default, `chimahon.r8=true`).
  - Uses `com.android.tools:r8:8.13.25` with `--release --classfile`, inheriting upstream `app/proguard-rules.pro` plus `desktop/app/desktop-r8.pro` (`-dontobfuscate`, `-dontoptimize` to keep Compose Skia interfaces intact while shrinking `150.9 MB -> 75.7 MB`).
  - Strips legacy `javax/xml/`, `org/w3c/dom/`, and `org/xml/sax/` from `xml-apis` before R8 so JDK `java.xml` is never shadowed, merges `META-INF/services/*`, and copies non-`.class` resources into `app.jar`.
- **Google Drive Sync (verified live with Android `appDataFolder`):**
  - `DesktopOAuthLoopback.kt` runs a local loopback HTTP server (`http://127.0.0.1:<port>/oauth2redirect`) and passes the matching `loopbackRedirect` to both the browser auth URL and `GoogleAuthorizationCodeTokenRequest`.
  - Added required JVM runtime deps (`opencensus-api`, `opencensus-contrib-http-util`, `grpc-api`, `google-auth-library-credentials`, `google-auth-library-oauth2-http`) plus `ListenableWorker` keep rules in `desktop-r8.pro`.
  - Verified live syncing 266 manga + categories from Android's Google Drive `Chimahon_sync.proto.gz`.
- **Desktop Anki Mining via AnkiConnect v6 (verified live against Anki Desktop):**
  - `DesktopAnkiDroidBridge.kt` & `DesktopAnkiApp.kt` replace upstream `AnkiDroidBridge.kt` & `AnkiApp.kt` (excluded in `desktop/app/build.gradle.kts`) with an AnkiConnect v6 JSON-RPC client (`http://127.0.0.1:8765`, user-configurable via `SharedPreferences`).
  - `DesktopSettingsAnkiScreen.kt` replaces upstream `SettingsAnkiScreen.kt` (wrapping upstream `SettingsDictionaryScreen.ankiPreferences()` verbatim and swapping only the Android Anki app row for a live AnkiConnect connection status card with **Test connection** and **Change URL**).
  - Fixed `JSONObject(String)` nested value wrapping (`wrap(...)`) and removed double-escaping in `FileSharedPreferences.putString` so Anki profiles and the **Enable Anki** toggle persist cleanly.
- **Clickable desktop in-app notifications:**
  - `DesktopNotificationOverlay.kt` (wired to `NotificationManager.notify` listener in `Main.kt`) shows clickable top-right notification banners for sync results, missing extensions/sources log viewer (with direct **Open Extensions** button), and shortcut actions.
- **3-tier PC UI architecture & desktop detail screens:**
  - `LocalIsDesktop` + `LayoutTokens` (`presentation-core/.../DesktopUiPlatform.kt`) and `LocalDesktopUiOverrides` (`app/.../DesktopUiOverrides.kt`).
  - Two-column desktop detail screens matching one unified design language:
    - `desktop/manga/DesktopMangaScreen.kt`
    - `desktop/anime/DesktopAnimeScreen.kt`
    - `desktop/novel/DesktopNovelDetailScreen.kt`
- **Direct JVM + source-built `dex2jvm` extension loading:**
  - Manga (`Keiyoushi`), Anime (`Yuzono`), and Novel (`LNReader` via `QuickJS-JVM`) extensions load directly on JVM (`URLClassLoader` + `:desktop:dex2jvm`).
- **Native MPV Desktop Video Player:**
  - `Chimahon/aniyomi-mpv-lib` (`8.1.2.mpv4`) publishes `mpv-desktop-windows-x86_64.zip` (`19.9 MB`) and `mpv-desktop-linux-x86_64.zip` (`17.0 MB`).
  - `Surface.nativeHandle`, `SurfaceView`, `DesktopPlayerScreen.kt`, and `MpvStreamProxy.kt` verified live on local MP4/MKV files and `1080p` HLS streams.
- **Skia/SSIV Manga Reader + Full Reader OCR UI (`v2.9`):**
  - Real `ReaderViewModel` + Skia canvas rendering + full OCR toolbar/HUD/selector/lookup popup; Paddle OCR and Chrome ScreenAI `v2.9` verified live.
- **Novel Reader, Dictionary Rendering & Word Audio:**
  - Native CMake builds `dictionary_core`, `word_audio_jni`, and `chimahon_screenai_jni`; `DesktopNovelReaderScreen` + `HostFontProvider` + `android.media.MediaPlayer` audio playback verified.

## 3. Open work & next steps

1. **Desktop horizontal-scroll usability (Theme Picker / Onboarding):**
   - Replace `AppThemePreferenceWidget.kt` (shared by Onboarding `ThemeStep` and Settings → Appearance) via a desktop-only `appExcludes` file using a wrapping `FlowRow` grid or a `HorizontalScrollbar` + wheel handler so mouse users do not need `Shift + Wheel`.
2. **Release smoke check for `DesktopAnimeScreen` & `DesktopNovelDetailScreen`:**
   - Run `:desktop:app:prepareRelease` and verify Anime and Novel detail screens inside the R8-shrunk release bundle.
3. **Optional `aniyomi-mpv-lib` Windows TLS cleanup:**
   - Commit/push the `--enable-schannel` edit in `aniyomi-mpv-lib/buildscripts/desktop/build_windows_msys2.sh` and rebuild `mpv-desktop-windows-x86_64.zip` so native `mpv.dll` handles plain HTTPS directly without needing `MpvStreamProxy`.
4. **Linux x64 live desktop smoke test:**
   - Run a clean Linux x64 build (`./gradlew -Pchimahon.desktop=true :desktop:app:prepareRelease`) and live GUI + MPV + OCR launch test.
5. **Dedicated desktop GitHub Actions release workflow:**
   - Add a standalone desktop CI workflow (separate from Android `release.yml`) running `./gradlew -Pchimahon.desktop=true :desktop:app:packageRelease` on `windows-latest` and `ubuntu-latest` and publishing `chimahon-desktop.zip`.
