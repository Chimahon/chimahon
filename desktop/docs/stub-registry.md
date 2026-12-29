# Stub & Substitution Registry

Every stub, bridge, or desktop leaf below lives **only inside `desktop/`**, never in upstream shared Chimahon trees.

## A. Build-generated symbols (`GenDesktopStubsTask`)

| Symbol | Why it is generated | Implementation |
|---|---|---|
| `eu.kanade.tachiyomi.R` (+ `source.R`, `androidx.appcompat.R`) | AGP generates `R` from `res/` and AAR overlays. | Generated at build time from `app/src/main/res` + `EXTRA_R_FIELDS`. |
| `BuildConfig` (`eu.kanade.tachiyomi`, `tachiyomi.source`, etc.) | AGP generates `buildConfigField` constants (`HAS_LOCAL_OCR = true`, etc.). | Emitted directly at build time. |
| `databinding/*Binding` | ViewBinding codegen from XML layouts (`FrameLayout`-backed bindings). | Emitted automatically from XML layouts with child views initialized. |

## B. Dynamic Android SDK resolution & JVM substitutions

| Area | Desktop implementation |
|---|---|
| Missing Android SDK classes & methods | Extracted and grafted dynamically from `android.jar` by `ResolveAndroidStubsTask` (`prepareAndroidCompileApi` at compile time, `resolveAndroidStubs` into `android-shims-resolved.jar` at runtime), gated by `CheckAndroidLinkageTask` (`0 android gaps; 0 androidx gaps`). |
| `dev.icerock.moko.resources` | `:desktop:bridges:i18n*` build JVM MOKO bundles; `PatchMokoJvm` + `desktopand.MokoBridge` + `desktopand.PluralKeyword` bridge Android `StringResource`/`StringDesc` calls without `icu4j`. |
| Coil 3 (`coil-core`) | `PatchCoilJvm` bridges Android `Context`/`BitmapImage` signatures; desktop local-file, `Drawable`, and `Bitmap` fetchers register via `META-INF/services/coil3.util.FetcherServiceLoaderTarget`. |
| WorkManager | `PatchWorkJvm` delegates `WorkManager.getInstance` to `desktop.work.DesktopWorkManager` (`CoroutineWorker.doWork()` on `Dispatchers.IO`). |
| JVM-native library swaps (`desktop.versions.toml`) | `dev.chrisbanes.haze:haze-jvm` (instead of `haze-android`), `com.github.skydoves:colorpicker-compose-desktop`, `io.github.pdvrieze.xmlutil:serialization`, `com.mikepenz:multiplatform-markdown-renderer-coil3`. |

## C. Functional desktop Android runtime leaves (`:desktop:android-shims` & `:desktop:app`)

These are real desktop implementations (not empty stubs):

- **Rendering & Views:** Skia-backed `Bitmap`, `Canvas`, `Paint`, `Path`, `Matrix`, `Typeface`, `Rect`/`RectF`, `Drawable`/`BitmapDrawable`, `View`, `ViewGroup`, `FrameLayout`, `LinearLayout`, `ScrollView`, `HorizontalScrollView`, `OverScroller`/`Scroller`, `MotionEvent` (touch + `ACTION_SCROLL` `AXIS_VSCROLL`/`AXIS_HSCROLL`), `KeyEvent`, `ViewHooks.render(...)`, and `AndroidView` + `DesktopViewHost`.
- **Resources & Assets:** `AssetManager` (resolving `chimahon.resDir`, `chimahon.installDir/res/assets`, and `<root>/assets`), `Resources`, and `ResourceTable` (rasters, Skia `<vector>` XML decoding, and registered extension icons).
- **WebView & Cookies:** `WebView`, `CookieManager`, and `NativeWebViewBridge` backed by `chimahon_webview_jni` (WebView2 on Windows, WebKitGTK on Linux), with HTTP error reporting, HttpOnly cookie sync/deletion, `loadDataWithBaseURL` origin, and `Referer` headers.
- **Storage, SQLite & Preferences:** `AndroidSqliteDriver` over `sqlite-jdbc`, `FileSharedPreferences`, `Environment`, `ContentResolver`, `ParcelFileDescriptor`, `PdfRenderer` (PDFBox), `CbzCrypto` (AES/CBC), and native OS file/folder pickers (`ActivityResultLauncher.kt` + `PackageManager.resolveActivity`).
- **Audio & Media:** `android.media.MediaPlayer` (`javax.sound.sampled` + `mp3spi`/`vorbisspi`/`concentus`) for word audio, `Surface`/`SurfaceView` native HWND/XID handles for MPV, and `DesktopFFmpegKit` delegating to the shared MPV FFmpeg binaries.
- **System & Notifications:** `Handler`/`Looper` (AWT EDT), `AsyncTask`, `ClipboardManager` (AWT), `Toast` (`DesktopToastOverlay`), `NotificationManager` (`DesktopNotificationOverlay`), `BiometricManager` (reports unavailable), and `PackageManager` (`FEATURE_WEBVIEW` + extension icons).

## D. Rules going forward

1. Never stub something Gradle can resolve as a JVM artifact — declare it in `desktop/gradle/desktop.versions.toml`.
2. Never add pure no-op Android SDK stub files to `:desktop:android-shims` — let `ResolveAndroidStubsTask` extract and graft them automatically from `android.jar`.
3. Only add a file to `:desktop:android-shims` when it needs real desktop runtime behavior.
