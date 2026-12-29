# Port Strategy

Two independent axes drive the desktop port:

## Axis 1 — Chimahon app: recompile verbatim behind thin desktop leaves

Compile Chimahon's own Kotlin and C++ modules directly from `<repo-root>/`. Only `desktop/` build files, functional platform leaves (`:desktop:android-shims`), bytecode bridges (`PatchCoilJvm`, `PatchMokoJvm`, `PatchWorkJvm`, `ResolveAndroidStubsTask`), and desktop entrypoints (`:desktop:app/src/jvmMain`) exist in the port layer ([constraints.md](constraints.md)).

- **Shared KMP & Android modules:** `domain`, `data` (`AndroidSqliteDriver` over JDBC `sqlite-jdbc`), `source-api`, `core:common`, `core:archive`, `core:metadata`, `source-local`, and `i18n*` compile via `:desktop:bridges:*`. `app`, `chimahon`, `presentation-core`, `presentation-widget`, and `flagkit` compile directly in `:desktop:app` (`AppModule` + `AndroidSourceManager` run unedited).
- **Android framework surface (`:desktop:android-shims` + `ResolveAndroidStubsTask`):** Robolectric `android-all` is completely gone. Functional desktop leaves live in `:desktop:android-shims`, while missing pure Android SDK classes and methods are extracted and grafted automatically from `android.jar` at compile and runtime, gated by `:desktop:app:checkAndroidLinkage` (`0` gaps).
- **Images, Coil SPI & MOKO:** `DesktopBoot` installs upstream `App().newImageLoader(application)` directly. Desktop local-file, `Drawable`, and `Bitmap` fetchers register via Coil 3's `META-INF/services/coil3.util.FetcherServiceLoaderTarget` SPI. `PatchCoilJvm` + `PatchMokoJvm` bridge Android-compiled signatures to JVM Coil 3 and JVM MOKO bundles (`PluralKeyword` replaces ICU4J).
- **Manga, Novel & Video Readers:**
  - Manga runs real `PagerViewer`/`WebtoonViewer`/SSIV + OCR on Skia (`ViewHooks.render`).
  - Novels run `dictionary_core` (`native_epub`) + `DesktopNovelReaderScreen` (paginated + `NativeContinuousView` with wheel scroll and direction-aware keyboard navigation) + `android.media.MediaPlayer` word audio.
  - Anime runs native `mpv` + `libplayer` (`Chimahon/aniyomi-mpv-lib` `8.1.2.mpv6`) with full Android overlay parity, subtitle lookup, and video OCR lookup.
- **On-device OCR packs:** `DesktopModelDownloader` pulls OS-specific `v2.9` zips from `Chimahon/chimahon-local-models` (`paddle-ocr-<platform>.zip` + `screenai-<platform>.zip`).

## Axis 2 — Extensions: direct JVM + `dex2jvm` loading

Keiyoushi / Yuzono `.jar` releases and APK-only repos (`.apk`) install and execute in-process on the JVM:

```
.jar repo ─▶ download directly ────────────────────────────────────┐
                                                                   ▼
.apk repo ─▶ try .jar sibling ─▶ fallback: in-process dex2jvm ─▶ source.jar ─▶ URLClassLoader
```

LNReader novel plugins run in-process via `QuickJS-JVM`.

## Rejected routes

Suwayomi-server sidecar, Android emulator/WSA, separate UI rewrites (Flutter/Tauri/.NET/Rust), TeaVM/Rhino transpilation, GraalJS, and full-app GraalVM `native-image` (brittle with Compose/Skiko/AWT compared to `jlink` + R8-shrunk JARs).
