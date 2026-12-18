# Extension transpilation — gap audit of the TeaVM spike (HISTORICAL / SUPERSEDED)

> **Handoff notice (2026-12-18):** **SUPERSEDED.** Desktop extensions no longer use TeaVM, Rhino, or `source-api-patched.jar`. Released `.jar` extensions load directly via `URLClassLoader`, and `.apk` extensions convert in-process via vendored `dex2jvm`. See [strategy.md](strategy.md), [architecture.md](architecture.md), and [test-results.md](test-results.md) §§44, 52, 55.

- **Audited spike tree (archived/deleted):** `work/spike-teavm`
- **Date of evidence:** 2026-12-13 (file/log timestamps in the spike)
- **Guiding principle for the desktop port:** *least work* — reuse Chimahon
  code as-is (recompiled verbatim where needed), and add a bytecode patch or a
  stub method only where a concrete extension actually hits a TeaVM
  “was not found” / broken-JCL case. This audit inventories what the spike
  already does that way, what is still environmental (site blocking, not
  transpilation), and what is genuinely missing.
- **Method:** read `patcher/`, `stubsrc/`, `src/`, `chimahon-cf/`, `pom.xml`,
  `run-extension.ps1`, `run-spike.js`, `README.md`; decoded all 39 `*.log` +
  2 `*.txt` files at the spike root (PowerShell redirection ⇒ UTF-16LE) and
  extracted every distinct `… was not found` / `NoSuch*` line. No spike or
  Mihon/Chimahon code was modified for this audit.

Pipeline recap (`run-extension.ps1 <jar>`, `README.md:37-60`):

1. `PatchInjekt` (extension JAR + Injekt jars)
2. `PatchReflective` (all jars → `lib-patched3/`)
3. TeaVM JS (`asyncEnabled`, `COMMON_JS`, `FULL` optimisation in `pom.xml:261-268`)
4. Node runner `run-spike.js` (curl / Python-PIL / Edge-CDP / `vm` host bridges)

---

## 1. Stub layer inventory (`stubsrc/`)

`stubsrc/` contains **100 `.java` files**. They compile (with the Kotlin
bridges in `src/main/kotlin/spikehost/`, §1.8) into the misleadingly-named
`okhttp-stub.jar` — **190 entries, 162,714 bytes** at
`lib-patched3/okhttp-stub.jar` (162,549 bytes in the `lib-patched2/` copy).
That jar is on the TeaVM classpath (`pom.xml:72-79`, patched copy in
`lib-patched3/`). Pretty much everything that is not a real library is in it.

| Package (under `stubsrc/`) | Files | What exists / character |
|---|---|---|
| `android.graphics` | 6 | `Bitmap` (136 L, pixel-array backed, `createBitmap`/get/setPixel), `BitmapFactory` (80 L, host-bridge decode), `Canvas` (116 L), `Paint` (42 L), `Rect` (61 L), `RectF` (75 L) |
| `android.os` | 2 | `Build` (constants only), `LocaleList` (single default locale) |
| `android.util` | 1 | `Base64` (manual codec) |
| `android.webkit` | 7 | `CookieManager` (95 L, in-memory store), `WebView` (137 L, host-bridge backed), `WebSettings`, `WebViewClient`, `WebResourceRequest/Response`, `ValueCallback` — added for the Chimahon CF module, §1.9 |
| `android.widget` | 1 | `Toast` (constants only, 8 L) |
| `androidx.core.content` | 1 | `ContextCompat.getMainExecutor` — runs inline (single-threaded) |
| `app.cash.quickjs` | 1 | `QuickJs` (60 L) — see below |
| `com.google.re2j` | 2 | `Pattern`/`Matcher` delegating to `java.util.regex` |
| `eu.kanade.tachiyomi` (+ `network`, `network.interceptor`) | 4 | `AppInfo`, `NetworkHelper`, `UncaughtExceptionInterceptor`, `UserAgentInterceptor` |
| `java.*` (see §1.5) | 23 | locks/atomics, crypto exceptions, pure-Java digests/AES, `Collator`, `CountDownLatch` |
| `javax.crypto` (+`spec`) — counted in `java.*` above | 4 | `Cipher`, `SecretKey`, `SecretKeySpec`, `IvParameterSpec` |
| `okhttp3` (+`brotli`, `zstd`) | 32 | 28 in `okhttp3/` + 2 + 2; the big one, §1.1 |
| `okio` | 11 | byte-array-backed `Buffer` etc., §1.2 |
| `spikehost` | 9 | Java fix helpers, §1.7 (plus 4 Kotlin files in `src/`, §1.8) |
| **Total** | **100** | |

### 1.1 `okhttp3/*` (32 files) — functional subset over the host bridge, several intentional pass-throughs

Functional core: `OkHttpClient` (462 L — interceptor chain, sync `execute()`,
`enqueue()` that just executes inline at `OkHttpClient.java:139-141`,
redirect/cookie handling in the stub itself), `Request`/`Response`/
`ResponseBody`/`RequestBody` (+`RequestBodyKt` top-level factories, and
`RequestBody.Companion.create` in **both** argument orders,
`RequestBody.java:32-55`), `Headers`, `HttpUrl` (369 L), `Cookie` (168 L,
including the `Companion` *field* at `Cookie.java:62` — added after a
TeaVM “field was not found”, §3), `CookieJar`, `MediaType`, `FormBody`,
`MultipartBody`, `CacheControl`, plus internal `JsonMini`/`Base64Mini` for the
host-bridge protocol.

Intentionally minimal/pass-through (transport is the host bridge’s job):

- `CompressionInterceptor`, `brotli/BrotliInterceptor`,
  `zstd/ZstdInterceptor` — `chain.proceed(request)` only; brotli/zstd/gzip
  decompressors are pass-through (curl `--compressed` / the browser handles
  encoding negotiation).
- `Cache` — no-op (`size()=0`, empty `evictAll/close/delete`).
- `Dispatcher` — stores limits, no threads, `cancelAll` no-op.
- `Address`, `Route`, `Connection`, `Dns` — type-only shims.
- `Cookie.parse` — `expires=` is approximated away (only `max-age=` computed);
  real expiry is not modelled.

