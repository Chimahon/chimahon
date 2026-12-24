# Stub & substitution registry (desktop measurement)

Every stub or desktop leaf below lives **only inside `<repo-root>/desktop/`**, never in upstream shared Chimahon trees. They exist where Maven only publishes Android artifacts (`.aar`), where Android AGP generates symbols (`R`, `BuildConfig`, ViewBinding), or where Android framework/runtime APIs (`android.*`, SQLite, audio, View hooks) require desktop implementations.

> **Current repo state (2026-12-18):** migrated cleanly into `<repo-root>/desktop/` on `feat/desktop` (`mihon-desktop`); local jar dumps, `src/shims/`, `src/stubs/`, Robolectric `android-all`, TeaVM `transpiler/`, and Rhino are deleted. Dependencies resolve via `<repo-root>/gradle/*.versions.toml` + `desktop/gradle/desktop.versions.toml` (`buildSrc` `AarToJar`).

Column “production replacement” is what the shipped fork does instead —
**no stub ships**.

## A. Generated-at-build symbols (cannot exist as source on any platform)

| Stub | Location in copy | Why it is a stub | Production replacement |
|---|---|---|---|
| `eu.kanade.tachiyomi.R` (+`source.R`, `androidx.appcompat.R`) | `apprun/build/generated/desktop-stubs` (`GenDesktopStubsTask`) | AGP generates `R` from `res/` and AAR overlays. | Generated at build time from `<repo-root>/app/src/main/res` + `EXTRA_R_FIELDS` table in `GenDesktopStubsTask`. |
| `BuildConfig` (`eu.kanade.tachiyomi`, `tachiyomi.source`, etc.) | `apprun/build/generated/desktop-stubs` (`GenDesktopStubsTask`) | AGP generates `buildConfigField` constants (`HAS_LOCAL_OCR = true`, etc.). | Emitted directly at build time by `GenDesktopStubsTask`. |
| `databinding/*Binding` | `apprun/build/generated/desktop-stubs` (`GenDesktopStubsTask`) | ViewBinding codegen from XML layouts (`FrameLayout`-backed stubs). | Emitted automatically from XML layouts by `GenDesktopStubsTask`; error/overlay actions live in Compose. |
| `mihon.app.shizuku.IShellInterface` (**deleted**) | Excluded upstream `ShizukuInstaller`chain from `:apprun` | AIDL binder plumbing only. | Desktop uses `DesktopExtensionInstaller` / `DesktopAnimeExtensionInstaller` directly; stub deleted (§46). |

## B. Real library is Android-only (no JVM variant exists upstream)

