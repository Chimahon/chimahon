# Port strategy

Two independent axes drive the port:

## Axis 1 — Chimahon app: recompile verbatim behind desktop leaves

Compile Chimahon's own Kotlin and C++ modules directly from `<repo-root>/` (`mihonDir()`). Only `desktop/` build files, platform leaves (`:desktopand`), bytecode bridges (`PatchCoilJvm`, `PatchMokoJvm`, `PatchWorkJvm`), and desktop entrypoints (`:apprun/src/jvmMain`) exist in the port layer ([constraints.md](constraints.md)).

- **Shared KMP & Android modules:** `domain`, `data` (`AndroidSqliteDriver` over JDBC `sqlite-jdbc`), `source-api`, `core/common`, `core/archive`, `core/metadata`, `source-local`, and `i18n*` build as Gradle subprojects under `desktop/` pointing straight at upstream `src/` trees. `app`, `chimahon`, `presentation-core`, `presentation-widget`, and `flagkit` compile directly in `:apprun` (`AppModule` + `AndroidSourceManager` run unedited).
- **Android framework surface (`:desktopand` + bytecode gate):** Robolectric `android-all` was completely removed (§42). Every module compiles against `:desktopand` (`bridgeApiElements`, `479` classes), gated by `:apprun:checkAndroidLinkage` (`18,141` verified classes, `0` gaps).
- **Images & Coil / MOKO:** `DesktopBoot` invokes upstream `App().newImageLoader(application)` + `SingletonImageLoader.setUnsafe(...)`, reusing all upstream fetchers/keyers/decoders verbatim. `PatchCoilJvm` + `PatchMokoJvm` bridge Android-compiled signatures to JVM Coil 3 and JVM MOKO bundles (`PluralKeyword` replaces ICU4J `13.89 MB`). Headers honor `NetworkPreferences.defaultUserAgent()` (`Mihon/0.19.0` seeded once only if unset).
- **Manga Reader & OCR UI:** `ReaderViewModel`, `PagerViewer`/`WebtoonViewer`/`ReaderPageImageView`, and Subsampling Scale Image View run unmodified on a desktop `ReaderActivity` leaf, rendered into Compose via `ViewHooks.render` onto Skia with AWT DPI + forwarded pointer/wheel/key input. `DesktopReaderScreen` wires upstream `ReaderAppBars`, OCR source toggle, region selector, search, and `OcrLookupPopup` matching `ReaderActivity`.
- **Novel Reader, Dictionary, Word Audio, & Native C++:** `desktop/native-build/CMakeLists.txt` (`:apprun:buildNativeLibs`) compiles `dictionary-renderer-core` (`DC_PORTABLE_RENDERER`), `native_epub`, `hoshidicts`, `word_audio_jni` (SQLite amalgamation), and `chimahon_screenai_jni` cleanly from `.gitmodules`. `DesktopNovelReaderScreen` + `android.media.MediaPlayer` (`javax.sound.sampled` + `mp3spi`/`vorbisspi`/`concentus`) handle EPUB pages and audio playback.
- **On-device OCR packs:** `DesktopModelDownloader` pulls OS-specific `v2.9` zips from `Chimahon/chimahon-local-models` (`paddle-ocr-<platform>.zip` + `screenai-<platform>.zip` containing `chromescreenai.{dll,so}` and Chromium CIPD `gocr/gocr_models/` multiscript models).

## Axis 2 — Extensions: direct JVM + `dex2jvm` loading (TeaVM/Rhino retired)

Keiyoushi `.jar` releases and APK-only repos (`.apk`) install and execute in-process on the JVM:

```
.jar repo ─▶ download directly ────────────────────────────────────────────┐
                                                                           ▼
.apk repo ─▶ try .jar sibling ─▶ fallback: in-process dex2jvm (392 KB) ─▶ source.jar ─▶ URLClassLoader
```

- **Why direct JVM works:** Keiyoushi `extensions-lib` checks optional 1.6 members (`Page.setMusicKey`, `SManga.getContentRating`, `SChapter.getThumbnail`) reflectively (`Class.getMethod`), so unpatched upstream `mihon/source-api` works out of the box.
- **What this eliminated (§§44, 52, 55):** deleted the TeaVM transpiler, Rhino host, `transpiler/` archive (`32.46 MB`), and dex2jar (`985 KB`), cutting install time from ~20–30s transpile to ~1s download/load and enabling native `ConfigurableSource` UI settings + obfuscated R8 `.apk` conversion via `dex2jvm`. (Extension code runs with full JVM process permissions, matching Android Mihon's repo-trust model.)

## Distribution & bundle footprint

- **Current bundle (`183.96 MB` unpacked, §57):** `app.jar` (`38.01 MB`), `lib/` (`83.36 MB`, OS-trimmed `sqlite-jdbc` + closure-trimmed `trimLibJars`), `lib-first/` (`1.71 MB`), `native/` (`10.97 MB`), `res/` (`2.20 MB`), plus trimmed `jlink` `jre/` (`47.71 MB`, 13 modules).
- **Deferred size/parity work:** desktop Anime video playback (`mpv`/IPC or `libmpv`), live Linux smoke verification, and release-only ProGuard/R8 evaluation (Plan 5, intentionally last).

## Rejected routes

- Suwayomi-server sidecar, Android emulator/WSA, UI rewrites (Flutter/Tauri/.NET/Rust), external code bases (Alvif/Zoukan), TeaVM C/JS/WASM extension transpilation, GraalJS (`~62 MB`), and full-app GraalVM `native-image` (brittle with Compose/Skiko/AWT compared to `jlink` + trimmed JARs).