`eu.kanade.tachiyomi.network.NetworkHelper` (`stubsrc/eu/kanade/tachiyomi/network/NetworkHelper.java`,
48 L) wires the client exactly like Chimahon: `AndroidCookieJar` +
`UncaughtExceptionInterceptor` + `UserAgentInterceptor` +
`CloudflareInterceptor(context, cookieJar, …)` (`NetworkHelper.java:20-25`),
hard-coded Chrome-124 UA, `getCloudflareClient() == getClient()`.
`UncaughtExceptionInterceptor` (15 L) is a pure pass-through whose class name
is asserted by KeiSource’s client checks; `UserAgentInterceptor` (23 L) only
ensures a UA header. `AppInfo` returns fixed version strings.

### 1.2 `okio/*` (11 files)

Byte-array-backed `Buffer` (335 L), `BufferedSource/Sink`, `ByteString`,
`Okio`/`OkioKt` helpers, `InflaterSource` (slurp + inflate), `Source`/`Sink`
interfaces. `Timeout` is a no-op (43 L) and `AsyncTimeout` is minimal —
timeouts are not enforced in the spike (the host `curl` has no `--max-time`
either, §4).

### 1.3 `android.*` (17 files) — mostly minimal, three functional pieces

- **Functional:** `Bitmap`/`BitmapFactory` (pixel-backed; decode via
  `__chimahon_bitmap_decode`, encode via `__chimahon_bitmap_encode`, §4),
  `Canvas` (nearest-neighbour `drawBitmap` ×4 overloads, `scale/translate`,
  `save/restore/restoreToCount` transform stack), `Rect`/`RectF`, `Base64`,
  `CookieManager` (in-memory (domain→cookies) store — enough for Chimahon’s
  `AndroidCookieJar`), and `WebView` (`loadUrl` → `HostBridge.webviewSolve`,
  stores returned cookies into `CookieManager`, fires
  `onReceivedHttpError`/`onPageFinished` **synchronously**,
  `android/webkit/WebView.java:46-65`).
- **Minimal:** `Paint` (color/alpha/filter flags only), `Canvas.rotate`
  is *ignored* (`Canvas.java:22-24`), `Build`/`Toast` constants,
  `LocaleList` single-locale, `WebSettings`/`WebViewClient`/
  `WebResource*`/`ValueCallback` field/callback shells.

`Context`/`Application`/`SharedPreferences`/`Uri` etc. are **not** in
`stubsrc/` — they come from the Alvif platform-compat jar on the spike
classpath (`lib/platform-compat.jar`, stripped copies in `lib-patched2|3/`),
which the README calls “reference-only … stripped” (`README.md:74`).

### 1.4 `androidx/*` and `app.cash.quickjs`

- `androidx.core.content.ContextCompat` (13 L): `getMainExecutor` runs the
  runnable inline. This is load-bearing for Chimahon’s `WebViewInterceptor`:
  the WebView work completes before `CountDownLatch.await()` (§1.5).
- `app.cash.quickjs.QuickJs` (60 L): only `create()/evaluate(String[,String])/
  close()` are real (backed by `HostBridge.quickjs*`, §4).
  `compile/execute/set/get` throw `UnsupportedOperationException`
  (`QuickJs.java:33-47`) — no extension tested so far needs them.

### 1.5 `java.*` + `javax.crypto` (23 files) — compiled `--release 8`

All `java.*`/`javax.*` stubs carry “Compiled with --release 8” headers
(`java.*` packages cannot be compiled on modules). Two are genuinely
functional pure-Java implementations; the rest are single-threaded shells:

- **Functional:** `javax.crypto.Cipher` (331 L — AES ECB/CBC,
  PKCS5/7/NoPadding, S-box generated at runtime) and
  `java.security.MessageDigest` (334 L — MD5/SHA-1/SHA-256). These are what
  make AquaManga’s AES decrypt path work (`README.md:13,69-70`).
- **Shells:** exception types (`GeneralSecurityException`,
  `InvalidKeyException`, `NoSuchAlgorithmException`,
  `InvalidAlgorithmParameterException`, `SocketTimeoutException`,
  `RejectedExecutionException`), marker interfaces (`Key`, `SecretKey`,
  `AlgorithmParameterSpec`, `KeySpec`, `IvParameterSpec`/`SecretKeySpec`
  are data holders), `java.text.Collator` (case-insensitive lexicographic —
  not real collation).
- **Concurrency (all single-threaded semantics):**
  `locks/ReentrantLock` (`lockStub/unlockStub/tryLockStub` reentrant counter —
  note the `Stub` suffix, required by patcher rule R8, §2),
  `ReentrantReadWriteLock` (no-op counters), `LockSupport.park*` returns
  immediately, `StubCondition` no-op, `AtomicReferenceArray` over a plain
  array, and `CountDownLatch` (33 L — `await()` never blocks; correct only
  because the WebView stub runs inline first). `CountDownLatch` was added
  late, after a TeaVM error (§3).

### 1.6 `com.google.re2j` (2 files)

`Pattern`/`Matcher` delegate straight to `java.util.regex`. RE2-only syntax
would silently misbehave; nothing tested so far exercises that.

### 1.7 `spikehost/*` Java helpers (9 files in `stubsrc/spikehost/`)

These exist only because TeaVM’s JCL is broken for the corresponding JDK APIs
(patcher rules R12–R20 route calls here, §2): `CharsetFix` (manual UTF-8
encode/decode — must not call the APIs it replaces), `DateFix`
(`today/atZoneUtc/formatTemporal`, manual civil-date math), `ReaderFix`
(UTF-8 `InputStreamReader`/`OutputStreamWriter` replacement), `PropertiesFix`
(manual `Properties.load/store`), `ResourceBundleFix` (manual
`PropertyResourceBundle` load + `getString/getObject/containsKey`),
`ResourceFix` (classloader/`URL` resources via `__chimahon_resource`),
`LocaleFix.forLanguageTag`, `GenreJoin.join` (for patcher-added
`setGenres(List)`), and `HostBridge` (§4).

### 1.8 Kotlin bridges in `src/main/kotlin/spikehost/` (4 files)