| Stub / substitution | Why | Production replacement |
|---|---|---|
| `androidFrameworkStubs` (`org.robolectric:android-all`) — **removed** | Previously `compileOnly` for Android API 36 signatures (`Context`, `View`, `WebView`, …). Removed from all desktop modules and `desktop.versions.toml` in §42. | All desktop modules now compile directly against `:desktopand` (`bridgeApiElements`, `479` classes, exposing `android/**`, `dalvik/**`, `javax/microedition/**`, `org/json/**`, `desktopand/**` while excluding runtime-only `androidx/**` and `tachiyomi/**` overrides) and are gated by `CheckAndroidLinkageTask` (`0` gaps across `18,141` classes). |
| `dev.icerock.moko.resources` Android/JVM bridge | `:i18n*` compile as KMP `jvm("desktop")` with real MOKO JVM bundles, while `appdesktop` UI code calls Android `StringResource.getString(Context)` / `resourceId` / `StringDesc.toString(Context)`. | `:apprun` compiles against `resources-android` (`compileOnly`) and runs against `resources-jvm-patched.jar` (`PatchMokoJvm` + `desktopand.MokoBridge`). Long-term fork uses common MOKO `localized()` / `stringResource` directly. |
| `nl.adaptivity.xmlutil` — **removed**, replaced by the real module `io.github.pdvrieze.xmlutil:serialization:0.91.3` (Chimahon's own catalog notation) | Was stubbed for one iteration. | None — real dependency. |
| `markdown` — **removed** file-jars, replaced by real `com.mikepenz:multiplatform-markdown-renderer(-coil3):0.39.2` + IntelliJ markdown parser | — | None — real dependency. |
| AndroidX / Coil / Voyager / Kotlin-Android AARs in `desktopLibs` | Resolved from Maven/Google/JitPack via `gradle/desktop.versions.toml` and extracted from `.aar` to `classes.jar` by `buildSrc` `AarToJar` (`libs-test/` and `apprun/libs*` deleted). | **Gradle dependency declarations only** — no jar files in the repo; long-term fork swaps Android-only AARs for pure KMP/Desktop variants where needed. |
| `View.isDragged` extension stub | `isDragged/setDragged` are `@hide` framework APIs absent from `android.jar`. | Real implementation in the desktop `View` shim (drag state flag). |
| `com.google.android.material.button.MaterialButton` | The AAR class reads its shape and colours from Material styles, which have no desktop resources. | Outlined button leaf in the text colour, used by the reader's page error view. |
| `dialog` stub members (`alertTitle`, `positive/negativeButton`, `textInputLayout`, `textInputEdit`) | Layout-generated accessors. | Same as ViewBinding row: shell layer. |
| `i18n*`, `core:archive`, `core:metadata`, `source-local` | **Now compiled from source** as KMP `jvm("desktop")` modules in `settings.gradle.kts` (`libs-test/` jars deleted). | Already converted; `presentation-core/widget` and `flagkit` remain in `appdesktop` sources. |
| `android.graphics.pdf.PdfRenderer` | Part of the Android framework. | Renders pages with PDFBox. |

## C. Rule going forward

1. Never stub something Gradle can resolve — declare the dependency (proved by
   xmlutil/markdown working after switching from stubs to real modules).
2. Stub only (a) build-generated symbols, or (b) Android-only APIs that need a
   desktop **actual** in product code anyway.
3. Every remaining stub in this registry is a to-do item for `:app-desktop`
   production, not a design decision.
4. Nothing from deleted `libs-test/` directories or local Gradle caches is committed to the
   product repo; CI and fresh clones resolve artifacts and generate symbols via Gradle.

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
| `WebView` | `desktopand/android/webkit` | Off-screen Chromium page (JCEF, downloaded by jcefmaven on first use) drawn on the view's canvas; scripts, interfaces and popups go through the DevTools protocol. | JavaScript dialogs, file choosers, drag and drop, IME composition. |
| `CookieManager` | `desktopand/android/webkit` | Persistent cookie store shared with Chromium and `AndroidCookieJar`. | Keep. |
| `BroadcastReceiver`, `IntentFilter`, `Context.registerReceiver` | `desktopand/android/content` | Registration/no-op plumbing; no APK package broadcasts exist. | Bundle-install event channel from the desktop extension host. |
| `PackageManager` | `desktopand/android/content/pm` | Extension icon lookup wired via `ResourceTable.registerPackageIcon` / `ExtensionResources` + `ApplicationInfo.loadIcon`; empty archive package lists with API 33+ typed flags. | Desktop extension registry (`source.jar` bundles) answering the same queries, no APK runtime parsing. |
| `Handler`, `Message`, `IBinder`, `Looper` | `desktopand/android/os` | Main-thread post and delayed post on the AWT event thread; `Looper` recognizes Swing EDT as the main UI thread (fixing `LiveData.assertMainThread`). | Compose desktop/Dispatchers.Main; keep as compatibility leaf. |
| `View`, `ViewGroup`, `ViewParent`, `Drawable` | `desktopand/android/view`, `android/graphics/drawable` | Functional Android view hierarchy used by the real readers: measure/layout, touch dispatch, invalidation hooks, focus/scroll/state surface, and one-Skia-surface hierarchy rendering (`ViewHooks.render`). | Keep: the real `PagerViewer`/`WebtoonViewer`/SSIV are the product reader; no Compose reimplementation. |
| `Uri`, `DocumentsContract`, `Environment`, `Manifest`, `Settings`, `TextUtils`, `Formatter`, `DateUtils`, `Base64`, `ClipboardManager`, `PowerManager`, `LocaleList`/`LocaleManager`, `WebStorage`/`MimeTypeMap`, `ContentResolver`/`Cursor`/`ParcelFileDescriptor`, `XmlResourceParser` | `desktopand/android/{net,provider,os,text,content,webkit,database,app,view,widget}` | Functional `Uri` + `Uri.Builder` + `fromParts`/`encode`/`decode`/`equals`/`hashCode`, AWT system `ClipboardManager`, SI byte `Formatter`, `DateUtils`, `java.util.Base64`, `PowerManager` (unrestricted on desktop), `LocaleList`/`LocaleManager` for `AppCompatDelegate`, file-backed `ContentResolver`/`ParcelFileDescriptor`, `MimeTypeMap`, `WebSettings`/`WebStorage`, `XmlResourceParser`, `ViewConfiguration.{getScrollDefaultDelay,getScaledScrollBarSize}`, `LayoutInflater$Factory2`, and compile-time Android framework leaves (`479` compiled `:desktopand` classes). | Keep, expanded as app code needs; SAF flows map to desktop file/folder pickers and native dialogs. |
| `SQLException` / `SQLiteException` | `desktopand/android/database` | Exception types only (database runs on JDBC SQLite). | Not needed once SQLDelight desktop driver is the only database path; keep for catch clauses. |
| `AndroidSqliteDriver` | `apprun/src/jvmMain/kotlin/app/cash/sqldelight/driver/android/AndroidSqliteDriver.kt` | JDBC SQLite driver backing the upstream `AppModule` database factories so no `AppModule` or `SourceManager` copy is needed. | Keep, or switch `AppModule` directly to `JdbcSqliteDriver` via expect/actual in the fork. |
| `activity-compose` runtime jar + reflective launcher shim | `apprun/src/jvmMain/kotlin/androidx/activity/compose/ActivityResultLauncher.kt` | Constructs `ManagedActivityResultLauncher` around Swing `JFileChooser` pickers (`OpenDocument`). | Desktop file/folder pickers feeding the same launcher contract. |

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
- ~~Embedded Rhino 1.9.3~~ — **removed (§44)** alongside TeaVM transpiler (`URLClassLoader` + `dex2jvm` runs extensions directly in JVM).
- Desktop lifecycle KMP jars prepended to `:apprun` run classpaths for ReaderViewModel/SavedStateHandle.
- User-Agent: `NetworkPreferences.defaultUserAgent()` is the single source
  (user-editable); desktop seeds `Mihon/0.19.0` once only when unset, so
  custom values set in Settings are honored by `HttpSource`/`NetworkHelper`.

## F. Cleanup completed & remaining minor surfaces (2026-12-18)

Completed cleanup:
- Deleted `src/shims/`, `src/stubs/`, `transpiler/`, Rhino, Robolectric `android-all`, duplicate `buildSrc` plugins, copied `gradle/*.versions.toml` catalogs, `dex2jar`, and mobile APK installers (`IShellInterface` removed).
- Promoted all active desktop code into `desktop/apprun/src/jvmMain/kotlin/` + `desktop/desktopand/` (`479` classes), with build-generated symbols emitted by `GenDesktopStubsTask`.
- Gated all `android.*`/`dalvik.*`/`javax.microedition.*` calls via `:apprun:checkAndroidLinkage` (`18,141` classes verified, `0` gaps).

Remaining minor items:
1. Third-party AndroidX/Material internal resource lookups sit outside the `android.*` linkage gate and can be extended in `GenDesktopStubsTask.EXTRA_R_FIELDS` if hit.
2. Desktop Anime video playback (`aniyomi-mpv-lib` replacement via external `mpv`/IPC or `libmpv`) remains open (`handoff.md`).
6. **Inert `desktopand` leaves & AndroidX AAR internals:** inert `Drawable` (`draw` no-op), no-op `NotificationManager`, minimal `PackageManager`/`TypedArray`/`Resources` returns, immediate-apply `ViewPropertyAnimator`, and third-party AndroidX/Material AAR internals not covered by the `android.*` ASM gate.
