# Chimahon Desktop Port — Handoff & Onboarding Guide

Updated on **2026-12-18** (`feat/desktop` in `mihon-desktop`). All desktop build scripts, runtime leaves (`:desktopand`), Compose host UI (`:apprun`), native CMake glue (`desktop/native-build/`), and docs live strictly inside `<repo-root>/desktop/`. Shared upstream Chimahon code (`app/`, `chimahon/`, `domain/`, `data/`, etc.) stays untouched.

## 1. Setup for a new contributor

### Prerequisites
- **JDK 17+** (`JAVA_HOME` must point to a full JDK containing `jlink` / `bin/jlink.exe`; the app targets JVM 17 bytecode).
- **C/C++ build toolchain** for `:apprun:buildNativeLibs`:
  - `cmake` on `PATH` (or set `-Pchimahon.cmake=<dir>`, `cmake.dir` in `local.properties`, or `ANDROID_HOME/cmake/<ver>/bin`)
  - **Windows:** `ninja` (recommended) or MinGW-w64 `g++`/`gcc`/`strip` on `PATH` (`libwinpthread-1.dll` is copied automatically beside `g++.exe`)
  - **Linux / macOS:** GCC or Clang + `ninja`/`make` + `strip`
- **Git submodules** (`hoshidicts` + 9 `dictionary-renderer-core/third_party/*` libraries in `.gitmodules`):
  - Clone with `--recursive`, or let `:apprun:buildNativeLibs` auto-run `git submodule update --init --recursive` on first native build.

### Essential commands (run inside `<repo-root>/desktop/`)
- **Compile + launch quickly:** `./gradlew :apprun:desktopShow` (quick UI window check) or `./gradlew :apprun:desktopRun` (dev launch)
- **Assemble standalone bundle + verify Android bytecode linkage:**
  `./gradlew :apprun:prepareRelease :apprun:installDesktop :apprun:checkAndroidLinkage`
- **Package distributable zip (`chimahon-desktop.zip`):**
  `./gradlew :apprun:packageRelease`
- **Override upstream source path (optional):** pass `-PmihonDir=<path>` or set `CHIMAHON_MIHON_DIR` (defaults to `<repo-root>/`).

### Build outputs & runtime data layout
- **Standalone release folder:** `<repo-root>/desktop/apprun/build/release/chimahon-desktop/` (mirrored to `<repo-root>/desktop/build/install/chimahon-desktop/` by `:apprun:installDesktop`), `183.96 MB` unpacked:
  - `app/app.jar` (`38.01 MB`), `lib/` (`83.36 MB`), `lib-first/` (`1.71 MB`), `native/` (`10.97 MB`), `res/` (`2.20 MB`), `jre/` (`47.71 MB` trimmed `jlink` runtime)
  - `chimahon.bat` / `chimahon.sh` prefer bundled `jre/`, falling back to `JAVA_HOME` / `PATH` `java`. Optional CLI route args: `extensions | source:<id> | manga:<id> | reader:<mangaId>:<chapterId>`.
- **User profile / data directories (first launch):**
  - First run prompts for a Chimahon folder and stores the pointer in `~/.chimahon-desktop/chimahon.properties` (default `~/Chimahon`).
  - Internal app data (`databases`, prefs, installed `exts/`, `paddle_ocr/`, `screenai_models/`, `cache/`) writes to `<root>/.chimahon-desktop/`; user-facing downloads/local/backups write to `<root>/Chimahon/`.

## 2. Completed & verified systems

- **Clean single-repo Gradle architecture:**
  - `settings.gradle.kts` references upstream `<repo-root>/gradle/*.versions.toml` directly; desktop additions live in `desktop/gradle/desktop.versions.toml` (`desktopLibs.*`).
  - `GenDesktopStubsTask` generates `R.kt`, `BuildConfig.kt` (`HAS_LOCAL_OCR = true`), and `GeneratedBindings.kt` from upstream resources/layouts (`app/proguard-rules.pro` and XML resources untouched).
  - Upstream `AppModule.kt` and `AndroidSourceManager.kt` run verbatim over JDBC `AndroidSqliteDriver.kt`.
  - Cold startup optimized (`5164ms -> 1546ms`, §39): lazy `ResourceTable` drawable IDs, cached `meta.json` source metadata, async `ExtensionStoreRepository` startup.
- **Robolectric removed + ASM bytecode gate (`:apprun:checkAndroidLinkage`):**
  - `org.robolectric:android-all` removed across all modules; desktop code compiles against `:desktopand` (`479` classes, `bridgeApiElements`).
  - `:apprun:checkAndroidLinkage` (`CheckAndroidLinkageTask`, wired into `check`, `prepareRelease`, `desktopRun`, `desktopShow`) verifies `18,141` compiled app/module classes against `:desktopand` (`0` gaps).
- **Direct JVM + `dex2jvm` extension loading (§§42–55):**
  - `DesktopExtensionInstaller` + `DesktopAnimeExtensionInstaller` share `ApkConverter.kt` + `BinaryManifest.kt`: `.jar` sibling downloads directly; `.apk` extensions (e.g. Yuzono anime, APK-only repos) convert in-process via vendored `dex2jvm` (`392 KB`) cleanly.
  - `DesktopExtensionLoader` loads `source.jar` via parent-shared `URLClassLoader`; `isShared = true`, `-<sourceId>` suffix stripped, `ConfigurableSource` settings supported. TeaVM/Rhino transpiler completely removed.
