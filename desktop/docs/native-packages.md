# Native C++ packages — Desktop Build Status & Upstream Source Audit

> **Handoff Status (2026-12-18):** **BUILT & INTEGRATED.**
> - `desktop/native-build/CMakeLists.txt` (`:apprun:buildNativeLibs`) compiles `dictionary_core` (`native_epub` + `hoshidicts` + `dictionary-renderer-core` with `DC_PORTABLE_RENDERER=ON`), `word_audio_jni` (`word_audio_desktop.cpp` + SQLite amalgamation `chimahon/src/main/cpp/sqlite/sqlite3.c`), and `chimahon_screenai_jni` (`screenai_jni.cpp`) cleanly on Windows (`MinGW`/`Ninja`) and Linux (`GCC`/`Clang`).
> - All 10 C/C++ third-party dependencies (`hoshidicts` plus 9 libraries under `dictionary-renderer-core/third_party/*`) live in `.gitmodules` — `tools/native-dictionary/.deps` is no longer used.
> - OCR engines (`chromescreenai.{dll,so}` + Chromium `gocr/gocr_models/` multiscript models, and `libpaddle_ocr.{dll,so}` + Paddle models) are built via `Chimahon/chimahon-local-models` (`v2.9` release), downloaded at runtime by `DesktopModelDownloader.kt`, and verified live (`test-results.md` §57).
>
> Below is the original read-only upstream source inventory for reference.

Original read-only audit under **LEAST WORK**: compile C++ as-is behind thin build/JNI adapters. Sizes reflect bytes at audit time; paths sit under `<repo-root>/`.

## Verdict summary

| Package | Desktop-ready? | Blocker class |
|---|---|---|
| `dictionary-renderer-core` (+ portable renderer) | **Yes — already proven on desktop** (MinGW/Ninja build exists, see §2) | Dependency acquisition only (`.deps` is git-ignored) |
| `chimahon/.../native_epub` engine | **Yes** — zero Android APIs in engine sources | JNI bridge logging only (3 sites) |
| `hoshidicts` engine | **Yes** — has its own portable CMake, CLI, C API, MSVC guard | None in engine; JNI wrapper needs `pthread.h` dropped on MSVC |
| `dictionary_core` JNI glue (`dictionary_core_jni.cpp`, `android_dictionary_fonts.cpp`) | **Partial** | `android/bitmap.h` (1 fn), Android system-font catalog (1 file) |
| `sqlite_amalgamation` + `word_audio_jni` | **Yes, with host-API swap** | `fd`/`mmap` SAF bridge is Android-shaped; SQLite itself is fully portable |
| `chimahon-local-ocr` (`lens_asset_init.cpp`) | **No — do not port** | Intentionally Android/MediaPipe-binary-specific hacks (see §4) |
| PaddleOCR (Kotlin only, prebuilt `.so`) | **No native code here** | Would need a new desktop build; out of least-work scope |

---

## 1. `chimahon/src/main/cpp/native_epub/` — native EPUB engine

Vendored copy of a standalone engine; provenance in `native_epub/README.md` (1,731 B). Total: **18 files, 528,672 B**; `src/` alone: 16 files, 243,931 B.

### 1.1 Engine sources

| File | Bytes | Role / external deps |
|---|---|---|
| `src/epub.cpp` | 38,040 | ZIP + OPF package, `ExternalBook` for caller-supplied spine; includes `<zlib.h>` (`epub.cpp:11`) |
| `src/epub.hpp` | 6,406 | std-only (`<filesystem>`, `<vector>`, …) |
| `src/xhtml.cpp` / `.hpp` | 7,954 / 778 | XHTML tokenizer; std-only |
| `src/style.cpp` / `.hpp` | 55,731 / 3,180 | CSS cascade (`@font-face`, `@import`, `:lang`; no sibling combinators/pseudo-elements); std-only |
| `src/layout.cpp` / `.hpp` | 72,874 / 2,779 | Shaped layout, pagination (orphans/widows), ruby, vertical/RTL |
| `src/fragment.cpp` | 14,189 | Line/page fragmentation; std-only |
| `src/geometry.hpp` | 9,165 | Header-only geometry; std-only |
| `src/font_engine.cpp` / `.hpp` | 16,380 / 2,374 | HarfBuzz shaping + FreeType raster. Includes `<ft2build.h>`, `FT_FREETYPE_H`, `FT_GLYPH_H`, `FT_SYNTHESIS_H`, `<hb.h>` (`font_engine.cpp:13-17`). Uses plain `hb_face_create`/`hb_font_create` (no hb-ft), so it links the renderer's HarfBuzz build (`HB_HAVE_FREETYPE=OFF`) |
| `src/render.cpp` / `.hpp` | 10,089 / 1,191 | Software canvas; own PNG writer (local crc32/adler32 impls in anonymous namespace) |
| `src/image.cpp` / `.hpp` | 1,993 / 808 | `stb_image` decode; `#define STB_IMAGE_IMPLEMENTATION`, `STBI_ONLY_JPEG/PNG/GIF` (`image.cpp:7-11`) |

### 1.2 Third party

- `third_party/stb/stb_image.h` — **283,010 B**, the only file under `third_party/`. Header-only, compiled once via `image.cpp`.
- **There is no `third_party/zlib/` in the tree**, despite the comment at `chimahon/src/main/cpp/CMakeLists.txt:28-30` calling it "the vendored subset under `native_epub/third_party/zlib` … only a fallback reference, not built". The actual zlib is the shared `zlibstatic` target from `dictionary-renderer-core/cmake/portable_renderer.cmake` (see §2). Note also `epub.cpp:14-19` defines its own `extern "C" crc32` (table built at runtime) — with `zlibstatic` also providing `crc32.c`, this only links because the archive member is not pulled in once `epub.o` already defines the symbol. Fragile but working; on desktop it will behave the same way with GNU linkers. Flagged, not a port blocker.