Part of the spike module proper (`pom.xml` compiles `src/main/kotlin`):
`SyncDispatchers.kt` (`SyncDispatcher` runs blocks inline;
`IO/Default/Main/Unconfined` all point at it), `RunBlockingBridge.kt`
(`startCoroutine` + require synchronous completion, else throw),
`SyncInvoke.kt` (same sync-drive trick; also contains `SMangaUpdateFix`
used by patcher-injected `SMangaUpdate` ctor), `JsonConfig.kt`
(lenient host `Json` singleton registered by the harness).

### 1.9 The Cloudflare pass-through stub → recompiled Chimahon module (`chimahon-cf/`)

**There is no `CloudflareInterceptor` stub in `stubsrc/` any more.** The old
pass-through (visible in pre-CF logs as
`[stub] interceptor #2: eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor`
in `run-aqua.log`/`run-leer.log`) was replaced by a recompiled Chimahon
module — the first on the PC-port path and the template for least-work
reuse (`README.md:76-89`):

- **Module:** `chimahon-cf/pom.xml` (84 L). Kotlin 2.4.10, coroutines 1.11.0,
  real **OkHttp 5.4.0**, jsoup 1.22.2; okio pinned to 3.9.0 only because 3.17
  (OkHttp 5.4’s ask) is not in the offline cache (`pom.xml:44-49`).
  `android-platform.jar` (14,699 bytes, system scope) supplies the
  Context/webkit/widget surface; the pom explicitly notes `okhttp3.*` is
  *not* included there “so real OkHttp is sole provider” (`pom.xml:50-58`).
- **Sources (7 `.kt` files):** three are Chimahon’s own, per the pom/README
  “byte-identical (hash-verified, unedited)” copies from `mihon/core/common`:
  `…/network/interceptor/CloudflareInterceptor.kt` (157 L),
  `…/network/interceptor/WebViewInterceptor.kt` (106 L),
  `…/network/AndroidCookieJar.kt` (55 L). Four small glue files are ours:
  `…/util/system/CfPlatformStubs.kt` (30 L — `WebViewUtil.supportsWebView=true`,
  `DeviceUtil=false/false`, `isOutdated()=false`, JS/domStorage on, toast no-op),
  `tachiyomi/core/common/util/lang/LaunchUI.kt` (9 L — returns empty `Job()`,
  only used on the never-taken no-WebView branch),
  `tachiyomi/core/common/i18n/StringResourceExt.kt` (16 L) and
  `tachiyomi/i18n/MR.kt` (13 L) stand-ins.
- **Built jar exists:** `lib-patched2/chimahon-cf.jar` — **30,329 bytes,
  2026-12-13 12:03:22**, 33 zip entries / 17 classes (the 3 Chimahon classes
  + `CloudflareBypassException` + glue). Wired into the spike at
  `pom.xml:83-89` (`systemPath …/lib-patched2/chimahon-cf.jar`). Crucially,
  `run-extension.ps1:16-30` does **not** list `chimahon-cf.jar` among the
  `PatchReflective` inputs — it is compiled against real OkHttp, then
  transpiled against the *stub* OkHttp signatures at TeaVM time.
- **Why a separate module:** the logs in `mvn-compile.log`…`mvn-compile4.log`
  show the earlier attempt to compile `CloudflareInterceptor.kt` inside the
  spike module against the stub OkHttp failing with unresolved
  `toHttpUrl` and “field … is private” errors (`Response.code/request`,
  `Request.url/headers`, `Cookie.name`). Compiling against real OkHttp 5.4
  and shipping bytecode sidesteps all of that — detection/retry/latch logic
  is Chimahon’s verbatim; only transport stays ours (`android.webkit.*`
  stubs + `__chimahon_webview_solve`, §4).
- **Deduplication:** duplicate CF classes were stripped from the
  platform-compat copy actually used: `lib-patched3/platform-compat-stripped3.jar`
  (62 entries, 58,123 bytes) contains **no** `Cloudflare*`/`AndroidCookieJar`
  classes (verified by jar listing), so `chimahon-cf.jar` is the sole
  provider. The older unstripped copies still exist in `lib/` and
  `lib-patched2/platform-compat*.jar` — do not put those back on the classpath.

---

## 2. Patcher rules inventory

Two ASM tools in `patcher/` (compiled to `patcher-classes/`):
`PatchInjekt.java` (15,107 bytes, 334 L) + `Types.java` (3,602 bytes, 132 L),
and `PatchReflective.java` (60,034 bytes, 1,088 L).

### 2.1 `PatchInjekt` — kill `FullTypeReference` reflection

TeaVM has no `Class.getGenericSuperclass()` reflection, which is how
`uy.kohesive.injekt.api.FullTypeReference` captures its type argument.
`PatchInjekt` recovers the type from the class’s generic *signature* instead:

- `superclassTypeArg()` (`PatchInjekt.java:99`): parse the first superclass
  type argument out of the signature (handling `RAW/PARAM/VAR/ARRAY/WILD_UP/
  WILD_LOW` type nodes).
- `FtrVisitor` (`:165`): in `FullTypeReference` itself, rewrite `<init>()V`
  to set `type = null`, make the `type` field non-final, and add a real
  `<init>(Type)V` ctor.
- `SubclassVisitor` (`:234`): in every direct subclass, replace
  `INVOKESPECIAL FullTypeReference.<init>()V` with
  `emitType(typeArg); <init>(Type)V`.
- `emitType()` (`:125`): `RAW`→`LDC Class`, `VAR`→`Object`, `PARAM`→
  `spike/Types.parameterized`, `ARRAY`→`Types.arrayOf`,
  wildcards→`Types.wildcardUpper/Lower`. `Types.java` provides those three
  `Type` implementations; `--add-types` injects `spike/Types.class`
  (+ inners) into the patched injekt-api jar (`:311-330`).
- Per run this patches **2 classes in the extension jar** (e.g.
  `keiyoushi/c/b.class`, `keiyoushi/c/d.class` for MangaDex — see any
  `run-*.log` `[1/4]` section) plus the Injekt jars.

### 2.2 `PatchReflective` — the workhorse (rules R6–R20 + class transforms)