- **Skia/SSIV Manga Reader + Full Reader OCR UI (§§36–57):**
  - Real `ReaderViewModel`, `PagerViewer`/`WebtoonViewer`/`ReaderPageImageView`, and Subsampling Scale Image View render directly onto Compose's Skia canvas (`ViewHooks.render`) with AWT DPI scaling and forwarded pointer/wheel/key events.
  - `DesktopReaderScreen.kt` wires the top-bar OCR toggle & source switcher (`OcrSourceAction`), `OcrProgressHud`, `OcrRegionSelector`, `OcrSelectionPanel`, `OcrSearchDialog`, and `OcrLookupPopup` matching `ReaderActivity.kt`.
- **Novel Reader, Dictionary Rendering & Word Audio (§§53, 56, 57):**
  - `desktop/native-build/CMakeLists.txt` builds `dictionary_core`, `word_audio_jni` (SQLite amalgamation), and `chimahon_screenai_jni` natively across Windows/Linux from git submodules (`dictionary-renderer-core/third_party/*` + `hoshidicts`).
  - `DesktopNovelReaderScreen` + `DesktopNovelVoyagerScreen` host `ReaderScreen` / `OcrLookupPopup` over `ScrollView` / `HorizontalScrollView` / `AndroidView`; `androidx.datastore:datastore-android:1.3.0` supplies `DataStoreFile` for `NovelReaderSettings`.
  - `android.media.MediaPlayer` (`javax.sound.sampled` + `mp3spi` + `vorbisspi` + `concentus`) plays WAV/MP3/Ogg Vorbis/Ogg Opus local files and `http(s)://` word audio.
- **Paddle OCR + Chrome ScreenAI `v2.9` verified live (§57):**
  - `DesktopModelDownloader.kt` downloads `v2.9` platform archives from `Chimahon/chimahon-local-models` (`paddle-ocr-<platform>.zip` + `screenai-<platform>.zip` packing compiled `chromescreenai.{dll,so}` and Chromium CIPD `chromium/third_party/screen-ai/linux` multiscript `gocr/gocr_models/` assets).
  - Live harness (`OcrVerify.kt`) verified Paddle OCR (`68ms` init; horizontal JP+EN `260ms`, vertical JP `151ms`) plus Chrome ScreenAI `v2.9` (`39ms` init; horizontal JP+EN `LTR`, vertical JP bubble `明日は晴れです` `TTB`, Korean `단톡방을 나갔다`).
- **Bundle sizing (§§44–57):**
  - `183.96 MB` unpacked (compressed `app.jar`, stripped `sqlite-jdbc`, ICU4J replaced by `PatchMokoJvm` -> `desktopand.PluralKeyword`, `ClosureTrimJarsTask` trimming allowlisted Compose/Guava/Batik jars, `47.71 MB` `jlink` runtime).

## 3. Open work & next steps for the incoming engineer

1. **Anime video playback (WIP - paused mid-verification; details in `test-results.md` §59):**
   - Catalog, episodes, extension installing, and downloads work on JVM (`DesktopAnimeExtensionLoader` + `dex2jvm`), but no desktop player exists yet. The fork `Chimahon/aniyomi-mpv-lib` CI now builds desktop natives from its own `buildscripts` (patched mpv + trimmed static ffmpeg) and publishes `mpv-desktop-<platform>.zip` to the `8.1.2.mpv4` release: **Linux zip valid (17 MB)**; **Windows zip is a bogus 33 KB false-green artifact** until CI run `50332551949` is verified. Desktop build-time consumption (Ivy release repo + `extractMpvDesktop`) is wired but uncommitted in the `desktop/` working tree. Remaining: verify/fix Windows CI, then `SurfaceView.nativeHandle` leaf + child-window host + `PlayerActivity` route + live playback test.
2. **Linux live desktop smoke test:**
   - `buildNativeLibs` (GCC/Clang `.so`), `release-models.yml` (`linux-x64` Paddle + ScreenAI `v2.9` zips), and `chimahon.sh` are wired, yet live end-to-end GUI + OCR verification so far ran on Windows x64; run a clean Linux build + app launch test.
3. **Final-stage ProGuard / R8 evaluation (Plan 5 — intentionally last):**
   - Evaluate JVM ProGuard (`com.guardsquare.proguard:proguard-gradle`) for release builds only to shrink `app.jar` (`38.01 MB`) and non-allowlisted `lib/` jars (`83.36 MB`), reusing `app/proguard-rules.pro` plus desktop keeps (`desktop.**`, `desktopand.**`, `chimahon.local.ocr.**`, Skiko JNI classes, `META-INF/services`, and `source-api`/Keiyoushi reflection entrypoints). Fixed floor (`jre/` `47.71 MB`, `native/` `10.97 MB`, `res/` `2.20 MB`) stays constant.
4. **Optional post-parity slimming & minor AAR gaps:**
   - Replace remaining trimmed Batik/XMLGraphics usage in MOKO SVG decoding (`ImageResource.readSvg`) with Coil-SVG.
   - Audit mobile-only SDK jars (`play-services-*`, `shizuku`, `zxing`) for `desktopJarCompileOnly` vs runtime screen references.
   - Third-party AndroidX/Material internal layout resources (e.g., `com.google.android.material.R$style` if `ReaderErrorBinding` inflates `MaterialButton`) sit outside the `android.*` bytecode gate and are stubbed on demand in `GenDesktopStubsTask.EXTRA_R_FIELDS` if triggered.
