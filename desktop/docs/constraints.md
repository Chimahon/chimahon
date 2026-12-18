# Constraints and doctrine

## Active project constraints

1. **No user-installed Java prerequisite:** End-user machines must not require a system Java install. `:apprun:generateJlinkRuntime` bundles a trimmed `47.71 MB` `jlink` runtime (`jre/`) in every release (`183.96 MB` total unpacked); `chimahon.bat` / `chimahon.sh` prefer `jre/` first and fall back to `JAVA_HOME`/`PATH`. Developer machines need JDK 17+ (`jlink`) to build.
2. **Self-contained local app (no external server/emulator):** No Suwayomi-Server sidecar, no Android emulator, no WSA. Database, extensions, reader rendering, EPUB layout, dictionary lookup, word audio, and OCR run in-process inside the app.
3. **Upstream Chimahon is read-only:** Never edit upstream Chimahon files (`app/`, `chimahon/`, `domain/`, `data/`, etc.) for desktop workups. Every desktop build file, leaf (`:desktopand`), host shell (`:apprun`), native CMake file (`desktop/native-build/`), and doc stays strictly under `desktop/`.
4. **Extensions run as published artifacts:** Never recompile Keiyoushi/Yuzono extensions from source. `DesktopExtensionInstaller` / `DesktopAnimeExtensionInstaller` download release `.jar` bundles directly or convert `.apk` releases in-process via `dex2jvm` (`392 KB` vendored jar) and load them via `URLClassLoader` on JVM (TeaVM/Rhino transpilation was retired in §44).
5. **Reproducible toolchain & submodules:** C/C++ dependencies for `dictionary_core` live as git submodules in `.gitmodules` (`dictionary-renderer-core/third_party/*` + `hoshidicts`), compiled cleanly via `desktop/native-build/CMakeLists.txt` (`:apprun:buildNativeLibs`). No checked-in local jar folders, machine paths, or multi-GB IDE installs are required.
6. **Separate large OCR weights & binaries:** Prebuilt OCR native binaries (`chromescreenai.{dll,so}`, `libpaddle_ocr.{dll,so}`) and model packs (`gocr/gocr_models/` multiscript + Paddle models) live in `Chimahon/chimahon-local-models` (`v2.9` GitHub Releases) and download on demand at runtime instead of inflating the base app archive.

---

## Least-work doctrine (applies to every change)

> **The more upstream code rewritten, the more behaviour drifts.**
> Upstream bugs/features propagate cleanly when Chimahon files stay unmodified and platform boundaries sit behind thin leaves.

Ordered preference for any feature or fix:

1. **Reuse Chimahon Kotlin unedited** — compile upstream files directly via `mihonDir()`. If catalog wiring alone suffices, stop there.
2. **Reuse Chimahon code behind `:desktopand` / platform leaves** — implement missing `android.*` / `org.json.*` / file / SQLite (`AndroidSqliteDriver`) / audio (`MediaPlayer`) leaves cleanly in `:desktopand` or `apprun/src/jvmMain`, gated by `:apprun:checkAndroidLinkage`.
3. **Reuse Chimahon native C++ via `desktop/native-build/`** — compile portable upstream targets (`dictionary-renderer-core` with `DC_PORTABLE_RENDERER`, `native_epub`, `hoshidicts`, `sqlite3.c` amalgamation) with only desktop JNI/log adapters (`word_audio_desktop.cpp`, `screenai_jni.cpp` path lookup).
4. **Replace only true Android activity/entry boundaries** — swap UI entrypoints (`Main.kt`, `DesktopReaderScreen`, `DesktopHostReaderActivity`, `DesktopModelDownloader`) only where Android Activity/ABI assumptions cannot live on JVM, while delegating to the real upstream ViewModels and presentation composables.

Corollary rules:

- **No silent edits outside `desktop/`:** always verify `git status` keeps shared Chimahon folders clean.
- **Measure & gate:** use `:apprun:checkAndroidLinkage` for `android.*` symbol safety (`0` gaps required) and verify features in real booted runs; record outcomes in [test-results.md](test-results.md).
- **Add leaves from real evidence:** prefer full catalog dependencies via `desktop.versions.toml` (`desktopLibs`) over hand-writing stubs for existing Maven artifacts.