### 1.3 Android-specific usage: engine vs JNI bridge

**Engine sources (`native_epub/src/*`): zero.** A scan for `android`, `jni.h`, `AAsset`, `ANativeWindow`, `__android`, `log.h` over all 16 `src/` files finds only one comment mention of Android inside the vendored `stb_image.h:270` (NEON note). No `<android/...>` includes, no `ANativeWindow`, no asset-manager use anywhere in the engine.

**JNI bridge (`chimahon/src/main/cpp/native_epub_jni.cpp`, 57,578 B) — `android/log` count: 1 include + 3 call sites:**

| Site | Line |
|---|---|
| `#include <android/log.h>` | `:3` |
| `__android_log_print(ANDROID_LOG_DEBUG, "NativeEpub", "embedded font '%s' …")` | `:393-394` |
| `__android_log_print(… "embedded font coverage %.3f …")` | `:413-415` |
| `__android_log_print(… "native page %d: … draw=%lldms copy=%lldms")` | `:1314-1318` |

Everything else in the bridge is plain JNI (`<jni.h>` `:1`, `GetDirectBufferCapacity`/`memcpy` in `renderPageInto` `:1266+`) plus std C++ (`<filesystem>`, `<fstream>`, … `:5-29`). The 23 `Java_chimahon_nativeepub_NativeEpub_*` exports are listed in §5.1. **Desktop fix is exactly those 4 lines** (see §6).

---

## 2. `dictionary-renderer-core/` — portable renderer

Total: **173 files, 2,192,195 B** (`src/` 16 files / 402,995 B; `include/` 5 files / 22,703 B; `third_party/agg/` 149 files / 1,758,032 B).

### 2.1 Layout

- `include/dictionary_core.h` (6,639 B), `document_layout.h` (2,315 B), `drawing_plan.h` (5,062 B), `styled_document.h` (6,669 B), `portable_renderer.h` (2,018 B) — plain `extern "C"` C APIs. `DC_API` already handles Windows: `_WIN32` → `__declspec(dllexport/dllimport)`, else visibility attribute (`dictionary_core.h:4-11`).
- `src/`: `dictionary_core.cpp` (12,992), `styled_document.cpp` (152,851), `document_layout.cpp` (21,716), `drawing_plan.cpp` (75,629), `text_query.cpp` (20,979), `drawing_hits.cpp` (16,713), `portable_renderer.cpp` (50,077), `portable_color_glyph.cpp/.hpp` (10,199 / 288), plus internal headers (`css_color.hpp`, `css_nesting.hpp`, `css_numeric.hpp`, `document_storage.hpp`, `prepared_links.hpp`, `profile.hpp`, `resolved_style.hpp`).
- `adapters/hoshidicts_glossaries.hpp` (772 B) — optional hoshidicts adapter header.
- `third_party/agg/` — vendored Anti-Grain Geometry, header-mostly; only 6 `.cpp` files are compiled (`agg_curves`, `agg_trans_affine`, `agg_rounded_rect`, `agg_bezier_arc`, `agg_arc`, `agg_sqrt_tables`).

Android surface in this module: **only** `src/profile.hpp:8-10` (`#include <android/log.h>` under `#if defined(__ANDROID__)`) and `:127-132` (`__android_log_print` under the same guard). With `__ANDROID__` undefined (any desktop build) it compiles to the `fprintf(stderr, …)` path at `:125-126`. No `AAsset*`/`ANativeWindow`/`<android/...>` elsewhere in `src/`+`include/`.

### 2.2 Build structure

`dictionary-renderer-core/CMakeLists.txt` (3,664 B):

- Hard requirements with fallback errors: `RAPIDJSON_INCLUDE_DIR` default `../tools/native-dictionary/.deps/rapidjson/include` (`:4-7`; fatal if `rapidjson/reader.h` missing), `LEXBOR_SOURCE_DIR` default `../tools/native-dictionary/.deps/lexbor` (`:8-11`; fatal if its `CMakeLists.txt` missing). Lexbor built static, PIC, `EXCLUDE_FROM_ALL` (`:12-17`).
- Always builds **`dictionary_core` SHARED** from 6 sources (`:18`), C++20 (`:19`), `DC_BUILD` defined, links `lexbor_static` (`:23`). Android-only `-O3`/gc-sections guarded by `if(ANDROID)` (`:24-27`).
- `option(DC_PORTABLE_RENDERER … OFF)` (`:30`); when ON, includes `cmake/portable_renderer.cmake` (`:31-33`).
- `option(DC_BUILD_BENCHMARK … OFF)` (`:35`); when ON builds two executables `dictionary_styled_bench` and `dictionary_core_bench` from `../tools/native-dictionary/{styled_benchmark,benchmark}.cpp` (`:37-61`), with a **pre-existing Windows/DirectWrite path**: `if(WIN32)` adds `windows_text_engine.cpp`, links `dwrite`, defines `DC_WINDOWS_TEXT_ENGINE` (`:44-48`) — direct evidence a desktop (Windows) configuration of this module is an intended use.

`cmake/portable_renderer.cmake` (4,029 B), active only under `DC_PORTABLE_RENDERER`:

