# Chimahon Desktop — Handoff & Onboarding Guide

Updated **2026-12-29**. See root [AGENTS.md](../../AGENTS.md), [architecture.md](architecture.md), and [constraints.md](constraints.md) for the active architecture rules.

## 1. Setup for a new contributor

### Prerequisites
- **JDK 17+** (JDK 21 used in CI; `JAVA_HOME` must point to a full JDK containing `jlink`; bytecode targets JVM 17).
- **C/C++ build toolchain** for `:desktop:app:buildNativeLibs`:
  - `cmake` on `PATH` (or `-Pchimahon.cmake=<dir>`, `cmake.dir` in `local.properties`, or `ANDROID_HOME/cmake/<ver>/bin`)
  - **Windows:** `ninja` + MinGW-w64 `g++`/`gcc`/`strip` (`windres` for `chimahon.rc` icon embedding)
  - **Linux:** GCC or Clang + `ninja`/`make` + `strip` + WebKitGTK dev headers
- **Git submodules** (`hoshidicts` + `dictionary-renderer-core/third_party/*` + `desktop/dex2jvm-src` in `.gitmodules`):
  - Clone with `--recursive`, or let `:desktop:app:buildNativeLibs` run `git submodule update --init --recursive` automatically.

### Essential commands (run from `<repo-root>/`)
On Windows PowerShell 5.1, quote `-P` flags containing dots (`"-Pchimahon.desktop=true"`):
- **Fast local loop (Spinel):**
  - `spinel build :desktop:app "-Pchimahon.desktop=true"`
  - `spinel package :desktop:app --force --strip-natives "-Pchimahon.desktop=true"` (writes `.spinel/out/desktop_app/dist/`)
  - `spinel check :desktop:app` (fast bytecode linkage check)
- **Gradle dev run & linkage gate:**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:desktopRun`
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:checkAndroidLinkage`
- **Full Gradle release (CMake natives + R8 + `jlink` + launcher):**
  - `.\gradlew.bat "-Pchimahon.desktop=true" :desktop:app:assembleDesktopRelease`
  - Pass `"-Pchimahon.r8=false"` to skip R8 during debugging.
- **Normal Android builds (desktop excluded):**
  - `.\gradlew.bat :app:assembleDebug` / `:app:assembleRelease`

### Build outputs & runtime data layout
- **Runnable release layout (`desktop/build/chimahon-desktop/` or `.spinel/out/desktop_app/dist/`):**
  - `Chimahon.exe` (Windows) / `Chimahon` + `Chimahon.desktop` + `chimahon.png` (Linux)
  - `app/app.jar`, `lib-first/`, `lib/`, `native/` (`dictionary_core`, `word_audio_jni`, `chimahon_screenai_jni`, `chimahon_webview_jni`, MPV + shared FFmpeg), `res/` (app drawables, `assets/`, `mpv/`), `jre/` (trimmed `jlink` runtime).
- **User data directories:**
  - Storage root pointer is stored in `~/.chimahon-desktop/chimahon.properties` (default `~/Chimahon`), chosen during Onboarding and changeable in **Settings → Data and storage → Storage location**.
  - Internal app data (`databases`, prefs, `exts/`, `paddle_ocr/`, `screenai_models/`, `cache/`) lives in `<root>/.chimahon-desktop/`; user-facing downloads, local sources, and backups live in `<root>/Chimahon/`.
  - **Google Drive Sync credentials (outside git):** place a Google Cloud **"Desktop app"** OAuth JSON at `<root>/assets/client_secrets.json`.

## 2. CI & Releases

- `.github/workflows/desktop-release.yml` runs on Android `v*` release tags (and manual `workflow_dispatch`) on `windows-latest` and `ubuntu-24.04` with Temurin JDK 21.
- Publishes `chimahon-desktop-windows-x64.zip` and `chimahon-desktop-linux-x64.tar.gz` to the `v*` release, plus only changed module blobs and `desktop-manifest.json` to the rolling `desktop-channel` release for in-app hot updates (`DesktopReleaseService.kt` + `desktop/updater/AppUpdateDownloadJob.kt`).
- Desktop MPV natives come from `Chimahon/aniyomi-mpv-lib` (`8.1.2.mpv6`, configured in `desktop/gradle/desktop.versions.toml`).
