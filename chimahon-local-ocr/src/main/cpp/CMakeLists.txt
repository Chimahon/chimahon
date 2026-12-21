cmake_minimum_required(VERSION 3.22.1)
project("chimahon_ocr_local")

# lens_asset_init — seeds the MediaPipe Singleton<AssetManager> before
# NativeCreateEngineManager is invoked by liblens_ondevice_engine_play_ml.so.
# Uses dlopen/dlsym to call InitializeFromActivity on the singleton, or falls
# back to direct GOT-patching of the in-memory singleton offset.
add_library(lens_asset_init SHARED lens_asset_init.cpp)

find_library(log-lib  log)
find_library(android-lib android)

target_link_libraries(lens_asset_init
    ${log-lib}
    ${android-lib}
    dl
)

# The model bundle contains NCNN parameter/weight pairs. Its prebuilt
# libpaddle_ocr exports only full-page OCR, with no separate det/rec calls.
# Pin the CPU-only SDK used to produce the FP16 graphs. No model is embedded.
include(FetchContent)
FetchContent_Declare(ncnn_sdk
    URL https://github.com/Tencent/ncnn/releases/download/20260526/ncnn-20260526-android.zip
    URL_HASH SHA256=85b18b875488585c2d21360430e0e54abb6c04aa88094b471c20208ab55ff796)
FetchContent_MakeAvailable(ncnn_sdk)
set(ncnn_DIR "${ncnn_sdk_SOURCE_DIR}/${ANDROID_ABI}/lib/cmake/ncnn")
find_package(ncnn CONFIG REQUIRED)
add_library(chimahon_live SHARED live_ocr.cpp)
target_link_libraries(chimahon_live PRIVATE ncnn)
target_link_options(chimahon_live PRIVATE "-Wl,--exclude-libs,ALL")