- `DC_DEPENDENCIES` defaults to `${CMAKE_CURRENT_SOURCE_DIR}/../tools/native-dictionary/.deps` (`:1`); `BUILD_SHARED_LIBS OFF`, PIC ON (`:2-3`).
- Vendored deps pulled from `.deps` via `add_subdirectory … EXCLUDE_FROM_ALL`: **HarfBuzz** (`HB_BUILD_UTILS/SUBSET/FREETYPE/ICU/GLIB` all OFF, `:5-10`), **zlib** as hand-rolled `zlibstatic` STATIC from 11 `.c` files + generated `zconf.h`, aliased `ZLIB::ZLIB` (`:13-24`), **libpng** static `png_static` aliased `PNG::PNG` (`:25-34`), **FreeType** with zlib/bzip2/harfbuzz/brotli disabled, PNG enabled (`:11-12,35-38`), **SheenBidi** as `dc_bidi` STATIC single-file (`:39-42`), **libunibreak** as `dc_breaks` STATIC (`:43-48`), **AGG** as `dc_raster` STATIC from the 6 `.cpp` above (`:49-53`), **PlutoVG** (`PLUTOVG_ENABLE_IMAGE_WRITE OFF`, font-face-cache-load OFF) (`:54-56`).
- Adds `src/portable_renderer.cpp` + `src/portable_color_glyph.cpp` to `dictionary_core`, links `harfbuzz freetype dc_bidi dc_breaks dc_raster plutovg`, defines `DC_PORTABLE_RENDERER=1` (`:57-59`).
- Android-only `-O3 -ffunction-sections … NDEBUG` block guarded by `if(ANDROID)` (`:60-65`). Non-MSVC gets `-Wno-register` for AGG (`:66-70`, "AGG predates C++17 and still uses the removed `register` keyword") — MSVC note in §6.

### 2.3 Does a desktop (non-Android) configure already work? Yes — proven

- `tools/native-dictionary/out/portable-renderer/CMakeCache.txt` records a completed configure with `CMAKE_CXX_COMPILER=C:/mingw-w64/mingw64/bin/g++.exe`, `CMAKE_C_COMPILER=…/gcc.exe`, generator **Ninja**, `DC_PORTABLE_RENDERER=ON`, `DC_BUILD_BENCHMARK=OFF`. The output dir contains built artifacts: `libdictionary_core.dll` (5,619,543 B), `libdictionary_core.dll.a`, `libdc_bidi.a`, `libdc_breaks.a`, `libdc_raster.a`, `libzlibstatic.a`. So `dictionary-renderer-core` standalone already compiles and links as a Windows desktop DLL with MinGW-w64.
- `tools/native-dictionary/run.ps1` is the documented desktop workflow (MinGW Makefiles, `g++` from PATH, CMake 3.22.1 at `F:/Sdk/cmake/3.22.1/bin/cmake.exe`). Caveat found in audit: the script as written does **not** pass `-DDC_PORTABLE_RENDERER=ON` or `-DDC_BUILD_BENCHMARK=ON`, yet tries to build benchmark targets — a fresh configure from the script alone would not create them. The `out/portable-renderer` cache shows the intended flags were passed manually. Desktop entry point should pass both options explicitly (§6).

### 2.4 Dependency path: `tools/native-dictionary/.deps`

All heavy deps live **outside** the tracked tree: `.deps` is **git-ignored** (`.gitignore:42` → `/tools`; `git ls-files tools/native-dictionary/.deps` = 0 files). Current local checkout: **7,977 files, 264,803,639 B**:

| Dep | Files | Bytes | Used by |
|---|---|---|---|
| `harfbuzz` | 4,331 | 140,488,704 (137,189 KiB) | portable renderer + epub font engine |
| `lexbor` | 1,144 | 54,105,088 (52,858 KiB) | `dictionary_core` always (HTML parsing) |
| `sheenbidi` | 262 | 24,121,344 (23,548 KiB) | `dc_bidi` (portable) |
| `freetype` | 811 | 14,884,352 (14,537 KiB) | portable + epub |
| `libpng` | 633 | 11,566,080 (11,292 KiB) | FreeType PNG support |
| `zlib` | 291 | 8,480,768 (8,284 KiB) | `zlibstatic`, epub ZIP |
| `libunibreak` | 99 | 4,976,640 (4,859 KiB) | `dc_breaks` (portable) |
| `rapidjson` | 342 | 4,796,416 (4,684 KiB) | `dictionary_core` include-only |
| `plutovg` | 64 | 1,373,696 (1,341 KiB) | color glyphs (portable) |

This is the single largest portability risk: the desktop build must either vendor/copy `.deps` (265 MB) into the port repo or fetch pinned revisions. No code changes needed — both CMake entry points accept `RAPIDJSON_INCLUDE_DIR`, `LEXBOR_SOURCE_DIR`, and `DC_DEPENDENCIES` overrides.

---

## 3. Chimahon CMake entry points

### 3.1 The real one: `chimahon/src/main/cpp/CMakeLists.txt` (3,688 B, 100 lines)

Referenced by `chimahon/build.gradle.kts:27` (`path = file("src/main/cpp/CMakeLists.txt")`), targets `dictionary_core` + `word_audio_jni` (`build.gradle.kts:15`), NDK `29.0.14206865`, ABIs armeabi-v7a/arm64-v8a/x86/x86_64. `project(hoshidicts_jni)` at `:3` is a leftover name; C++23 (`:5-6`).

`dictionary_core` target composition (one shared library deliberately owns lookup + renderer + EPUB engine, per comments `:17-19,24-27`):