Entry: `main()` (`PatchReflective.java:998`) builds a cross-jar field index
(Phase 0), patches methods (Phase 1), relaxes access + writes jars (Phase 2).
`HierarchyWriter` (`:48`) supplies a hierarchy-aware `getCommonSuperClass`
for frame computation; if frame computation still fails for a class, the
original bytes are kept with a `WARN … (keeping original)` (`:1059-1068`;
README notes this hits 4 stub classes).

**Core reflective rewrite — `patchMethod()` (`:867`, no R-number):**
pattern `LDC Class; LDC "field"; Class.getDeclaredField; … aload obj; aload
val; Field.set/get` (scan window 40 insns) → direct `PUTFIELD`/`GETFIELD`,
with the target field relaxed to `public` non-final in Phase 2. Unresolvable
sites are left for the reflection policy (`SpikeReflectionPolicy`). In
practice every run logs exactly **1 site**:
`eu/kanade/tachiyomi/source/online/HttpSource#headers$delegate`.
The `runBlocking/dispatch` counter in the same logs is **1,256–1,268 sites**
per extension — that bulk is the rules below.

**Method-level rules — `patchDispatchAndRunBlocking()` (`:94`):**

| Rule | Location | neutralises → replacement |
|---|---|---|
| (unlabelled) | `:123-128` | `BuildersKt.runBlocking/runBlocking$default` → `spikehost/RunBlockingBridge` (sync-drive, throw on async suspend) |
| (unlabelled) | `:175-181` | `Dispatchers.IO/Default/Main/Unconfined` GETSTATIC → `spikehost/SyncDispatchers` inline dispatcher |
| **R7** | `:96-118` | `Locale.getLanguage/getCountry/toLanguageTag` → `POP` + `"en"/"US"/"en-US"` (JCL returns undefined) |
| (unlabelled) | `:134-138` | `Locale.forLanguageTag` → `spikehost/LocaleFix` |
| **R12** | `:139-144` (+ `isSupported` `:129-133`) | `Charset.forName/isSupported` → `spikehost/CharsetFix` (UTF-8 fallback) |
| (unlabelled) | `:145-149,495-502` | `String.getBytes(String)` → `CharsetFix.getBytes(String,String)` |
| **R13a** | `:188-215` | `String.getBytes()` / `getBytes(Charset)` → `CharsetFix` helpers |
| **R13b** | `:216-262` | `new String(byte[]…)` ctors (3 forms, ≤20-insn window, no labels) → `CharsetFix.newString*` |
| **R14** | `:263-300` | `LocalDate.now()`→`DateFix.today`; `DateTimeFormatter.format`→`DateFix.formatTemporal`; `LocalDate.atZone`→`DateFix.atZoneUtc` (TeaVM JCL time data broken) |
| **R15** | `:301-336` | `Properties.load/store` (4 overloads) → `PropertiesFix.*` (JCL uses ISO-8859-1 internally) |
| **R16** | `:337-374` | `new PropertyResourceBundle(InputStream/Reader)` → `ResourceBundleFix.load*` (uninitialised instance discarded via SWAP/POP) |
| **R17** | `:375-422` | `new InputStreamReader/OutputStreamWriter(stream[,charset])` → `ReaderFix.readerFor/writerFor` (manual UTF-8; JCL ISO-8859-1 decoders broken) |
| **R18** | `:423-452` | `ClassLoader/Class.getResourceAsStream` → `ResourceFix.open/openClass` (host serves JAR entries) |
| **R19** | `:453-479` | `ResourceBundle/PropertyResourceBundle.containsKey/getString/getObject` → `ResourceBundleFix` statics |
| **R20** | `:150-162,480-494` | `Class.getResource`, `URL.openStream`, `TextStreamsKt.readText(URL)` → `ResourceFix.resourceUrl/openUrl/readTextUrl` |
| **R8** | `:163-174` | `ReentrantLock/Lock/ReadLock/WriteLock.lock/unlock/tryLock/lockInterruptibly` → `…Stub` renames (TeaVM intrinsifies the real ones to `$lock/$unlock`, absent on stub classes) |
| **R9** | `:503-520` | `monitorenter`/`monitorexit` → `POP` (single-threaded; also avoids TeaVM `$lock` generation on stubs) |
| (unlabelled) | `:182-186,521-540` | `Thread.setContextClassLoader` → `POP,POP`; `getContextClassLoader` → `ACONST_NULL` |

**`patchLocaleBuilder()` — R6 (`:544-611`):**
`new Locale$Builder(); setLanguage(x); build()` (no other `set*`, no labels,
30-insn window) → just `x` if `.toLanguageTag()` follows, else `new Locale(x)`.

**Class-level transforms — `applyClassTransforms()` (`:637-864`, plus
`generateThumbnailClass()` `:930-996`):**

- **Duration-mangled overloads** (`:617-635,638-650`): synthesise
  `CacheControl$Builder.maxAge/maxStale/minFresh/staleWhileRevalidate` and
  `OkHttpClient$Builder.connect/read/write/callTimeout` mangled
  `-LRDsOJo` variants delegating to the `(int/long,TimeUnit)` forms
  (Kotlin inline-class `Duration` mangling vs. the Java stub signatures).
- **`FormBody$Builder` synthetic ctor** (`:651-671`): add
  `(Charset,int,DefaultConstructorMarker)V` delegating to `()V` if absent.
- **`SMangaUpdate(Function1,Function1,Function1)` ctor** (`:672-706`):
  injected, delegating to `spikehost/SMangaUpdateFix` (`SyncInvoke`) —
  Mihon lib-1.6 lambda API vs. the Alvif stub source-api.
- **`SChapter` scanlators/thumbnail** (`:707-773` + `:930-996`):
  abstract accessors on the `SChapter` interface; fields+accessors on
  `SChapterImpl` with `scanlators = emptyList()` injected before every
  `<init>` RETURN; and a generated `SChapter$Thumbnail` class
  (`url:String`, `aspectRatio:double`, `(String)` ctor defaults ratio 1.0)
  written into the source-api jar (`:1078-1083`).
- **`SManga.setGenres(List)` shim** (`:774-796`): if only `setGenre(String)`
  exists, add `setGenres(List)` = `GenreJoin.join` + `setGenre`.
- **Strip `@DebugMetadata`** (`:797-803`): TeaVM cannot instantiate it;
  absence reads as release mode to coroutines.
