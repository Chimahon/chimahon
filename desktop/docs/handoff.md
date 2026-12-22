# Chimahon Desktop Port — Handoff & Onboarding Guide

Updated on **2026-12-21** (`feat/desktop` in `mihon-desktop`). See root [AGENTS.md](../../AGENTS.md) and [constraints.md](constraints.md) for the active architecture rules.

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
- **Fast dev launch (skips linkage/trim/jlink):**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:desktopRun`
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:desktopShow -Pscreen=manga:15`
- **Incremental runnable release + bytecode linkage gate:**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:prepareRelease`
- **Distributable zip (`desktop/build/chimahon-desktop.zip`):**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:packageRelease`
- **Normal Android builds (desktop completely excluded):**
  - `.\gradlew.bat :app:assembleDebug` / `:app:assembleRelease`

### Build outputs & runtime data layout
- **Single runnable release folder:** `<repo-root>/desktop/build/chimahon-desktop/` (~`238 MB` unpacked with MPV natives):
  - `app/app.jar` (`38.1 MB`), `lib/` (`85.4 MB`), `lib-first/` (`1.7 MB`), `native/` (`56.6 MB`: dictionary/audio/screenai + 12 MPV DLLs), `res/` (`8.5 MB`: app drawables + `mpv/cacert.pem` + `subfont.ttf`), `jre/` (`47.7 MB` trimmed `jlink` runtime)
  - `chimahon.bat` / `chimahon.sh` prefer bundled `jre/`, falling back to `JAVA_HOME` / `PATH` `java`. Optional CLI route args: `extensions | source:<id> | manga:<id> | reader:<mangaId>:<chapterId> | noveldir:<path> | video:<pathOrUrl>`.
- **User profile / data directories (first launch):**
  - First run prompts for a Chimahon folder and stores the pointer in `~/.chimahon-desktop/chimahon.properties` (default `~/Chimahon`).
  - Internal app data (`databases`, prefs, installed `exts/`, `paddle_ocr/`, `screenai_models/`, `cache/`) writes to `<root>/.chimahon-desktop/`; user-facing downloads/local/backups write to `<root>/Chimahon/`.

## 2. Completed & verified systems

- **Unified flag-gated Gradle architecture (`-Pchimahon.desktop=true`):**
  - Root `settings.gradle.kts` gates `desktop/build-logic`, `desktopLibs`, `mpvDesktopReleases` ivy repo, and the 9 desktop subprojects (`:desktop:app`, `:desktop:android-shims`, `:desktop:dex2jvm`, `:desktop:bridges:core`, `:desktop:bridges:data`, `:desktop:bridges:i18n*`).
  - `desktop/bridges/core` collapses 6 upstream modules (`core:common`, `core:archive`, `core:metadata`, `source-api`, `source-local`, `domain`) into one JVM bridge.
  - `prepareRelease` uses incremental `Sync` (no `cleanRelease` wipe, no duplicate `installDesktop` copy).
  - `:desktop:app:checkAndroidLinkage` verifies `18,362` compiled app/module classes against `500` `:desktop:android-shims` classes, plus the wrapper methods they call directly inside shipped runtime jars (`6,183` wrapper methods at `maxWrapperDepth=1`; raise with `-Pchimahon.linkageWrapperDepth=<n>`). The task is a hard gate (`0` gaps required).
- **3-tier PC UI architecture & `DesktopMangaScreen`:**
  - `LocalIsDesktop` + `LayoutTokens` (`presentation-core/.../DesktopUiPlatform.kt`) and `LocalDesktopUiOverrides` (`app/.../DesktopUiOverrides.kt`) replace the old full-file presentation copies (`2,867` duplicated lines removed).
  - `DesktopMangaScreen.kt` delivers the two-column desktop Manga Details UI (blurred cover backdrop, left rail with cover/CTA/actions/metadata table, right pane with genre chips, expandable synopsis, Chapters/Suggestions tabs, inline quick filters, chapter search, and flat hoverable chapter rows) backed by upstream `MangaScreenModel` and dialogs.
- **Direct JVM + source-built `dex2jvm` extension loading:**
  - Manga (`Keiyoushi`), Anime (`Yuzono`), and Novel (`LNReader` via `QuickJS-JVM`) extensions load directly on JVM (`URLClassLoader` + `:desktop:dex2jvm`).
- **Native MPV Desktop Video Player:**
  - `Chimahon/aniyomi-mpv-lib` (`8.1.2.mpv4`) publishes `mpv-desktop-windows-x86_64.zip` (`19.9 MB`) and `mpv-desktop-linux-x86_64.zip` (`17.0 MB`).
  - `Surface.nativeHandle`, `SurfaceView`, `DesktopPlayerScreen.kt`, and `MpvStreamProxy.kt` (OkHttp loopback relay handling Windows mbedtls HTTPS and disguised HLS `.jpg` MPEG-TS segments) verified live on local MP4/MKV files and KickAssAnime `1080p` HLS.
- **Skia/SSIV Manga Reader + Full Reader OCR UI (`v2.9`):**
  - Real `ReaderViewModel` + Skia canvas rendering + full OCR toolbar/HUD/selector/lookup popup.
  - Paddle OCR and Chrome ScreenAI `v2.9` (multiscript `gocr` models) verified live.
- **Novel Reader, Dictionary Rendering & Word Audio:**
  - Native CMake builds `dictionary_core`, `word_audio_jni`, and `chimahon_screenai_jni`; `DesktopNovelReaderScreen` + `HostFontProvider` + `android.media.MediaPlayer` audio playback verified.

## 3. Open work & next steps

1. **Desktop UI polish across remaining screens:**
   - Apply the 3-tier system (`LocalIsDesktop` / `LayoutTokens` / `LocalDesktopUiOverrides`) to Home/Library, Browse, Anime Details, Reader HUD, and menus/dialogs as desired.
2. **Optional `aniyomi-mpv-lib` Windows TLS cleanup:**
   - Commit/push the uncommitted `--enable-schannel` edit in `F:\sohil\github\aniyomi-mpv-lib\buildscripts\desktop\build_windows_msys2.sh` and rebuild `mpv-desktop-windows-x86_64.zip` so native `mpv.dll` handles plain HTTPS directly without needing `MpvStreamProxy` (proxy remains useful for disguised HLS segments).
3. **Linux x64 live desktop smoke test:**
   - Run a clean Linux x64 build (`./gradlew -Pchimahon.desktop=true :desktop:app:prepareRelease`) and live GUI + MPV + OCR launch test.
4. **Dedicated desktop GitHub Actions release workflow:**
   - Add a standalone desktop CI workflow (separate from Android `release.yml`) running `./gradlew -Pchimahon.desktop=true :desktop:app:packageRelease` on `windows-latest` and `ubuntu-latest` and publishing `chimahon-desktop.zip`.
5. **Final-stage ProGuard / R8 release shrinking (Plan 5 — last):**
   - Evaluate JVM ProGuard/R8 for release builds only to shrink `app.jar` (`38.1 MB`) and `lib/` (`85.4 MB`), plus optional Batik/mobile-SDK trimming.