1. `DC_BUILD_BENCHMARK OFF` and **`DC_PORTABLE_RENDERER ON` FORCEd** (`:8-9`), then `add_subdirectory(.../dictionary-renderer-core)` (`:10`) — this creates the `dictionary_core` SHARED target plus all portable deps (§2.2).
2. `target_sources(dictionary_core PRIVATE dictionary_core_jni.cpp android_dictionary_fonts.cpp)` (`:12`) and **`target_link_libraries(dictionary_core PRIVATE android jnigraphics dl log)`** (`:13`). Why each Android lib:
   - `android` — `ASystemFontIterator*`/`AFont*`/`AFontMatcher*` system-font APIs used via dlsym in `android_dictionary_fonts.cpp` (libandroid).
   - `jnigraphics` — `AndroidBitmap_getInfo/lockPixels/unlockPixels` in `dictionary_core_jni.cpp:489-497` (`#include <android/bitmap.h>` `:11`).
   - `dl` — `dlopen("libandroid.so")`/`dlsym` in `android_dictionary_fonts.cpp:59-73`.
   - `log` — `__android_log_print` reachable via `src/profile.hpp` (guarded) — linked unconditionally anyway.
3. `add_subdirectory(hoshidicts)` (`:15`), then `hoshidicts_jni.cpp` sources added to the **same** `dictionary_core` target (`:20`), include dir = cpp root (`:21`), links the `hoshidicts` library (`:22`) — so C++ card plans can consume hoshidicts structs without crossing a library boundary.
4. Native EPUB: 9 sources (`native_epub_jni.cpp` + `epub/xhtml/style/layout/fragment/font_engine/render/image`.cpp) added to `dictionary_core` (`:31-41`), include dirs `native_epub/src` + `native_epub/third_party/stb` (`:42-45`), links `zlibstatic` if present (`:46-48`). This is how the EPUB engine shares the renderer's HarfBuzz/FreeType.
5. `sqlite_amalgamation` STATIC (`:51-78`): `sqlite/sqlite3.c` (9,507,037 B) + `sqlite3.h` (690,725 B) under `sqlite/` (10,197,762 B total). Public defines: `SQLITE_THREADSAFE=1`, `SQLITE_ENABLE_DESERIALIZE=1`, `SQLITE_OMIT_LOAD_EXTENSION/AUTHORIZATION/EXPLAIN/DEPRECATED/FOREIGN_KEY/BUILTIN_TEST/INCRBLOB/UPSERT/JSON/DATETIME_FUNCS/PROGRESS_CALLBACK=1`, `SQLITE_TEMP_STORE=2`, `SQLITE_DEFAULT_MEMSTATUS=0` (`:57-73`). Private GNU flags `-Os -ffunction-sections -fdata-sections` (`:74-78`) — MSVC-incompatible as written.
6. `word_audio_jni` SHARED (`:81-100`): only `word_audio_jni.cpp` (8,911 B). Links `sqlite_amalgamation` + `find_library(log-lib log)` (`:84-88`) — **the `find_library(log)` will fail a Windows configure** (returns `NOTFOUND`). GNU-only compile/link flags: `-Os -fvisibility=hidden -ffunction-sections -fdata-sections`, `-Wl,--gc-sections -Wl,-z,noexecstack -Wl,-z,relro -Wl,-z,now` (`:89-100`).

### 3.2 The stale one: `chimahon/CMakeLists.txt` (16 lines) — do not use

Builds a `hoshidicts_jni` SHARED from `hoshidicts_jni.cpp` + `add_subdirectory(hoshidicts)` relative to `chimahon/`. Both paths are wrong from that location (the JNI source is at `chimahon/src/main/cpp/hoshidicts_jni.cpp`, and there is no `chimahon/hoshidicts/`). Nothing references it (`build.gradle.kts` points at `src/main/cpp/CMakeLists.txt`). Treat as dead file; the desktop entry should be based on §3.1.

---

## 4. Other native libs

### 4.1 `hoshidicts` — dictionary engine (`chimahon/src/main/cpp/hoshidicts/`)

Purpose: Yomitan-dictionary import + deinflection + term/kanji/frequency/pitch lookup. Nested git repo (`.git` file + own `.gitmodules`); parent repo tracks it as a single gitlink (`git ls-files` under it = 1 entry), so a fresh clone needs submodule init for its `external/`.

Size: **4,042 files, 33,429,149 B** total; engine `src/` 17 files / 295,260 B:

| Engine file | Bytes |
|---|---|
| `src/deinflector.cpp` | 128,943 |
| `src/query.cpp` | 23,739 |
| `src/importer.cpp` | 28,139 |
| `src/hoshidicts_c.cpp` | 18,177 (C API impl) |
| `src/lookup.cpp` | 10,318 |
| `src/text_processor/kanji_variants.cpp` | 39,113 |
| `src/text_processor/text_processor.cpp` | 14,802 |
| `src/json/yomitan_parser.cpp` | 8,275 |
| `src/hash/phf.cpp` | 9,282 |
| `src/memory/memory.cpp` | 4,745 |
| `src/zip/zip.cpp` | 4,327 |
| headers (`path_utils.hpp`, `*.hpp`) | ≤2,521 each |

`external/` (4,005 files / 33,049,978 B): glaze 666 files / 11,012,810 B (header-only JSON; CMake ≥3.31 uses its own CMakeLists, older uses INTERFACE alias — `hoshidicts/CMakeLists.txt:25-35`), zstd 659 / 8,510,772, xxHash 92 / 5,469,194, unordered_dense 2,396 / 4,130,798, utf8proc 51 / 2,693,768, libdeflate 95 / 780,114, utfcpp 34 / 228,990, kanji-processor 12 / 223,532.