- **Neutralise `ModuleNameRetriever`, `DebugMetadataKt`,
  `StackTraceRecoveryKt`** (`:804-863`): replace all method bodies with
  return-default (`0/false/null`), clear try/catch, keep the LVT (TeaVM
  NPEs if it vanishes); `StackTraceRecoveryKt` gets arg0-rethrow/return-arg
  semantics and an empty `<clinit>`.

Pipeline note: `run-extension.ps1:16-30` runs `PatchReflective` over the
extension jar, injekt-api/core, source-api, platform-compat-stripped3,
okhttp-stub (from `lib-patched2/`), coroutines, stdlib, jsoup,
serialization ×4 and rxjava — then renames `source-api-patched.jar` →
`source-api.jar` etc. into `lib-patched3/`. `chimahon-cf.jar` is
deliberately excluded (§1.9).

---

## 3. Known missing-API encounters (from run logs)

All 28 `run-*.log` files present at the spike root were decoded and searched
(together with the other `*.log`/`*.txt`). There are exactly **9 distinct**
`[ERROR] … was not found` lines. **All 9 were fixed** — by stub additions in
every case except `AndroidCookieJar`, which the `chimahon-cf` module
provides. No `NoSuchMethodError`/`NoSuchFieldError` runtime failures appear
in any log; the remaining failures are environmental (§3.2).

### 3.1 The 9 distinct TeaVM “was not found” errors — all fixed

