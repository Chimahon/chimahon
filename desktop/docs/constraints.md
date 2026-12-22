# Constraints and doctrine

## Active project constraints

1. **No user-installed Java prerequisite:** End-user machines must not require a system Java install. `:desktop:app:generateJlinkRuntime` bundles a trimmed `47.71 MB` `jlink` runtime (`jre/`) in every release; `chimahon.bat` / `chimahon.sh` prefer `jre/` first and fall back to `JAVA_HOME`/`PATH`. Developer machines need JDK 17+ (`jlink`) to build.
2. **Self-contained local app (no external server/emulator):** No Suwayomi-Server sidecar, no Android emulator, no WSA. Database, extensions, reader rendering, MPV video playback, EPUB layout, dictionary lookup, word audio, and OCR run in-process inside the app.
3. **Android builds stay untouched and isolated:** Desktop Gradle modules are gated behind `-Pchimahon.desktop=true` in root `settings.gradle.kts`. Normal Android builds never load `desktop/build-logic`, `desktopLibs`, or `:desktop:*`. Never import `java.awt.*`, `compose.desktop.*`, or `desktop.*` in shared Android modules (`app/`, `presentation-core/`, `domain/`, `data/`).
4. **3-tier PC UI model (no full-file UI copies):**
   - **Tier 1 (small shared tweaks):** use `LocalIsDesktop` and `LayoutTokens` (`presentation-core/.../DesktopUiPlatform.kt`), defaulting to exact Android values.
   - **Tier 2 (full PC screen layouts):** add a nullable slot in `LocalDesktopUiOverrides` (`app/.../DesktopUiOverrides.kt`, defaulting to `null` on Android) and place the implementation under `desktop/app/src/jvmMain/kotlin/desktop/<feature>/`.
   - **Tier 3 (`appExcludes`):** reserved strictly for non-portable Android OS/Activity files (`WebViewScreen`, `ReaderActivity`, `ExtensionLoader`, `ExtensionInstaller`, `ShizukuInstaller`, `ModelDownloader`, `NativeEpub`).
5. **Extensions run as published artifacts:** Never recompile Keiyoushi/Yuzono extensions from source. `DesktopExtensionInstaller` / `DesktopAnimeExtensionInstaller` download release `.jar` bundles directly or convert `.apk` releases in-process via source-built `:desktop:dex2jvm` (`desktop/dex2jvm-src`) and load them via `URLClassLoader` on JVM.
6. **Reproducible toolchain & submodules:** C/C++ dependencies for `dictionary_core` live as git submodules in `.gitmodules` (`dictionary-renderer-core/third_party/*` + `hoshidicts`), compiled cleanly via `desktop/native-build/CMakeLists.txt` (`:desktop:app:buildNativeLibs`).
7. **Separate large OCR weights & binaries:** Prebuilt OCR native binaries (`chromescreenai.{dll,so}`, `libpaddle_ocr.{dll,so}`) and model packs (`gocr/gocr_models/` multiscript + Paddle models) live in `Chimahon/chimahon-local-models` (`v2.9` GitHub Releases) and download on demand at runtime.

---

## Least-work doctrine (applies to every change)

> **The more upstream code duplicated, the more behaviour drifts.**
> Upstream bugs/features propagate cleanly when shared screens stay single-source and platform differences sit behind tiny tokens or nullable slots.

Ordered preference for any feature or fix:

1. **Reuse Chimahon Kotlin unedited** — compile upstream files directly via `mihonDir()`.
2. **Tune shared UI via `LocalIsDesktop` / `LayoutTokens`** — keep small spacing, density, hover, and caret tweaks to 1–3 lines with exact Android defaults.
3. **Swap whole desktop screens via `LocalDesktopUiOverrides`** — keep new desktop layouts cleanly under `desktop/app/src/jvmMain/kotlin/desktop/` while reusing upstream `ScreenModel`s and dialogs verbatim.
4. **Reuse Chimahon code behind `:desktop:android-shims` / platform leaves** — implement missing `android.*` / `org.json.*` / SQLite / audio / surface leaves cleanly, gated by `:desktop:app:checkAndroidLinkage`.
5. **Reuse Chimahon native C++ via `desktop/native-build/`** — compile portable upstream targets with minimal desktop JNI adapters.

Corollary rules:

- **Verify Android safety:** check `./gradlew :app:help` (without `-Pchimahon.desktop=true`) whenever editing `settings.gradle.kts` or shared UI hooks.
- **Measure & gate:** `:desktop:app:checkAndroidLinkage` must report `0` gaps; record live verification runs in [test-results.md](test-results.md).
- **Add leaves from real evidence:** prefer catalog dependencies via `desktop/gradle/desktop.versions.toml` (`desktopLibs`) over hand-writing stubs for existing Maven artifacts.