Portability: **clean**. `hoshidicts/CMakeLists.txt` (2,803 B) is fully portable — C++23/C99, static zstd/libdeflate, `if(MSVC) /utf-8` guard (`:69-71`), optional `HOSHIDICTS_CLI` (`hoshidicts-cli`, `hoshidicts-cli-c` from `cli/main.cpp|main.c`) and benchmarks (`:73-107`). Zero `android` references in `src/`+`include/`. Public C API: `include/hoshidicts_c.h` (5,602 B) + `include/hoshidicts.h` (156 B).

JNI wrapper `chimahon/src/main/cpp/hoshidicts_jni.cpp` (36,256 B): only `<jni.h>` + `<pthread.h>` (`:1-2`) — no `<android/...>`. Its profile header `hoshidicts_profile.hpp` (4,307 B) is already desktop-aware: `<android/log.h>`/`<android/trace.h>` only under `__ANDROID__` (`:11-14`), `__android_log_print`/`ATrace_*` similarly guarded (`:75-92,104-118`), and POSIX timing (`sys/resource.h`, `unistd.h`, `clock_gettime(CLOCK_BOOTTIME)`) excluded on `_WIN32` in favour of `std::chrono` (`:15-36`). **This file is the model for how the other shims should look.** Only desktop nit: `<pthread.h>` at `:2` — fine under MinGW/Clang, needs removal/shim under MSVC.

### 4.2 `dictionary_core_jni` / `android_dictionary_fonts` (in `dictionary_core` target)

- `dictionary_core_jni.cpp` (44,296 B): JNI bridge for the renderer C API (§5.2). Android surface:
  - `#include <sys/system_properties.h>` guarded `#if defined(__ANDROID__)` (`:8-10`); `__system_property_get("debug.chima.profile", …)` inside the same guard (`profile_mode()`, `:27-37`) — desktop-safe as-is.
  - `#include <android/bitmap.h>` **unguarded** (`:11`) and `AndroidBitmapInfo`/`AndroidBitmap_getInfo`/`lockPixels`/`unlockPixels` in `rasterPortable` (`:489-497`) — **the one hard blocker in this file**. The underlying engine entry `dc_portable_raster_tinted` already takes raw `uint8_t*` + stride (`dictionary-renderer-core/include/portable_renderer.h:38-41`), so only the JNI wrapper needs rework (direct `ByteBuffer` instead of `android.graphics.Bitmap`).
  - Calls `dictionary_system_fonts(language, family)` unconditionally at `:107` (`openBatch`, warm-up) and `:468` (`measurePortable` font enumeration) — couples this file to the Android font catalog below.
- `android_dictionary_fonts.cpp` (9,001 B) + `.h` (373 B) + `font_catalog_xml.hpp` (10,679 B): builds the ranked system font-file catalog (`vector<dc_font_file>`) for the portable renderer. **Entirely Android**: `#include <android/api-level.h>|font.h|font_matcher.h|system_fonts.h` (`:3-6`), `dlopen("libandroid.so")` + dlsym of `ASystemFontIterator_*`/`AFont_*`/`AFontMatcher_*` (`:59-73`), API≥30 NDK matcher path (`:43-44,58-118`), API 26–29 `fonts.xml` fallback (`:120-142`), `/system/fonts` dir scan (`:144-162`), POSIX `<dirent.h>/<dlfcn.h>/<unistd.h>` (`:7-9`). The **header is portable** (`android_dictionary_fonts.h:2` includes only `portable_renderer.h` + `<vector>`; exports `dictionary_system_fonts(const char*, const char*)` `:6-7`) — desktop plan: keep the header, swap in a desktop implementation enumerating e.g. `%WINDIR%\Fonts` / fontconfig dirs (§6).

### 4.3 `word_audio_jni` (`chimahon/src/main/cpp/word_audio_jni.cpp`, 8,911 B)

Purpose: read-only SQLite access to SAF-backed word-audio DBs that FUSE/Scoped Storage blocks by path — `mmap(fd)` + `sqlite3_deserialize(…, SQLITE_DESERIALIZE_READONLY)` (`:36,57-63`), PRAGMA tuning (`:70` `mmap_size=30000000000`). Exports `JNI_OnLoad` (`:23`) + 5 `Java_chimahon_audio_WordAudioDatabase_native*` functions (§5.4). Includes `<sys/mman.h>`, `<unistd.h>`, `<pthread.h>` (`:5-8`; pthread appears unused). Desktop: the whole SAF problem disappears — open the DB file by path with stock `sqlite3_open_v2` against `sqlite_amalgamation` (§6). No engine change.

### 4.4 `chimahon-local-ocr` — Lens asset init + PaddleOCR refs

Module root `chimahon-local-ocr/`; native code is a single file:

- `src/main/cpp/lens_asset_init.cpp` (22,983 B) + `CMakeLists.txt` (564 B, builds `lens_asset_init` SHARED, links `log`, `android`, `dl`). Purpose: seed the `Singleton<AssetManager>` inside Google's prebuilt `liblens_ondevice_engine_play_ml.so` before `NativeCreateEngineManager` runs, working around `asset_manager_util.cc:158` init checks. It is **deliberately Android-binary-specific**:
  - `#include <android/log.h>|asset_manager.h|asset_manager_jni.h>` (`:33-35`), `AAssetManager_fromJava` (`:542`), `AAssetManager*` singleton write (`:58,498,576`).
  - Hardcoded singleton offsets `0x1409520`/`0x1409528` (`:61-62`) valid for one specific prebuilt `.so` build.
  - Interposes `open`/`open64`/`openat`/`__open_2`/`__openat_2`/`fopen`/`fopen64` via `dlsym(RTLD_NEXT, …)` (`:89-215`), `dlopen("liblens_ondevice_engine_play_ml.so", RTLD_NOLOAD|RTLD_LAZY)` + symbol candidates (`:392-466`), `__builtin___clear_cache` after GOT patching (`:281`), `<link.h>` ELF introspection (`:37`), JNI `Context.getAssets()`/`getCacheDir()` calls (`:535-548`).
  - Sole JNI export: `Java_chimahon_local_ocr_LensEngine_nativeInitAssetManager` (`:518-519`) + `JNI_OnLoad` (`:364`).
  - **Desktop verdict: exclude entirely.** There is no desktop equivalent of the Google Lens on-device engine `.so` to seed.
