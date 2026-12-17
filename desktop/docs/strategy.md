# Port strategy

Two independent axes. Confusing them causes most mistakes:

## Axis 1 — Chimahon app: recompile (never rewrite)

Compile Chimahon's own Kotlin modules for desktop **as-is**, in dependency
order. Only build files, platform leaves, and the app entry shell change
(see [constraints.md](constraints.md) doctrine).

- **Module order:** domain → data (SQLDelight JDBC driver swap) →
  source-api (already Kotlin Multiplatform) → core/common (desktop
  platform leaves) → presentation-core (Compose Multiplatform) →
  new desktop app shell hosting reused Voyager screens/ViewModels.
  Details: [module-audit.md](module-audit.md).
- **UI:** Compose Multiplatform + Voyager (already multiplatform,
  Desktop included in the version Chimahon uses) + moko-resources +
  Coil 3 — screens/ScreenModels carry over; `LocalContext` solved by a
  desktop shim, not by editing 187 call sites.
- **Images:** Chimahon's real `App.newImageLoader(...)` factory is installed
  on the JVM runtime (`SingletonImageLoader.setUnsafe`), so MangaCover /
  anime cover / page-preview fetchers + keyers + the real decoders are
  reused verbatim. Desktop only supplies the Android framework leaves they
  link against (ActivityManager, Skia-backed `Bitmap`/`Canvas`/`Paint`,
  `Rect`/`Color`, decoder leaves, etc.); temporary shims still present are
  tracked in [stub-registry.md](stub-registry.md) §F.
  Headers follow the app mechanism: `NetworkPreferences.defaultUserAgent()`
  is the single user-editable source (`HttpSource.headersBuilder()` +
  `NetworkHelper.defaultUserAgentProvider()` + `UserAgentInterceptor`).
  Desktop seeds that preference with `Mihon/0.19.0` only when unset.
- **Reader:** the real `ReaderViewModel` is the single behaviour funnel
  (chapter loading, reading-mode resolution including auto-webtoon/pager,
  page progress, bookmarks, dialogs) and the real presentation composables
  (`ReaderAppBars`, `ReaderPageIndicator`, `ReaderSettingsDialog`, etc.)
  render its state. The desktop page surface is now the **real
  `PagerViewer`/`WebtoonViewer`/`ReaderPageImageView`/SSIV hierarchy** hosted
  through a desktop `ReaderActivity` leaf and drawn into a Skia raster image
  that Compose displays on its own canvas; pointer/wheel/keys are forwarded
  into the real viewer. The earlier Compose pager/webtoon implementation is
  superseded. See [architecture.md](architecture.md), the historical design in
  [reader-hybrid.md](reader-hybrid.md), and [test-results.md](test-results.md)
  §36. Novel reader: native C++ EPUB engine reused as-is (below), Kotlin
  session logic reused, only display/input shell becomes Compose.
- **Native C++:** `native_epub` engine + dictionary renderer are already
  portable CMake (`DC_PORTABLE_RENDERER`); compile for desktop, keep the
  JNI surface (`NativeEpub`) verbatim on a JVM host or via C-ABI shim on
  Kotlin/Native. A MinGW desktop build of `dictionary_core` is already
  proven in-tree (`tools/native-dictionary/out/`). **Risk:** renderer
  deps in `tools/native-dictionary/.deps` (265 MB) are git-ignored — they
  exist only on this machine and must be preserved/copied before any
  clean/clone. Details: [native-packages.md](native-packages.md).

## Axis 2 — Extensions: direct JVM loading (TeaVM/Rhino removed)

Keiyoushi `.jar` extensions are downloaded directly (`.apk` -> `.jar`) and
loaded in-process on the JVM, mirroring Android's reflection flow:

```
extension JAR -> source.jar bundle -> manifest tachiyomi.extension.class -> no-arg Source/SourceFactory -> live sources
```

- **Current working path (2026-12-16, §44):** `DesktopExtensionInstaller` only
  downloads the JAR (no transpile, no child processes). `DesktopExtensionLoader`
  parses `AndroidManifest.xml`, instantiates the entry class via a
  parent-shared `URLClassLoader`, and collects `Source`/`SourceFactory`
  results — verified live on MangaDex (62 sources, popular returns titles).
  The TeaVM patchers/`source-api-patched.jar` shims, Rhino host, and packaged
  `transpiler/` were deleted (spike sources remain historical under `work/`).
- **Why direct JVM works:** inspection of unpatched Keiyoushi `source.jar`
  showed `extensions-lib` (`keiyoushi/source/a/a`) already guards optional 1.6
  members (`Page.setMusicKey`, `SManga.getContentRating`,
  `SChapter.getThumbnail`) with runtime `Class.getMethod(...)` checks, so
  upstream `mihon/source-api` supports Keiyoushi extensions natively on a JVM.
  Those patched shims were required only by TeaVM's static linker. Direct
  loading saves `32.46 MB` (`transpiler/` + `rhino`), drops `20–30s` install
  times to download-only, reduces extension disk footprint `5–6x`, and enables
  native `ConfigurableSource` settings, trading Rhino's JS sandbox for
  full-process JVM loading (same trust model as Android Mihon).

## Host runtime & distribution sizing

Desktop runtime is **JVM 17** (Compose Desktop, compiling shared modules from
`mihonDir()` without modifying `mihon/`). `AndroidSqliteDriver.kt` backs
upstream `AppModule` SQLite factories over `JdbcSqliteDriver`.

Measured footprint findings (2026-12-16, §44):
- Current unpacked `chimahon-desktop/` totals **`295.38 MB` including the bundled JRE**
  (`217.38 MB` zip; `247.67 MB` without the JRE — transpiler/Rhino already removed).
  Still to apply: packaging loose `app/` classes (`89.77 MB` -> `37.43 MB` zip),
  dropping `moko` transitives `icu4j` (`13.89 MB`) and
  `batik` + `xmlgraphics-commons` (`3.88 MB`), removing duplicate Android
  (`8.31 MB`) and mobile-only SDK jars (`5.24 MB`), and stripping foreign OS
  binaries from `sqlite-jdbc` (`13.72 MB` -> `0.95 MB` Windows x64
  uncompressed) — together around `~150 MB` + JRE at zero dev build-time cost.
  Further cutting `material-icons-extended-desktop` (`36.02 MB`) requires
  release-only R8 or vector replacements.
- **Bundled `jlink` runtime (applied):** `:apprun:generateJlinkRuntime` builds
  a trimmed runtime from the build JDK (`13` modules incl. `java.prefs`,
  `--strip-debug --compress=zip-6 --no-header-files --no-man-pages`) at
  **`47.71 MB` raw**; launchers prefer `jre/bin/java` when present, giving
  Windows and Linux users a zero-prereq standalone app (constraint #1's
  no-JRE rule relaxed for the shipped bundle only; dev builds still use the host JDK).

## Rejected routes

- Suwayomi-server sidecar, emulator/WSA, full UI rewrites in Flutter/Tauri/.NET/Rust,
  Alvif/Zoukan code as base, APK/DEX bytecode inputs, TeaVM C/WASM output, and
  GraalJS (`~62 MB` of jars). Full-app GraalVM `native-image` remains awkward for
  Compose/AWT/Skiko compared to a `jlink` + shrunk-JAR bundle.