| # | Error (verbatim) | First log | Fix (present-day evidence) | Verified by |
|---|---|---|---|---|
| 1 | `Class android.graphics.RectF was not found` (×2) | `run-alphapolis.log` 11:39:00 | `stubsrc/android/graphics/RectF.java` (75 L, mtime 11:39:33) | `run-alphapolis3.log` transpiles with no `[ERROR]` |
| 2 | `Method android.graphics.Canvas.drawBitmap(Landroid/graphics/Bitmap;Landroid/graphics/Rect;Landroid/graphics/RectF;Landroid/graphics/Paint;)V was not found` | `run-alphapolis.log` | `Canvas.drawBitmap(Bitmap,Rect,RectF,Paint)` (`Canvas.java:47-51`) | as above |
| 3 | `Method android.graphics.Canvas.scale(FF)V was not found` | `run-alphapolis.log` | `Canvas.scale` (`Canvas.java:12-15`) | as above |
| 4 | `Method okhttp3.RequestBody$Companion.create(Ljava/lang/String;Lokhttp3/MediaType;)Lokhttp3/RequestBody; was not found` (×3) | `run-alphapolis.log` | `RequestBody.Companion.create(String,MediaType)` (`RequestBody.java:37-39`; comment: “Real OkHttp order”) | as above |
| 5 | `Method android.graphics.Canvas.save()I was not found` | `run-alphapolis2.log` 11:40:16 | `Canvas.save/restore/restoreToCount` (`Canvas.java:26-45`, mtime 11:40:23) | `run-alphapolis3.log` (11:41:16) reaches “[3/4] TeaVM compile” clean |
| 6 | `Method android.graphics.Canvas.restore()V was not found` | `run-alphapolis2.log` | same as #5 | as above |
| 7 | `Class eu.kanade.tachiyomi.network.AndroidCookieJar was not found` | `run-mangasin-reuse.log` 11:59:30 | **Not a stub:** provided by `lib-patched2/chimahon-cf.jar` (built 12:03:22) | `run-mangasin-reuse3.log` SPIKE OK (see #8/#9 for the steps in between) |
| 8 | `Field okhttp3.Cookie.Companion was not found` | `run-mangasin-reuse2.log` 12:03:58 | `public static final Companion Companion` field (`Cookie.java:62`, stub mtime 12:04:12) | `run-mangasin-reuse3.log` 12:05:36 SPIKE OK |
| 9 | `Class java.util.concurrent.CountDownLatch was not found` | `run-mangasin-reuse2.log` | `stubsrc/java/util/concurrent/CountDownLatch.java` (33 L, same 12:04:12 batch) | as above |

Timestamps corroborate the causal chain: each stub mtime is minutes after
its error log and before the next, error-free run. This is the least-work
loop working as intended — TeaVM enumerates the missing surface
(`stopOnErrors=false` in `pom.xml:263`), one small stub/module addition per
error, re-run.

Two related non-“was not found” encounters, also resolved:

- `mvn-compile.log`…`mvn-compile3.log`: compiling Chimahon’s
  `CloudflareInterceptor.kt` against the *stub* OkHttp inside the spike
  module failed (`Unresolved reference 'toHttpUrl'`, private-field access).
  Resolved by the separate `chimahon-cf` module against real OkHttp (§1.9),
  **not** by loosening stub visibility.
- `teavm-debug.txt` (04:54): TeaVM itself failed with
  `Illegal stack state at 9`. Superseded — `teavm-out.txt` (12:06) and
  `teavm-wasm.log` both end in BUILD SUCCESS (1,947 / 1,962 classes). The
  per-class “keep original bytes + warn” fallback in `PatchReflective`
  (§2.2) is the likely mitigation; no recurrence in later logs.

### 3.2 Still open — but environmental, not missing-API

- **Alphapolis** (`run-alphapos-node.log` 11:41:28, the latest Alphapolis
  run): transpiles and executes; `GET …/manga/official/ranking?category=total
  -> 202` (2,024 bytes bot-check page), `POPULAR count=0`, then the harness
  dies with `SPIKE FAIL: java.lang.IndexOutOfBoundsException` indexing the
  empty list. Same environmental class as pre-CF Mangasin (README:98-99).
  Its `Canvas`/`RectF` stubs (#1–#6) were needed only for TeaVM
  *reachability* — the unscrambler path has not yet run against real pixels.
- **Mangasin CDN images** (`run-mangasin-cf2…cf6.log`, `run-mangasin-reuse3.log`):
  main site now passes (POPULAR 40 / CHAPTERS 227 / PAGES 16), but every
  first-image fetch to `s1.m440.in/…/83102_1.jpg` returns **403** (4,543-byte
  HTML block page) via curl — a direct-navigation hard block on a *different*
  host than the cleared one. Harness still prints `SPIKE OK` because it does
  not fail on image status; read the log lines, not the banner.
- Four logs are staging-only truncations with no run output —
  `run-mangadex.log`, `run-mangasin.log`, `run-mangasin-cf.log` (~2 KB each,
  end at “[4/4] Run”) and `run-alphapolis3.log`. These are pipeline captures
  cut by the script’s `Select-Object -Last`, superseded by the `-min` /
  `-node` logs; not failures.

---

## 4. Host bridge inventory

### 4.1 Java side — `stubsrc/spikehost/HostBridge.java` (158 L)

Eight `@JSBody` natives, one per global:

| `HostBridge` method | JS global | Purpose |
|---|---|---|
| `http(String json)` | `__chimahon_http(json)` | one synchronous HTTP round-trip; JSON in/out (§4.2) |
| `webviewSolve(url, ua, headersJson, oldCf)` | `__chimahon_webview_solve` | WebView/CDP solve behind the `android.webkit.WebView` stub; returns cookies+status JSON |
| `bitmapDecode(b64)` | `__chimahon_bitmap_decode` | image bytes → `{w,h,pixels}` (ARGB32, base64) |
| `bitmapEncode(format,w,h,pixelsB64)` | `__chimahon_bitmap_encode` | pixels → encoded image base64 |
| `resource(path)` | `__chimahon_resource` | JAR entry bytes → base64 (or `null`) |
| `quickjsCreateRaw()` / `quickjsEvalRaw(id,code)` / `quickjsCloseRaw(id)` | `__chimahon_quickjs_create/eval/close` | QuickJS-context lifecycle; eval returns an envelope string |

Pure-Java helpers around them: `quickjsEval` decodes the
`{"t":"s\|n\|b\|z","v":…}` envelope into `String/Double/Boolean/null`;
hand-rolled base64 encode/decode and `jsonInt/jsonString` substring parsers
(naive escape handling — fine for the bridge’s own JSON, not general JSON).

### 4.2 JS side — `run-spike.js` (196 L, Node spike implementations)

- **`__chimahon_http(json)`** (`:45-94`): parses `{method,url,headers:[[n,v]…],
  bodyBase64}`, runs `curl -sS -i --compressed --max-redirs 0` via
  `spawnSync` (redirects are followed by the stub `OkHttpClient`, not curl),
  splits head/body at the first CRLFCRLF, returns
  `{code,message,protocol,headers,bodyBase64}`. 128 MB `maxBuffer`; **no
  curl timeout**. *Browser-transport branch* (`:49-70`): if the host (or its
  parent domain) is in `cfBrowserHosts`, the request is instead fetched
  inside Edge via `cf-clearance.js` (`CF_FETCH_ONLY=1`, method/body/headers
  forwarded minus Cookie/UA/Host/Content-Length, 120 s timeout) and only a
  synthetic `content-type` header is synthesised back; on failure it falls
  back to curl.
- **`__chimahon_webview_solve`** (`:32-43`): `spawnSync node cf-clearance.js
  <url> <ua> <oldCf>` (180 s), parses the helper’s last stdout line; on
  success adds host + parent domain to `cfBrowserHosts`. `cf-clearance.js`
  drives Edge (headless, or `CF_HEADED=1`) over CDP port 9333 with profile
  dir `cf-edge-profile/`, waits ≤30 s (90 s headed) for a *new*
  `cf_clearance`, and deliberately does **not** pass `--user-agent`
  (clearance is UA-bound; the caller retries with the browser’s own UA).
- **`__chimahon_bitmap_decode/encode`** (`:98-138`): `spawnSync python` +
  PIL per call; decode packs RGBA→ARGB32, encode unpacks. Fallbacks are
  lossy: decode→1×1 red pixel, encode→returns the raw pixels unchanged.
- **`__chimahon_resource(path)`** (`:141-151`): `readFileSync` under
  `EXT_RES_DIR` (default: the hard-coded
  `F:\sohil\github\pc-port\work\ext-resources\current`, filled by
  `run-extension.ps1`’s `jar xf`), base64 out, `null` on any error.
- **`__chimahon_quickjs_create/eval/close`** (`:157-181`): Node `vm`
  contexts in a `Map` (console swallowed, `globalThis=self`,
  `runInContext` timeout 10 s). Eval returns only `s/n/b/z` envelopes
  (anything else is `String(result)`; errors come back as
  `{t:"s",v:null,error:…}` and are effectively swallowed by the Java side).

### 4.3 Sync model and limitations

Everything is **synchronous and single-threaded**: `@JSBody` calls block,
the Node bridges `spawnSync` subprocesses, coroutines are patched to inline
dispatchers (§2.2) and `RunBlockingBridge`/`SyncInvoke` *throw* if a block
suspends asynchronously. The whole stub layer leans on this: monitors→POP,
locks→counters, `CountDownLatch.await()`→no-op (safe only because the
`WebView` stub invokes callbacks inside `loadUrl`), `OkHttpClient.enqueue`
→ inline `execute()`. Consequences for the port:

1. Any extension path that genuinely suspends (async IO completion, parallel
   page fetches on real dispatchers, flow collection) will either run
   serially-inline (fine) or throw `runBlocking would block…` (visible in
   logs as a spike failure, easy to attribute).
2. CF only works because the solve is a blocking subprocess; the *cleared
   host* must then also be fetched through the browser — curl/WinHTTP TLS
   fingerprints are challenged despite a valid `cf_clearance`
   (`run-spike.js:12-14`, README:87-89). Sub-hosts not yet in
   `cfBrowserHosts` (Mangasin’s `s1.*` CDN image host) still 403.
3. No timeouts on the curl path, no streaming (whole bodies in memory,
   128–256 MB buffers), no `Range`/resumable support on the bridge.
4. Final-host mapping (stated in both files’ headers): QuickJS global
   backed natively (WinHTTP/Ktor), WebView2 instead of Edge-CDP, a native
   image codec instead of Python/PIL — the *signatures above are the
   contract to keep*.

---

## 5. Verified extension results

Source: `README.md:7-35,91-99` cross-checked against the `run-*.log` files.
“Image” = first page image fetch through the client/interceptor chain.
Sizes are minified `classes.js` at FULL optimisation where the README states
them; JP-test sizes were not recorded.

| Extension | Family | Popular | Details | Chapters | Pages | Image | `SPIKE OK` log | `classes.js` size |
|---|---|---|---|---|---|---|---|---|
| **AsuraScans** (en) | Custom JSON API | ✅ 20 | ✅ | ✅ 105 (log) | ✅ 25 | ✅ 200 WebP | `run-asura-min.log`, `run-asura-reuse.log` | **3,239 KB** |
| **MangaDex** (all) | Official API, SourceFactory (62 sources) | ✅ 20 | ✅ | ✅ 29 | ✅ 28 | ✅ (harness URL-join detail) | `run-mangadex-min.log` | **2,546 KB** |
| **AquaManga** (en) | Madara multisrc, HTML/Jsoup + AES decrypt | ✅ 24 (log) | ✅ | ✅ 951 (log) | ✅ 41 | ✅ 200 WebP, 92,600 B | `run-aqua-min.log`, `run-aqua.log` | **3,765 KB** |
| **LeerCapitulo** (es) | HTML (no synchrony in JAR) | ✅ | ✅ | ✅ | ✅ 8 | ✅ 200 WebP, 678,464 B | `run-leer.log` | not stated |
| **Mangasin** (es) | synchrony/QuickJS bundled | ✅ 40* | ✅ | ✅ 227 | ✅ 16 | ❌ 403 (`s1.m440.in` CDN, curl) | `run-mangasin-cf2…cf6.log`, `run-mangasin-reuse3.log` | not stated |
| **RawNaver** (ja.rawxz) | Madara-style WP (rawnaver/rawkis) | ✅ 40 | ✅ | ✅ 188 | ✅ 1 | ✅ 200 JPEG, 5,464,508 B | `run-rawnaver.log` | not stated |
| **NaverComic** (ko.navercomic) | Factory (SourceFactory) | ✅ 111 | ✅ (`genres=null` in log) | ✅ 285 | ✅ 18 | ✅ 200 PNG, 10,207 B | `run-navercomic.log` | not stated |
| **Alphapolis** (ja) | jp official ranking + canvas unscrambling | ❌ HTTP 202, count=0 | — | — | — | — | `run-alphapolis-node.log`: `SPIKE FAIL: IndexOutOfBoundsException` | not stated |

\* Mangasin’s row in the README results table (pre-CF) still says
“transpiles+executes, site returns 403 before JS path” (`README.md:15`);
the CF section and the `cf2–cf6`/`reuse3` logs supersede it for
popular→pages, while the CDN image 403 remains. The bundled
`assets/synchrony-v2.4.5.1.js` (409 KB) deobfuscator was separately proven
to load and transform source in a vm/QuickJS-style context
(`work/synchrony-bridge-test.js`, README:29-32), but a *live* synchrony
source path has not been exercised end-to-end (README gap 3).

Other size/build data points: WASM-GC build of Asura 3,269 KB + 18 KB
runtime JS (≈ JS size; JS+QuickJS chosen, README:27). Latest on-disk
`target/javascript/classes.js` is a single stale build (3,350,542 bytes;
`teavm-out.txt`: 1,947 classes / 13,950 methods) — sizes above are per-build
README figures, not reproducible from the current tree alone.

---

## 6. Remaining gaps, prioritised (least-work fix per gap)

Impact = judged by how many extensions each gap *probably* affects across
the Keiyoushi catalogue; the spike has only run 8 jars (+ MangaDex’s 62
sub-sources), so these are estimates, not corpus measurements. The
least-work fix follows the proven pattern: **transport/stub additions only,
Chimahon logic untouched; add surface only when a log/TeaVM error names it.**

### P0 — likely affects a large fraction of sources

1. **Browser transport for CF-cleared hosts incl. CDN subresources.**
   *Evidence:* Mangasin main site passes, `s1.*` images 403 in every CF log;
   Alphapolis 202 is the same bot-check class with no solve path triggered
   yet. *Least work:* final host routes **all** requests for a cleared
   host/parent-domain (incl. redirect targets and image subresources)
   through WebView2 CDP-Fetch — the spike’s `cfBrowserHosts` set
   (`run-spike.js:15,49`) is the prototype; widen it on any 403-from-CDN
   retry. Keep Chimahon’s `CloudflareInterceptor` detection/retry verbatim.
   Interactive Turnstile: keep the `CF_HEADED` escape hatch; do not build
   captcha handling into the transpiled layer.
2. **Untested families will surface new “was not found” APIs.**
   *Evidence:* only the happy path (popular→details→chapters→pages→first
   image) is proven, for JSON-API, Madara/HTML+AES, factory and
   synchrony-bundled families. Search/latest/filters/preferences/related
   paths and unseen families are unexercised. *Least work:* run the existing
   pipeline (`run-extension.ps1`) over a corpus; per TeaVM error add the one
   missing stub method (the Alphapolis sequence — 6 errors → 2 stub files —
   is the template). Do **not** pre-build speculative Android/OkHttp surface.
3. **Productising the host bridges (no Node/curl/Python/Edge subprocesses).**
   *Evidence:* §4.3; hard-coded resource path, `[stub]` tracing everywhere,
   no curl timeout, 128–256 MB whole-body buffers. *Least work:* keep the
   eight `HostBridge` signatures exactly; reimplement them natively in the
   final host (WinHTTP transport, WebView2 solve/fetch, native bitmap
   codec, in-memory JAR entries for `resource`). Gate tracing behind a debug
   flag (README gap 5). Transpiler packaging is already done as the spike
   binary (README gap 1: 34.8 MB GraalVM; Windows-exe CI still pending).
   *Update (2026-12-15):* the `:apprun` product host now implements all
   eight bridges in-process on embedded Rhino 1.9.3 (OkHttp transport,
   ImageIO bitmaps, bundle-resource reads, isolated nested-JS scopes)
   with no Node/curl subprocess — see [architecture.md](architecture.md)
   and test-results §31–§33. Remaining in this gap: CF/WebView solve,
   plus invoking `TranspileMain` in-process instead of the `java`
   subprocess in `DesktopExtensionInstaller`.

### P1 — affects identifiable families

4. **QuickJS surface beyond `evaluate(String)`.**
   *Evidence:* `QuickJs.compile/execute/set/get` throw UOE; eval returns
   only string/number/bool/null, 10 s timeout, console swallowed (§1.4/4.2).
   Affects synchrony/deobfuscator sources (Mangasin class) first.
   *Least work:* prove/disprove need with one reachable synchrony source
   (needs gap 1 first); only then add `set/get` (string/number properties
   via the existing envelope) and compile-as-opaque-handle in the *host*
   bridge. No changes to extension bytecode.
5. **Async/concurrency semantics.**
   *Evidence:* sync dispatchers/locks/latch (§1.5, §2.2 R8/R9);
   `RunBlockingBridge` throws on real suspension. Affects extensions doing
   parallel page/image work or RxJava scheduler hops. *Least work:* wait for
   a log with `runBlocking would block` / async-suspend; then map that one
   scheduler/dispatcher to inline execution, as was done for
   `Dispatchers.*`. Do not build a thread scheduler speculatively.
6. **Charset/locale/time fidelity beyond UTF-8/en-US.**
   *Evidence:* R7 forces en-US; `CharsetFix`/`ReaderFix` are UTF-8-only;
   `DateFix` ignores pattern/zone; `Collator` is lexicographic. Likely
   first hits: Shift-JIS/EUC-JP/EUC-KR sites, ISO-8859 titles, locale-branching
   API params. *Least work:* log the requested charset/locale/pattern when a
   site mis-decodes, then teach `CharsetFix` that one name (host-side table)
   or return the requested language tag from `LocaleFix`. No general i18n.

### P2 — affects specific extensions when their feature is exercised

7. **Graphics correctness (unscramblers).**
   *Evidence:* `Canvas.rotate` ignored, nearest-neighbour integer scaling,
   `Paint` colour/alpha-only; Alphapolis’s canvas stubs were compile-time
   reachability only (site blocked at 202 before pixels flowed).
   *Least work:* once Alphapolis-class sites are reachable (gap 1), compare
   output pixels; upgrade only the used `Paint`/`Canvas` ops. Keep the
   pixel-backed `Bitmap` model.
8. **Crypto/hash coverage.**
   *Evidence:* AES ECB/CBC PKCS5/7 only; MD5/SHA-1/SHA-256 only (§1.5).
   *Least work:* add the named algorithm (`Cipher.getInstance("…")` /
   `MessageDigest.getInstance("…")`) pure-Java, per encounter — the Aqua
   AES path is the template. Prefer this over a host-crypto bridge.
9. **OkHttp/Okio fidelity corners.**
   *Evidence:* cache/dispatcher/timeouts no-op, brotli/zstd pass-through
   (host-dependent), cookie `expires=` approximated, `Body` whole-in-memory
   (§1.1/1.2/4.3). *Least work:* rely on the host to decompress; add host
   brotli only if a `Content-Encoding: br` body slips through undecoding;
   real caching/timeouts only if an extension visibly depends on them.
10. **RE2→regex dialect gap.**
    *Evidence:* `com.google.re2j` delegates to `java.util.regex` (§1.6).
    *Least work:* nothing until a pattern misbehaves; then translate that
    one pattern shape in the stub, not a regex engine swap.
11. **Resource/preference surface from platform-compat.**
    *Evidence:* `Context`/preferences/`Uri` come from the stripped Alvif jar,
    not `stubsrc/` (§1.3/1.9 note); missing methods there fail the whole
    TeaVM build. *Least work:* continue the strip-one-class-at-a-time
    approach; prefer `stubsrc/` additions (ours, minimal) over widening the
    reference jar, and keep the CF-dedup invariant of §1.9.

> **Production update (2026-12-16):** `TranspileMain` now runs in-process from unpacked `desktop/apprun/transpiler/` -> `chimahon-desktop/transpiler/` (`transpiler-home.zip` removed) with Rhino 1.9.3 (`1.60 MB`). Both `mangadex` (`1271.6 KB` JS / `252.2 KB` JAR) and `kisslove` (`955.9 KB` JS / `162.1 KB` JAR, `errors=false`) transpile cleanly after adding `SManga$ContentRating`, `SManga$ReadingMode`, `SManga$Tracker`, `Page.musicKey`, and `HttpUrl$Builder.addPathSegment` to `spike/lib-patched*/`. Direct bytecode inspection (`javap -c`) of unpatched `kisslove` `source.jar` proves Keiyoushi's `keiyoushi/source/a/a` guards those optional 1.6 calls via runtime `Class.getMethod(...)` probes — meaning those `source-api-patched.jar` additions are needed **only** for TeaVM's static closed-world linker, whereas direct HotSpot JVM loading (`URLClassLoader` on `source.jar`) supports upstream `mihon/source-api` directly without `transpiler/` (`30.86 MB`) or Rhino (`1.60 MB`). See [architecture.md](architecture.md) and [test-results.md](test-results.md) §40–§41.

### Bottom line for the port plan

The spike already demonstrates the least-work shape end-to-end: **one
verbatim-recompiled Chimahon module (`chimahon-cf`), two narrowly-scoped
ASM patchers whose rules enumerate exactly where TeaVM/JCL is broken, a
100-file stub layer that is mostly pass-through by design, and a
synchronous host bridge with eight functions.** Every missing-API encounter
in the logs (9/9) was closed by a one-method stub or by that module; every
remaining failure is site-blocking/transport (CF, CDN fetch) or unexercised
surface — not a transpilation blocker. Budget port effort accordingly:
transport first, corpus-driven stub additions second, speculative surface
never.

---

*Evidence index:* spike `README.md` (results, sizes, CF section, known gaps);
`patcher/PatchReflective.java` (R6–R20, `applyClassTransforms`),
`patcher/PatchInjekt.java` + `patcher/Types.java`; `stubsrc/` (100 files),
`src/main/kotlin/spikehost/` (4 files); `chimahon-cf/pom.xml` + its 7 sources,
`lib-patched2/chimahon-cf.jar`; `stubsrc/spikehost/HostBridge.java`,
`run-spike.js`, `cf-clearance.js`, `run-extension.ps1`, `pom.xml`;
28× `run-*.log` (+ `mvn-compile*.log`, `chimahon-cf-build*.log`,
`teavm-out.txt`, `teavm-wasm.log`, `teavm-debug.txt`).