- PaddleOCR: **no C++ in this module.** `src/main/java/chimahon/local/ocr/PaddleOcrEngine.kt` (15,834 B) loads prebuilt Android libs by file path — `System.load(libDir/"libc++_shared.so")`, `libomp.so`, `libpaddle_ocr.so` (`PaddleOcrEngine.kt:114-116`) — and expects models in a `paddle_ocr/` dir (`manga_det_fp16.param/.bin`, `manga_rec_fp16.param/.bin`, `ppocrv6_dict.txt`, `:69-74`; `nativeInit/nativeProcess/nativeRelease` externals `:354-372`). `find` over `src/main/assets` finds no `.so`/`.param` payloads in-tree — they are sideloaded at runtime. `external_ocr_refs/` (PaddleOCR 2,489 files / 144,776 KiB, rapidocr 166 / 2,732 KiB, mokuro 152 / 8,165 KiB, owocr 115 / 739 KiB) are reference checkouts, not build inputs. Desktop OCR via PaddleOCR/ncnn would be a new-build project, not a port — defer.
- Other module files for completeness: `LensEngine.kt` (13,176 B), `LensResponseParser.kt` (27,073 B), `OnDeviceEngineNativeApi.java` (5,974 B), `LodeSplitRegistry.java` (3,067 B).

---

## 5. Kotlin JNI surfaces

### 5.1 `NativeEpub.kt` — `app/src/main/java/chimahon/nativeepub/NativeEpub.kt` (80 lines)

Note location: this file lives in the **app** module, not `chimahon/`, but loads the same library as the dictionary renderer (`System.loadLibrary("dictionary_core")` `:16`). `object NativeEpub`, all `@JvmStatic external`, **23 functions**:

Book lifecycle: `openBook(path): Long` (`:19`), `openExternal(baseDir, title, author, contentDirectory, spineHrefs): Long` (`:20-26`), `setChapterOverride(handle, spine, xhtml)` (`:28`), `closeBook(handle)` (`:29`), `search(book, query, limit): String` (`:30`), `textAround(book, spine, offset, limit): String` (`:31`).
Document/pagination: `openDocument(book, spine, width, height, fontPath, fontScale, lineHeight, textColor, backgroundColor, verticalOverride, hideFurigana, sanitizedSheets, baseCss): Long` (`:32-46`), `pageCount(document): Int` (`:48`), `pageAnchor(document, page): Int` (`:49`), `pageForSource(document, source): Int` (`:50`), `pageForId(document, id): Int` (`:51`), `closeDocument(document)` (`:79`).
Hit-testing/selection: `linkAt(document, page, x, y): String` (`:52`), `imageAt(…): String` (`:53`), `caretAt(…): Int` (`:54`), `wordAt(document, page, x, y, mode): Long` (`:59`), `selectionTrim(document, page, begin, end, startOffset, charCount): Long` (`:61-63`), `selectionLookup(document, page, begin, end): String` (`:66`), `selectionRects(…): FloatArray` (`:67`), `selectionEndpoints(…): FloatArray` (`:70`).
Orientation/render: `isVertical(document): Boolean` (`:71`), `isVerticalRtl(document): Boolean` (`:72`), `renderPageInto(document, page, out: ByteBuffer): Int` (`:78`, direct buffer, ≥ w·h·4 bytes).

JNI impl: `native_epub_jni.cpp` exports match 1:1 (`Java_chimahon_nativeepub_NativeEpub_*`, `:555-1354`).

### 5.2 `DictionaryCore.kt` — `chimahon/src/main/java/chimahon/renderer/DictionaryCore.kt` (47 lines)

Loads `dictionary_core` with a debug override: `System.getProperty("chimahon.debug.dictionaryCore")` → `System.load(override)` else `System.loadLibrary("dictionary_core")` (`:10-11`). `@Keep object`, **26 external functions** (`:16-46`): `closeContext`, `openBatch`, `prepareDrawing`, `resolveChromeStyles`, `profileBegin`, `profileEnd`, `drawingTimings`, `drawingCounts`, `drawingSection`, `finishDrawing`, `measurePortable`, `rasterPortable(handle, source, pixelScale, left, top, width, height, bitmap: android.graphics.Bitmap, textColor, overrideColor)` (`:31-32` — the only Android-typed parameter in the whole JNI surface), `closeDrawing`, `placeCard`, `lookupWordAt`, `headwordTapeSize`, `headwordTapeInto`, `splitMorae`, `moraHighFlags`, `hitAt`, `selectionRects`, `sourceText`, `nearestCharRange`, `sourceBounds`, `rangeRects`, `rangeText`. Impl: `dictionary_core_jni.cpp` (`Java_chimahon_renderer_DictionaryCore_*`, `:71-884`), incl. the overloaded `prepareDrawing` mangled name at `:136`.

### 5.3 `HoshiDicts.kt` — `chimahon/src/main/java/chimahon/HoshiDicts.kt` (131 lines)

