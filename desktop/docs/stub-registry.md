# Stub & substitution registry (desktop measurement)

Every stub below exists **only in the desktop port tree**
(`F:\sohil\github\pc-port\desktop`), never in `mihon/`. They exist because
the offline Gradle cache lacks an artifact, or because a class is *generated*
by the Android build (R, BuildConfig, ViewBinding, AIDL, codegen) and therefore
has no source file to compile.

> **Cleanup status (2026-12-16):** moved from `work/test-gradle-domain/proj/`
> to `desktop/`; removed local jars, `local.properties`, `hot-run.cmd`,
> `runtime-test/`, `appdesktop/`, `DesktopAppModule.kt`, `DesktopSourceManager.kt`,
> `transpiler-home.zip`, and `work/test-ssiv/`. Dependencies resolve via
> `gradle/desktop.versions.toml` + `buildSrc` `AarToJar`; transpiler lives
> unpacked under `desktop/apprun/transpiler/` -> `chimahon-desktop/transpiler/`.

Column “production replacement” is what the shipped fork does instead —
**no stub ships**.

## A. Generated-at-build symbols (cannot exist as source on any platform)

| Stub | Location in copy | Why it is a stub | Production replacement |
|---|---|---|---|
| `eu.kanade.tachiyomi.R` (+`source.R`) | `appdesktop/src/commonMain/kotlin/eu/kanade/tachiyomi/R.kt` | AGP generates `R` from `res/`. Desktop has no resource compiler. Members harvested from actual usages (13 types, 456 ids). | Generate R from the same `res/` with a resource task in the fork, or replace `R.drawable.*` lookups with a resource provider (Compose Multiplatform resources / file-backed drawables). Never hand-maintain. |
| `BuildConfig` (app + source) | `.../BuildConfig.kt` | AGP generates it; fields come from `build.gradle.kts` `buildConfigField`s. | Emit from the Gradle build for desktop (constant generation task), same values as Android. |
| `databinding/*Binding` (20 classes) | `.../databinding/GeneratedBindings.kt` | ViewBinding codegen from XML layouts. Desktop now has a minimal `android.view.LayoutInflater` leaf, but it only returns an empty `FrameLayout`; generated bindings do not inflate real XML. Types were corrected from the *actual* layout XMLs (Spinner, TextInputLayout/EditText, ChipGroup, MaterialCardView, LinearProgressIndicator, MaterialRatingBar, RecyclerView). | Desktop replaces layout-XML holders with Compose or plain shim views; reader error overlays need real retry action views instead of null-bound fields. |
| `mihon.app.shizuku.IShellInterface` | `.../shizuku/IShellInterface.kt` | AIDL-generated stub (`install(AssetFileDescriptor)`, `destroy()`), binder plumbing only. | No desktop equivalent needed: extension install on desktop writes JS modules directly; stub deleted. |
| `androidx.appcompat.R` | `.../androidx/appcompat/RStub.kt` | `androidx.appcompat.R` is not inside the extracted `classes.jar` (generated per-app by AGP). Only `attr.colorPrimary` is referenced in app code. | Real `androidx.appcompat` AAR on Android; on desktop the one usage (`obtainStyledAttributes(colorPrimary)`) becomes a theme token read. |

## B. Real library is Android-only (no JVM variant exists upstream)

