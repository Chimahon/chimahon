cmake_minimum_required(VERSION 3.22.1)

project(hoshidicts_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(DC_BUILD_BENCHMARK OFF CACHE BOOL "" FORCE)
set(DC_PORTABLE_RENDERER ON CACHE BOOL "" FORCE)
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../../../dictionary-renderer-core" dictionary-renderer-core)
# Android supplies font files and bitmap storage; the renderer remains portable.
target_sources(dictionary_core PRIVATE dictionary_core_jni.cpp android_dictionary_fonts.cpp)
target_link_libraries(dictionary_core PRIVATE android jnigraphics dl log)

add_subdirectory(hoshidicts)
# Keep hoshidicts & zstd optimized even in Debug builds without modifying the upstream library.
if(TARGET hoshidicts)
    target_compile_options(hoshidicts PRIVATE -O2)
endif()
if(TARGET libzstd_static)
    target_compile_options(libzstd_static PRIVATE -O2)
endif()

# One shared library owns both the lookup engine and the renderer, so a native
# card plan can consume hoshidicts structs without crossing a library boundary
# or duplicating the static dictionary state.
target_sources(dictionary_core PRIVATE hoshidicts_jni.cpp)
target_include_directories(dictionary_core PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(dictionary_core PRIVATE hoshidicts)

# ─── Native EPUB reader engine ─────────────────────────────────────────────
# Same pattern as hoshidicts above: sources join dictionary_core so the
# HarfBuzz/FreeType targets built by dictionary-renderer-core serve both
# the dictionary renderer and the EPUB engine (no duplicate font stack).
# stb_image is header-only public domain; zlib is the shared zlibstatic
# target from portable_renderer.cmake (the vendored subset under
# native_epub/third_party/zlib is only a fallback reference, not built).
target_sources(dictionary_core PRIVATE
    native_epub_jni.cpp
    native_epub/src/epub.cpp
    native_epub/src/xhtml.cpp
    native_epub/src/style.cpp
    native_epub/src/layout.cpp
    native_epub/src/fragment.cpp
    native_epub/src/font_engine.cpp
    native_epub/src/render.cpp
    native_epub/src/image.cpp
)
target_include_directories(dictionary_core PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/native_epub/src
    ${CMAKE_CURRENT_SOURCE_DIR}/native_epub/third_party/stb
    ${CMAKE_CURRENT_SOURCE_DIR}/../../../../dictionary-renderer-core/src
)
if(TARGET zlibstatic)
    target_link_libraries(dictionary_core PRIVATE zlibstatic)
endif()

# ─── SQLite amalgamation as a private static lib ─────────────────────────
add_library(sqlite_amalgamation STATIC
    sqlite/sqlite3.c
)
target_include_directories(sqlite_amalgamation PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/sqlite
)
target_compile_definitions(sqlite_amalgamation PUBLIC
    SQLITE_THREADSAFE=1
    SQLITE_ENABLE_DESERIALIZE=1
    SQLITE_OMIT_LOAD_EXTENSION=1
    SQLITE_OMIT_AUTHORIZATION=1
    SQLITE_OMIT_EXPLAIN=1
    SQLITE_OMIT_DEPRECATED=1
    SQLITE_OMIT_FOREIGN_KEY=1
    SQLITE_OMIT_BUILTIN_TEST=1
    SQLITE_OMIT_INCRBLOB=1
    SQLITE_OMIT_UPSERT=1
    SQLITE_OMIT_JSON=1
    SQLITE_OMIT_DATETIME_FUNCS=1
    SQLITE_OMIT_PROGRESS_CALLBACK=1
    SQLITE_TEMP_STORE=2
    SQLITE_DEFAULT_MEMSTATUS=0
)
target_compile_options(sqlite_amalgamation PRIVATE
    -Os
    -ffunction-sections
    -fdata-sections
)

# ─── Word Audio JNI shim ─────────────────────────────────────────────────
add_library(word_audio_jni SHARED
    word_audio_jni.cpp
)
find_library(log-lib log)
target_link_libraries(word_audio_jni PRIVATE
    sqlite_amalgamation
    ${log-lib}
)
target_compile_options(word_audio_jni PRIVATE
    -Os
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
)
target_link_options(word_audio_jni PRIVATE
    -Wl,--gc-sections
    -Wl,-z,noexecstack
    -Wl,-z,relro
    -Wl,-z,now
)