No own `loadLibrary` — `init` calls `DictionaryCore.ensureLoaded()` (`:91-95`, same `.so`). **13 externals** (`:97-124`): `importDictionary(zipPath, outputDir)`, `probeEntryTypes`, `createLookupObject`, `destroyLookupObject`, `rebuildQuery`, `lookup`, `lookupProfiled`, `matchLength`, `hasTerm`, `cards`, `query`, `queryKanji`, `getStyles`, `getMediaFile`. Impl: `hoshidicts_jni.cpp` (`Java_chimahon_HoshiDicts_*`, `:318-690`).

### 5.4 `WordAudioDatabase.kt` — `chimahon/src/main/java/chimahon/audio/WordAudioDatabase.kt`

`init { System.loadLibrary("word_audio_jni") }` (`:352`). **5 externals** (`:355-361`): `nativeOpen(fd: Int, size: Long): Long`, `nativeClose`, `nativeTestConnection`, `nativeFindEntries`, `nativeGetAudioData`. Impl: `word_audio_jni.cpp` (`:30-205`), plus `JNI_OnLoad` (`:23`).

### 5.5 All `System.loadLibrary` / `System.load` sites in `mihon` (native-relevant)

| Site | Library |
|---|---|
| `app/src/main/java/chimahon/nativeepub/NativeEpub.kt:16` | `dictionary_core` |
| `chimahon/src/main/java/chimahon/renderer/DictionaryCore.kt:11` | `dictionary_core` (or `System.load(override)` in debug) |
| `chimahon/src/main/java/chimahon/audio/WordAudioDatabase.kt:352` | `word_audio_jni` |
| `chimahon-local-ocr/src/main/java/chimahon/local/ocr/LensEngine.kt:218` | `lens_asset_init` |
| `LensEngine.kt:225-226` | prebuilt `liblens_ondevice_engine_base.so` / `…_play_ml.so` by path |
| `chimahon-local-ocr/src/main/java/chimahon/local/ocr/PaddleOcrEngine.kt:114-116` | prebuilt `libc++_shared.so`, `libomp.so`, `libpaddle_ocr.so` by path |

(`HoshiDicts` loads nothing itself — see §5.3.) Remaining `loadLibrary()` hits in `app/.../NovelLibraryScreenModel.kt` are an unrelated UI method name, not `System.loadLibrary`. No other `System.loadLibrary` exists in the tree.

---

## 6. Desktop build plan (per package)

### 6.1 Toolchain choice

**MinGW-w64 GCC first** (Windows), Clang acceptable. Evidence: the renderer already built green with `mingw64/bin/g++` + Ninja (§2.3), and `run.ps1` standardises on it. MSVC is *plausible later* (DC_API dllimport handling, hoshidicts `/utf-8` guard, `if(NOT MSVC)` guard around `-Wno-register` in `portable_renderer.cmake:66-70`, `_WIN32` branches in `hoshidicts_profile.hpp`) but the chimahon glue uses GNU-only flags (`-Os`, `-ffunction-sections`, `-fvisibility=hidden`, `-Wl,--gc-sections,…` at `cpp/CMakeLists.txt:74-100`) and AGG headers still use the pre-C++17 `register` keyword — expect an MSVC iteration, don't start there.

### 6.2 Shim headers needed

1. **`android/log.h` shim** (only if `native_epub_jni.cpp` is compiled unchanged): define `ANDROID_LOG_DEBUG/INFO/WARN/ERROR` constants and map `__android_log_print(prio, tag, fmt, …)` → `fprintf(stderr, …)`. ~15 lines, put on the include path only for that target. (Alternatively edit the 3 call sites `:393,:413,:1314` to `fprintf` — same work, more honest. The two `profile.hpp` files need **no** shim: both guard on `__ANDROID__`, undefined on desktop.)
2. **No shim possible/needed for `android/bitmap.h`** — `rasterPortable` must change at the JNI wrapper level to accept a direct `ByteBuffer` (engine already takes `uint8_t*`+stride). Keep the engine untouched.
3. **`android_dictionary_fonts.h`**: keep as-is; replace `android_dictionary_fonts.cpp` with a desktop `dictionary_system_fonts()` that enumerates a font dir (`.ttf/.otf/.ttc`, index 0 — same shape as their `load_directory` fallback `:145-162`) from `C:\Windows\Fonts` / `~/.fonts` / fontconfig paths, dropping `font_catalog_xml.hpp` and all `<android/font*.h>`/dlopen code. Or simpler: rely on the explicit `fontFiles/fontIndices` already passed to `measurePortable` from Kotlin and return an empty catalog — but `dictionary_core_jni.cpp:107,468` call it unconditionally, so a stub returning the host-supplied files is the least-risk option.
4. **`<pthread.h>`** (`hoshidicts_jni.cpp:2`, `word_audio_jni.cpp:8`): native on MinGW/Clang; delete the include under MSVC (appears unused in word_audio).
5. `<sys/system_properties.h>` (`dictionary_core_jni.cpp:9`): already `__ANDROID__`-guarded — no action.

### 6.3 Exact CMake changes (new desktop entry, do not edit mihon in place)

Create a sibling entry (e.g. `pc-port/CMakeLists.txt`) mirroring `cpp/CMakeLists.txt` with these deltas:

1. `set(DC_PORTABLE_RENDERER ON)` + `set(DC_BUILD_BENCHMARK OFF)` (or ON for verification builds); point `RAPIDJSON_INCLUDE_DIR`/`LEXBOR_SOURCE_DIR`/`DC_DEPENDENCIES` at a copied-or-fetched `.deps` (§2.4) — **this is the only non-trivial setup step**.
2. `add_subdirectory(dictionary-renderer-core)` unchanged → yields `dictionary_core` + `harfbuzz freetype dc_bidi dc_breaks dc_raster plutovg lexbor_static zlibstatic png_static`. **Verify first, alone:** configure with MinGW+Ninja, `DC_PORTABLE_RENDERER=ON`; expect `libdictionary_core.dll` (~5.6 MB per §2.3 precedent).
3. Add to `dictionary_core`: `dictionary_core_jni.cpp`, `hoshidicts_jni.cpp`, `native_epub_jni.cpp`, the 8 `native_epub/src/*.cpp`, and the desktop fonts impl from §6.2(3) — **not** `android_dictionary_fonts.cpp`. Wrap the `target_link_libraries(… android jnigraphics dl log)` in `if(ANDROID)` (desktop: nothing; JNI comes from the JDK include path).
4. `add_subdirectory(hoshidicts)` unchanged (submodule init required); link `hoshidicts` into `dictionary_core`. Optionally `HOSHIDICTS_CLI=ON` for a standalone smoke binary.
5. Link `zlibstatic` into `dictionary_core` (the `if(TARGET zlibstatic)` block already does this).
6. `sqlite_amalgamation` STATIC: keep sources/defines verbatim; guard the GNU-only `target_compile_options` (`-Os -ffunction-sections -fdata-sections`) with `if(NOT MSVC)`.
7. `word_audio_jni`: drop `find_library(log)`+link on desktop, guard `-Wl,…` link options with `if(NOT MSVC)`, and replace the `mmap(fd)+deserialize` open with a path-based `sqlite3_open_v2` (host-side change; keep `sqlite_amalgamation` since `SQLITE_ENABLE_DESERIALIZE` is already defined if the mmap path is ever wanted via `mmap`/`MapViewOfFile`).
8. **Exclude** `chimahon-local-ocr/src/main/cpp` entirely. No PaddleOCR/Lens on desktop in v1.

Kotlin/JVM side (if desktop stays on the JVM, e.g. Compose Desktop): keep packages `chimahon.nativeepub.NativeEpub`, `chimahon.renderer.DictionaryCore`, `chimahon.HoshiDicts` and library names `dictionary_core`/`word_audio_jni` — `System.loadLibrary` then finds the desktop `.dll` unchanged. Only `DictionaryCore.rasterPortable`'s `android.graphics.Bitmap` parameter and `WordAudioDatabase.nativeOpen(fd)` need signature changes (→ `ByteBuffer`, → file path). If desktop is non-JVM, bypass JNI: link the `extern "C"` APIs (`dictionary-renderer-core/include/*.h`, `hoshidicts/include/hoshidicts_c.h`) and the `native_epub/src/*.hpp` C++ classes directly.

### 6.4 Verification approach (in order)

1. **Renderer alone**: fresh MinGW/Ninja configure of `dictionary-renderer-core` with `DC_PORTABLE_RENDERER=ON` + `.deps` pointers; build `dictionary_core`; then `DC_BUILD_BENCHMARK=ON` + run `tools/native-dictionary/run.ps1`-style bench (`styled_benchmark.cpp`, 20,816 B; `benchmark.cpp`, 10,167 B) against a captured corpus + `base.css` — pass = JSON report produced (script already emits `input_sha256`/`build_type` provenance).
2. **hoshidicts alone**: `HOSHIDICTS_CLI=ON` build; run `hoshidicts-cli` import+lookup on a small Yomitan zip; compare term counts with Android results.
3. **EPUB engine**: small C++ smoke main (or JNI test) calling `epub::Book`/`ExternalBook` + `renderPageInto` path on a sample EPUB; hash the RGBA output and diff against an Android capture of the same page (the engine is deterministic software rendering — bit-exact match expected modulo FreeType version).
4. **Combined `dictionary_core.dll`**: load from a JVM test harness, exercise `NativeEpub.openBook→openDocument→renderPageInto`, `DictionaryCore.openBatch→prepareDrawing→measurePortable→rasterPortable(ByteBuffer)`, `HoshiDicts.lookup/cards` on golden inputs; compare `drawingCounts/drawingTimings` shapes with Android.
5. **word_audio**: open a sample audio `.db` by path through the modified `word_audio_jni`; `nativeTestConnection` + one `nativeFindEntries` round-trip.

### 6.5 Complete `<android/...>` / `AAsset` / `ANativeWindow` inventory (native code)

`<android/...>` includes in native sources (12 lines, all accounted for above):

- `chimahon/src/main/cpp/native_epub_jni.cpp:3` — `android/log.h` (3 log calls `:393,:413,:1314`)
- `chimahon/src/main/cpp/dictionary_core_jni.cpp:11` — `android/bitmap.h` (unguarded; uses `:489-497`)
- `chimahon/src/main/cpp/android_dictionary_fonts.cpp:3-6` — `api-level.h`, `font.h`, `font_matcher.h`, `system_fonts.h` (whole file Android-only)
- `chimahon/src/main/cpp/hoshidicts_profile.hpp:12-13` — `log.h`, `trace.h` (guarded `:11`)
- `dictionary-renderer-core/src/profile.hpp:9` — `log.h` (guarded `:8`)
- `chimahon-local-ocr/src/main/cpp/lens_asset_init.cpp:33-35` — `log.h`, `asset_manager.h`, `asset_manager_jni.h` (exclude whole module)

`AAsset*`: only in `lens_asset_init.cpp` (`:34-35` includes, `:58` global, `:498` singleton write, `:542` `AAssetManager_fromJava`, `:576` exported getter) — module excluded on desktop.
`ANativeWindow`: **none anywhere in native code** (whole-tree grep finds no genuine hits). No EGL/GLES/Vulkan usage in the engines either — all rendering is CPU software rasterization into caller-provided buffers, which is what makes this port cheap.
