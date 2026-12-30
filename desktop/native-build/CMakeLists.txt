# Desktop (Windows/Linux) build of Chimahon's native runtime libraries:
#   dictionary_core.dll/.so       — dictionary renderer + hoshidicts lookup + native EPUB
#   word_audio_jni.dll/.so        — SQLite-backed word audio lookup
#   chimahon_screenai_jni.dll/.so — tiny JNI bridge loading downloaded chromescreenai.{dll,so}
#
# PaddleOCR and ScreenAI engines themselves are built once and published in
# Chimahon/chimahon-local-models releases.
cmake_minimum_required(VERSION 3.22)
project(chimahon_native_desktop LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(CheckIncludeFileCXX)
check_include_file_cxx(format HAVE_CXX_FORMAT)
if(NOT HAVE_CXX_FORMAT)
    add_compile_definitions(GLZ_USE_STD_FORMAT_FLOAT=0)
endif()

set(MIHON_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../.." CACHE PATH "Chimahon repository root")
set(CHIMAHON_CPP "${MIHON_DIR}/chimahon/src/main/cpp" CACHE PATH "Chimahon cpp directory")

if(NOT JAVA_HOME AND DEFINED ENV{JAVA_HOME})
    set(JAVA_HOME "$ENV{JAVA_HOME}")
endif()
if(NOT JAVA_HOME)
    message(FATAL_ERROR "JAVA_HOME not set: point it at a JDK for jni.h")
endif()
set(JNI_INCLUDE_DIRS "${JAVA_HOME}/include")
if(WIN32)
    list(APPEND JNI_INCLUDE_DIRS "${JAVA_HOME}/include/win32")
elseif(APPLE)
    list(APPEND JNI_INCLUDE_DIRS "${JAVA_HOME}/include/darwin")
else()
    list(APPEND JNI_INCLUDE_DIRS "${JAVA_HOME}/include/linux")
endif()
if(NOT EXISTS "${JAVA_HOME}/include/jni.h")
    message(FATAL_ERROR "jni.h not found under JAVA_HOME=${JAVA_HOME}")
endif()

set(DC_PORTABLE_RENDERER ON CACHE BOOL "" FORCE)
set(DC_BUILD_BENCHMARK OFF CACHE BOOL "" FORCE)

add_subdirectory("${MIHON_DIR}/dictionary-renderer-core" dictionary-renderer-core)
add_subdirectory("${CHIMAHON_CPP}/hoshidicts" hoshidicts)

# Generate a desktop-only wrapper copy of upstream hoshidicts_jni.cpp that routes
# JNI strings through Modified UTF-8 (HotSpot requires it for supplementary kanji/emoji)
# without editing chimahon/src/main/cpp/hoshidicts_jni.cpp.
set(_HOSHIDICTS_JNI_DESKTOP "${CMAKE_CURRENT_BINARY_DIR}/hoshidicts_jni_desktop.cpp")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${CHIMAHON_CPP}/hoshidicts_jni.cpp")
file(READ "${CHIMAHON_CPP}/hoshidicts_jni.cpp" _HOSHIDICTS_JNI_SRC)
string(REPLACE "#include \"hoshidicts_profile.hpp\""
    "#include \"hoshidicts_profile.hpp\"\n#include \"jni_strings.hpp\""
    _HOSHIDICTS_JNI_SRC "${_HOSHIDICTS_JNI_SRC}")
string(REPLACE "        const char *chars = env->GetStringUTFChars(input, nullptr);\n        std::string output(chars);\n        env->ReleaseStringUTFChars(input, chars);\n        return output;"
    "        return jni_strings::to_utf8(env, input);"
    _HOSHIDICTS_JNI_SRC "${_HOSHIDICTS_JNI_SRC}")
string(REPLACE "        return env->NewStringUTF(value.c_str());"
    "        return jni_strings::new_string(env, value);"
    _HOSHIDICTS_JNI_SRC "${_HOSHIDICTS_JNI_SRC}")
file(WRITE "${_HOSHIDICTS_JNI_DESKTOP}" "${_HOSHIDICTS_JNI_SRC}")

target_sources(dictionary_core PRIVATE
    "${CHIMAHON_CPP}/dictionary_core_jni.cpp"
    "${_HOSHIDICTS_JNI_DESKTOP}"
    "${CHIMAHON_CPP}/native_epub_jni.cpp"
    "${CHIMAHON_CPP}/native_epub/src/epub.cpp"
    "${CHIMAHON_CPP}/native_epub/src/xhtml.cpp"
    "${CHIMAHON_CPP}/native_epub/src/style.cpp"
    "${CHIMAHON_CPP}/native_epub/src/layout.cpp"
    "${CHIMAHON_CPP}/native_epub/src/fragment.cpp"
    "${CHIMAHON_CPP}/native_epub/src/font_engine.cpp"
    "${CHIMAHON_CPP}/native_epub/src/render.cpp"
    "${CHIMAHON_CPP}/native_epub/src/image.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/desktop_dictionary_fonts.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/bitmap_shim.cpp"
)
# Desktop NativeEpub leaf resolves desktop font paths before JNI; rename this
# one upstream export so the leaf's wrapper can call it (upstream source stays
# verbatim). dictionary_core is defined in the dictionary-renderer-core
# subdirectory, so the property is attached in that target's directory scope.
set_property(SOURCE "${CHIMAHON_CPP}/native_epub_jni.cpp" TARGET_DIRECTORY dictionary_core PROPERTY
    COMPILE_DEFINITIONS "Java_chimahon_nativeepub_NativeEpub_openDocument=Java_chimahon_nativeepub_NativeEpub_openDocumentNative")
target_include_directories(dictionary_core PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_SOURCE_DIR}/shim"
    ${JNI_INCLUDE_DIRS}
    "${CHIMAHON_CPP}"
    "${CHIMAHON_CPP}/native_epub/src"
    "${CHIMAHON_CPP}/native_epub/third_party/stb"
    "${MIHON_DIR}/dictionary-renderer-core/src"
)
target_link_libraries(dictionary_core PRIVATE hoshidicts)
if(TARGET zlibstatic)
    target_link_libraries(dictionary_core PRIVATE zlibstatic)
endif()

add_library(desktop_sqlite_amalgamation STATIC "${CHIMAHON_CPP}/sqlite/sqlite3.c")
target_include_directories(desktop_sqlite_amalgamation PUBLIC "${CHIMAHON_CPP}/sqlite")
target_compile_definitions(desktop_sqlite_amalgamation PUBLIC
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

add_library(word_audio_jni SHARED "${CMAKE_CURRENT_SOURCE_DIR}/word_audio_desktop.cpp")
target_include_directories(word_audio_jni PRIVATE ${JNI_INCLUDE_DIRS} "${CHIMAHON_CPP}")
target_link_libraries(word_audio_jni PRIVATE desktop_sqlite_amalgamation)

add_library(chimahon_screenai_jni SHARED "${CMAKE_CURRENT_SOURCE_DIR}/screenai_jni.cpp")
target_include_directories(chimahon_screenai_jni PRIVATE ${JNI_INCLUDE_DIRS})
if(UNIX AND NOT APPLE)
    target_link_libraries(chimahon_screenai_jni PRIVATE dl)
endif()

if(UNIX AND NOT APPLE)
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(WEBKITGTK REQUIRED IMPORTED_TARGET webkit2gtk-4.1 x11)
    add_library(chimahon_webview_jni SHARED "${CMAKE_CURRENT_SOURCE_DIR}/webview_gtk_jni.cpp")
    target_link_libraries(chimahon_webview_jni PRIVATE PkgConfig::WEBKITGTK)
else()
    add_library(chimahon_webview_jni SHARED "${CMAKE_CURRENT_SOURCE_DIR}/webview_jni.cpp")
endif()
target_include_directories(chimahon_webview_jni PRIVATE ${JNI_INCLUDE_DIRS} "${CMAKE_CURRENT_SOURCE_DIR}")
if(WIN32)
    set(_WV2_INCLUDE_DIR "${CMAKE_CURRENT_BINARY_DIR}/webview2-sdk/build/native/include")
    if(NOT EXISTS "${_WV2_INCLUDE_DIR}/WebView2.h")
        set(_WV2_NUPKG "${CMAKE_CURRENT_BINARY_DIR}/webview2-sdk/webview2.zip")
        file(MAKE_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}/webview2-sdk")
        file(DOWNLOAD
            "https://www.nuget.org/api/v2/package/Microsoft.Web.WebView2/1.0.2903.40"
            "${_WV2_NUPKG}"
            SHOW_PROGRESS)
        file(ARCHIVE_EXTRACT INPUT "${_WV2_NUPKG}" DESTINATION "${CMAKE_CURRENT_BINARY_DIR}/webview2-sdk")
    endif()
    target_include_directories(chimahon_webview_jni PRIVATE "${_WV2_INCLUDE_DIR}")
    target_link_libraries(chimahon_webview_jni PRIVATE ole32 shlwapi advapi32 user32 uuid)
endif()

if(WIN32)
    add_executable(Chimahon WIN32
        "${CMAKE_CURRENT_SOURCE_DIR}/launcher/chimahon_launcher.cpp"
        "${CMAKE_CURRENT_SOURCE_DIR}/launcher/chimahon.rc"
    )
    target_link_libraries(Chimahon PRIVATE shell32 user32)
    if(MINGW)
        target_link_options(Chimahon PRIVATE -mwindows -municode -static)
    endif()
else()
    add_executable(Chimahon "${CMAKE_CURRENT_SOURCE_DIR}/launcher/chimahon_launcher.cpp")
    if(UNIX AND NOT APPLE AND CMAKE_CXX_COMPILER_ID STREQUAL "GNU")
        target_link_options(Chimahon PRIVATE -static-libgcc -static-libstdc++)
    endif()
endif()

if(MINGW)
    target_link_options(dictionary_core PRIVATE -static-libgcc -static-libstdc++)
    target_link_options(word_audio_jni PRIVATE -static-libgcc -static-libstdc++)
    target_link_options(chimahon_screenai_jni PRIVATE -static-libgcc -static-libstdc++)
    target_link_options(chimahon_webview_jni PRIVATE -static-libgcc -static-libstdc++)
    set_target_properties(dictionary_core word_audio_jni chimahon_screenai_jni chimahon_webview_jni PROPERTIES PREFIX "")
elseif(UNIX AND NOT APPLE AND CMAKE_CXX_COMPILER_ID STREQUAL "GNU")
    target_link_options(dictionary_core PRIVATE -static-libgcc -static-libstdc++)
    target_link_options(word_audio_jni PRIVATE -static-libgcc -static-libstdc++)
    target_link_options(chimahon_screenai_jni PRIVATE -static-libgcc -static-libstdc++)
    target_link_options(chimahon_webview_jni PRIVATE -static-libgcc -static-libstdc++)
endif()