| Stub / substitution | Why | Production replacement |
|---|---|---|
| `androidFrameworkStubs` (`org.robolectric:android-all`) — **removed** | Previously `compileOnly` for Android API 36 signatures (`Context`, `View`, `WebView`, …). Removed from all 7 desktop modules and `desktop.versions.toml` in §42. | All desktop modules now compile directly against `:desktopand` (`bridgeApiElements`, exposing `android/**`, `dalvik/**`, `javax/microedition/**`, `org/json/**`, `desktopand/**` while excluding runtime-only `androidx/**` and `tachiyomi/**` overrides) and are gated by `CheckAndroidLinkageTask` (`0` gaps across `18,093` classes). |
| `dev.icerock.moko.resources` Android/JVM bridge | `:i18n*` compile as KMP `jvm("desktop")` with real MOKO JVM bundles, while `appdesktop` UI code calls Android `StringResource.getString(Context)` / `resourceId` / `StringDesc.toString(Context)`. | `:apprun` compiles against `resources-android` (`compileOnly`) and runs against `resources-jvm-patched.jar` (`PatchMokoJvm` + `desktopand.MokoBridge`). Long-term fork uses common MOKO `localized()` / `stringResource` directly. |
| `nl.adaptivity.xmlutil` — **removed**, replaced by the real module `io.github.pdvrieze.xmlutil:serialization:0.91.3` (Chimahon's own catalog notation) | Was stubbed for one iteration. | None — real dependency. |
| `markdown` — **removed** file-jars, replaced by real `com.mikepenz:multiplatform-markdown-renderer(-coil3):0.39.2` + IntelliJ markdown parser | — | None — real dependency. |
| AndroidX / Coil / Voyager / Kotlin-Android AARs in `desktopLibs` | Resolved from Maven/Google/JitPack via `gradle/desktop.versions.toml` and extracted from `.aar` to `classes.jar` by `buildSrc` `AarToJar` (`libs-test/` and `apprun/libs*` deleted). | **Gradle dependency declarations only** — no jar files in the repo; long-term fork swaps Android-only AARs for pure KMP/Desktop variants where needed. |
| `View.isDragged` extension stub | `isDragged/setDragged` are `@hide` framework APIs absent from `android.jar`. | Real implementation in the desktop `View` shim (drag state flag). |
| `dialog` stub members (`alertTitle`, `positive/negativeButton`, `textInputLayout`, `textInputEdit`) | Layout-generated accessors. | Same as ViewBinding row: shell layer. |
| `i18n*`, `core:archive`, `core:metadata`, `source-local` | **Now compiled from source** as KMP `jvm("desktop")` modules in `settings.gradle.kts` (`libs-test/` jars deleted). | Already converted; `presentation-core/widget` and `flagkit` remain in `appdesktop` sources. |

## C. Rule going forward

1. Never stub something Gradle can resolve — declare the dependency (proved by
   xmlutil/markdown working after switching from stubs to real modules).
2. Stub only (a) build-generated symbols, or (b) Android-only APIs that need a
   desktop **actual** in product code anyway.
3. Every remaining stub in this registry is a to-do item for `:app-desktop`
   production, not a design decision.
4. Nothing from `libs-test/`, `D:\.gradle`, or this registry is committed to the
   product repo; CI resolves artifacts and generates symbols.

## D. Desktop Android runtime leaves (real classes, not stubs)

These are not test stubs: they are the desktop implementation of Android
framework surfaces the app/library code links against. Each ships in the
desktop runtime module; the listed production replacement is the real
implementation to keep/complete, not a deletion.

| Leaf | Location | What it does today | Product replacement |
|---|---|---|---|
| `Application` / `DesktopApplication` | `desktopand/android/app`, `desktopand/DesktopApplication.java` | Context with process name + lifecycle callback registration. | Real desktop application object owned by the launcher. |
| `Activity` | `desktopand/android/app/Activity.java` | Type/lifecycle surface only (screens are Compose windows). | Desktop window owner implementing the lifecycle Chimahon observes, or removal once `App.kt`/`MainActivity` is split for desktop. |
| `Service`, `Notification*`, `WorkManager` | `desktopand/android/{app,net,os}`, `desktop/work/DesktopWorkManager`, `PatchWorkJvm` | Foreground/progress worker execution (`CoroutineWorker.doWork`), connectivity/Wi-Fi state probes, `StatFs`, `PendingIntent`, `Notification$Builder`, `NotificationManager`, `Process`/`Binder`/`AppOpsManager` leaves. | OS notifications and optional system tray download progress. |
| `SharedPreferences` + `FileSharedPreferences` | `desktopand/android/content` | Real file-backed preferences with listeners and typed values. | Keep; optionally back with the same preference file format Chimahon uses. |
| `CookieManager` | `desktopand/android/webkit` | In-process cookie jar (domain/path matching). | Persistent desktop cookie store wired to the embedded WebView/browser and `AndroidCookieJar`. |
| `BroadcastReceiver`, `IntentFilter`, `Context.registerReceiver` | `desktopand/android/content` | Registration/no-op plumbing; no APK package broadcasts exist. | Bundle-install event channel from the desktop extension host. |
| `PackageManager` | `desktopand/android/content/pm` | Extension icon lookup wired via `ResourceTable.registerPackageIcon` / `ExtensionResources` + `ApplicationInfo.loadIcon`; empty archive package lists with API 33+ typed flags. | Desktop extension registry (transpiled bundles) answering the same queries, no APK parsing. |
| `Handler`, `Message`, `IBinder`, `Looper` | `desktopand/android/os` | Main-thread post and delayed post on the AWT event thread; `Looper` recognizes Swing EDT as the main UI thread (fixing `LiveData.assertMainThread`). | Compose desktop/Dispatchers.Main; keep as compatibility leaf. |
| `View`, `ViewGroup`, `ViewParent`, `Drawable` | `desktopand/android/view`, `android/graphics/drawable` | Functional Android view hierarchy used by the real readers: measure/layout, touch dispatch, invalidation hooks, focus/scroll/state surface, and one-Skia-surface hierarchy rendering (`ViewHooks.render`). | Keep: the real `PagerViewer`/`WebtoonViewer`/SSIV are the product reader; no Compose reimplementation. |
| `Uri`, `DocumentsContract`, `Environment`, `Manifest`, `Settings`, `TextUtils`, `Formatter`, `DateUtils`, `Base64`, `ClipboardManager`, `PowerManager`, `LocaleList`/`LocaleManager`, `WebView`/`WebStorage`/`MimeTypeMap`, `ContentResolver`/`Cursor`/`ParcelFileDescriptor`, `XmlResourceParser` | `desktopand/android/{net,provider,os,text,content,webkit,database,app,view,widget}` | Functional `Uri` + `Uri.Builder` + `fromParts`/`encode`/`decode`/`equals`/`hashCode`, AWT system `ClipboardManager`, SI byte `Formatter`, `DateUtils`, `java.util.Base64`, `PowerManager` (unrestricted on desktop), `LocaleList`/`LocaleManager` for `AppCompatDelegate`, file-backed `ContentResolver`/`ParcelFileDescriptor`, `MimeTypeMap`, `WebSettings`/`WebStorage`/`WebView`, `XmlResourceParser`, `ViewConfiguration.{getScrollDefaultDelay,getScaledScrollBarSize}`, `LayoutInflater$Factory2`, and compile-time Android framework leaves (`293` Java files total). | Keep, expanded as app code needs; SAF/WebView flows map to desktop file/folder pickers and native dialogs. |
| `SQLException` / `SQLiteException` | `desktopand/android/database` | Exception types only (database runs on JDBC SQLite). | Not needed once SQLDelight desktop driver is the only database path; keep for catch clauses. |
| `AndroidSqliteDriver` | `apprun/src/jvmMain/kotlin/app/cash/sqldelight/driver/android/AndroidSqliteDriver.kt` | JDBC SQLite driver backing the upstream `AppModule` database factories so no `AppModule` or `SourceManager` copy is needed. | Keep, or switch `AppModule` directly to `JdbcSqliteDriver` via expect/actual in the fork. |
| `activity-compose` runtime jar + reflective launcher shim | `apprun/src/shims/.../ActivityResultLauncher.kt` | Constructs `ManagedActivityResultLauncher` around an inert launcher. | Desktop file/folder pickers and share/import dialogs feeding the same launcher contract. |

Rule from section C still applies: none of these are committed as copied
Chimahon code; the fork's `:app-desktop` owns them as platform implementation.

## E. Leaves added for covers/reader (2026-12-15 -> 2026-12-18)

- `android.media.MediaPlayer` + `android.os.ParcelFileDescriptor` desktop audio/fd helpers (`mp3spi`/`vorbisspi`/`concentus` over `javax.sound.sampled` for WAV/MP3/Ogg Vorbis/Ogg Opus, local files and `http(s)://` streams) backing real SQLite `word_audio_jni`.
- `android.widget.Toast` + `desktopand.ToastHooks` driving `DesktopToastOverlay` in `Main.kt`, giving visual bottom-center toast feedback across OCR downloads/imports and app actions.
- `android.widget.ScrollView`, `android.widget.HorizontalScrollView`, `android.view.View`, `android.view.ViewGroup`, `desktopand.ViewHooks` multi-listener invalidation/layout hooks, and `DesktopViewHost` / `AndroidView` scroll wheel + direct canvas repainting for native EPUB (`DesktopNovelReaderScreen`).
- `GenDesktopStubsTask` emits `BuildConfig.HAS_LOCAL_OCR = true` feeding `DesktopModelDownloader` (`v2.9` desktop zip URLs with Chromium `gocr/gocr_models/` multiscript ScreenAI assets), `desktop.ocr.ScreenAiNative`, `chimahon.local.ocr.LensEngine`, and `chimahon.local.ocr.PaddleOcrEngine`.
- `androidx.datastore:datastore-android:1.3.0` (`desktop.versions.toml` -> `:apprun`) supplies `androidx.datastore.DataStoreFile` needed by `NovelReaderSettings.preferencesDataStore`.

- `android.app.ActivityManager` + `MemoryInfo` (host memory); `Context.getSystemService(ACTIVITY_SERVICE/class)`.
- `android.provider.Settings.Global.getFloat/getInt/getString` (fallback defaults).
- `android.content.res.Resources.getSystem()` singleton.
- `android.os.AsyncTask` (fixed worker pool `THREAD_POOL_EXECUTOR` + `SERIAL_EXECUTOR` with Swing EDT `onPostExecute`/`onProgressUpdate` dispatch), `android.util.SparseBooleanArray`.
- `android.graphics.Bitmap` and `Canvas` are **Skia-backed** (`org.jetbrains.skia`) with zero-copy `Bitmap.fromSkiaBitmapOwned`, immutable `Skia` bitmaps (`setImmutable()`) for zero-copy `retainedSkiaImage()`, and `ViewHooks.render(View, org.jetbrains.skia.Canvas, w, h)` drawing directly onto Compose's live Skia canvas without per-frame raster `Surface` copies. Added `Rect`, `RectF`, `Color`, `Matrix` (`setPolyToPoly` AWT order fixed), `TextPaint`, `Layout`/`StaticLayout`, `DisplayMetrics`, `Display`, `AppCompatTextView`, and `org.json` leaves.
- `android.content.res.Resources` & `desktopand.ResourceTable`: resolve dynamic `R.string`, `R.drawable`/`R.mipmap` rasters, and registered extension icons (`getDrawable`, `getDrawableForDensity`) across dynamically discovered `mihon/*/src/main/res` roots (or `chimahon.resDir`), plus `AndroidDrawables.kt` supporting `<animated-vector>` `<aapt:attr>` inline vectors, recursive nested `<group>` elements, `<adaptive-icon>`, and density-prioritized raster lookup.
- `tachiyomi.decoder.{ImageDecoder,Format,ImageType}` desktop ImageIO shims (replaces Android native image-decoder at runtime, incl. `ImageDecoder$Companion.newInstance$default` used by `OcrBitmapDecoder`).
- `android.view.KeyEvent`, `MotionEvent`, `Handler`/`View.getHandler` and touch dispatch for real viewer input.
- Desktop `mihon.core.archive.CbzCrypto` (Java AES/CBC key file, no AndroidKeyStore).
- Embedded Rhino 1.9.3 (version-catalog `libs.rhino`, no checked-in jar) for the in-process JS extension host; no Node/curl.
- Desktop lifecycle KMP jars prepended to `:apprun` run classpaths for ReaderViewModel/SavedStateHandle.
- User-Agent: `NetworkPreferences.defaultUserAgent()` is the single source
  (user-editable); desktop seeds `Mihon/0.19.0` once only when unset, so
  custom values set in Settings are honored by `HttpSource`/`NetworkHelper`.

## F. Known temporary shims and remaining cleanup (2026-12-15)

Completed in the 2026-12-15 cleanup:
- Deleted `work/test-ssiv/`, `runtime-test/`, `appdesktop/build.gradle.kts`, `appdesktop/excluded-ice/`, `local.properties`, `hot-run.cmd`, `AarArtifactTypeCompatibility.java`, `apprun/libs*`, all `*/libs-test/` directories, and duplicate `appdesktop/.../tachiyomi/core/metadata/` files.
- Migrated all dependencies to `desktopLibs` / `libs` catalogs with `buildSrc` `AarToJar`, `PatchCoilJvm`, and `PatchMokoJvm`, plus `desktopand.MokoBridge`, `AppCompatResources`, `ColorFilter`, `View.getHitRect`/`getDrawingRect`, and `ImageDecoder` overloads.
- Removed hardcoded `F:\sohil\github\mihon` paths from `ResourceTable.java` and bundled `res/` into `prepareRelease`.

Still open (`2026-12-16` backlog):
1. **`apprun/src/shims/kotlin` (`34` files):** functional bridges (`AndroidDrawables.kt`, `BackHandler.kt`, `ActivityResultLauncher.kt`, `AndroidView.kt`, `BitmapShim.kt`, `ExpressiveShims.kt`, `FileFont.kt`, `PlatformModifierShims.kt`, etc.) are mixed with intentional no-ops under `src/shims/`; split and promote into a non-shim desktop source set.
2. **Transpiler vs Direct JVM (`desktop/apprun/transpiler/`):** `TranspileMain` unpacks cleanly into `chimahon-desktop/transpiler/`, while Keiyoushi runtime `Class.getMethod` checks prove direct JVM `URLClassLoader` on `source.jar` requires zero `source-api-patched.jar` patches (`extension-gaps.md` & `strategy.md`).
3. **Unused initial-port build duplicates in `desktop/`:** `11` byte-identical `mihon.*.gradle.kts` / `buildlogic/*` files in `desktop/buildSrc/`, plus `3` byte-identical catalog copies and `1`-line `androidx` diff in `desktop/gradle/` that can reference `../../mihon/gradle/` directly.
4. **Generated stub files (`apprun/src/stubs/kotlin`):** `R.kt`, `source/R.kt`, `RStub.kt`, and `GeneratedBindings.kt` remain manual mirrors of `mihon` resources/layouts; `IShellInterface.kt` becomes unnecessary once Android APK installers (`ShizukuInstaller`, `PackageInstallerInstaller`, `LegacyInstaller`) are excluded from `:apprun`.
5. ~~**Compile-time `android-all` vs `:desktopand` gap (`More`, `ExtensionDetails`, `Settings`)**~~ — **RESOLVED (§42):** `org.robolectric:android-all` removed from all 7 desktop modules and `desktop.versions.toml`; `:desktopand` expanded to `293` files (`474` classes) and gated by Gradle ASM task `:apprun:checkAndroidLinkage` (`18,093` classes verified, `0` gaps). Live-verified `HomeScreen`, `MoreTab`, `SettingsScreen`, `SettingsAdvancedScreen`, `SettingsAppearanceScreen`, `AppLanguageScreen`, `AboutScreen`, `ExtensionsScreen`, `ExtensionDetailsScreen`, and `Reader(2:1)` Paged RTL + Webtoon.
6. **Inert `desktopand` leaves & AndroidX AAR internals:** inert `Drawable` (`draw` no-op), no-op `NotificationManager`, minimal `PackageManager`/`TypedArray`/`Resources` returns, immediate-apply `ViewPropertyAnimator`, and third-party AndroidX/Material AAR internals not covered by the `android.*` ASM gate (e.g., `com.google.android.material.R$style` if `ReaderErrorBinding` inflates `MaterialButton` on a reader page load error).
