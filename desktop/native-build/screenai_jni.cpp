// JNI bridge to Chrome's ScreenAI OCR library (chrome_screen_ai.dll),
// called through its stable C API — the same exports owocr and AuroraWright's
// clean-room reimplementation target. The DLL + model files are downloaded
// on demand (see ScreenAiModels.kt) into <files>/screenai_models/resources;
// this shim only dlopens it and forwards calls:
//   SetFileContentFunctions(sizeFn, contentFn)  — model file reads
//   InitOCRUsingCallback() / SetOCRLightMode(bool) / GetMaxImageDimension()
//   PerformOCR(const SkBitmap*, uint32_t*) -> char* (VisualAnnotation proto)
//   FreeLibraryAllocatedCharArray(char*) / UninitializeOCR()
//
// SkBitmap layout mirrors owocr's ctypes definition (Skia's on-disk ABI):
//   SkBitmap  { void* fPixelRef; SkPixmap fPixmap; uint32_t fFlags; }
//   SkPixmap  { void* fPixels; size_t fRowBytes; SkImageInfo fInfo; }
//   SkImageInfo { SkColorInfo fColorInfo; SkISize fDimensions; }
//   SkColorInfo { void* fColorSpace; int32 fColorType; int32 fAlphaType; }
// RGBA_8888 color type = 4, premultiplied alpha = 1 (owocr uses the same).
#include <jni.h>

#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <string>

#ifdef _WIN32
#include <windows.h>
#else
#include <dlfcn.h>
#endif

namespace {

using SizeFn = uint32_t (*)(const char *);
using ContentFn = void (*)(const char *, uint32_t, void *);
using SetFileContentFunctionsFn = void (*)(SizeFn, ContentFn);
using InitOCRFn = bool (*)();
using SetLightModeFn = void (*)(bool);
using GetMaxDimFn = uint32_t (*)();
using UninitializeFn = void (*)();
using FreeCharArrayFn = void (*)(char *);

struct SkColorInfo {
    void *colorSpace;
    int32_t colorType;
    int32_t alphaType;
};
struct SkISize {
    int32_t width;
    int32_t height;
};
struct SkImageInfo {
    SkColorInfo colorInfo;
    SkISize dimensions;
};
struct SkPixmap {
    void *pixels;
    size_t rowBytes;
    SkImageInfo info;
};
struct SkBitmap {
    void *pixelRef;
    SkPixmap pixmap;
    uint32_t flags;
};

using PerformOCRFn = char *(*)(const SkBitmap *, uint32_t *);

void *g_lib = nullptr;
SetFileContentFunctionsFn g_setFileContentFunctions = nullptr;
InitOCRFn g_initOCR = nullptr;
SetLightModeFn g_setLightMode = nullptr;
GetMaxDimFn g_getMaxDim = nullptr;
UninitializeFn g_uninitialize = nullptr;
PerformOCRFn g_performOCR = nullptr;
FreeCharArrayFn g_freeCharArray = nullptr;

std::mutex g_mutex;
std::filesystem::path g_resourcesDir;
bool g_initialized = false;

uint32_t fileContentSize(const char *path) {
    std::error_code ec;
    const auto full = g_resourcesDir / path;
    const auto size = std::filesystem::file_size(full, ec);
    return ec ? 0 : static_cast<uint32_t>(size);
}

void fileContent(const char *path, uint32_t size, void *dst) {
    std::ifstream in(g_resourcesDir / path, std::ios::binary);
    if (!in) return;
    in.read(static_cast<char *>(dst), size);
}

template <typename T>
T symbol(const char *name) {
#ifdef _WIN32
    return reinterpret_cast<T>(GetProcAddress(static_cast<HMODULE>(g_lib), name));
#else
    return reinterpret_cast<T>(dlsym(g_lib, name));
#endif
}

bool loadLibrary(const std::filesystem::path &dllPath) {
    if (g_lib) return true;
#ifdef _WIN32
    // The ScreenAI DLL directory must be searchable for its own deps.
    SetDllDirectoryW(dllPath.parent_path().wstring().c_str());
    g_lib = LoadLibraryW(dllPath.wstring().c_str());
#else
    g_lib = dlopen(dllPath.string().c_str(), RTLD_NOW | RTLD_LOCAL);
#endif
    if (!g_lib) return false;
    g_setFileContentFunctions = symbol<SetFileContentFunctionsFn>("SetFileContentFunctions");
    g_initOCR = symbol<InitOCRFn>("InitOCRUsingCallback");
    g_setLightMode = symbol<SetLightModeFn>("SetOCRLightMode");
    g_getMaxDim = symbol<GetMaxDimFn>("GetMaxImageDimension");
    g_uninitialize = symbol<UninitializeFn>("UninitializeOCR");
    g_performOCR = symbol<PerformOCRFn>("PerformOCR");
    g_freeCharArray = symbol<FreeCharArrayFn>("FreeLibraryAllocatedCharArray");
    return g_setFileContentFunctions && g_initOCR && g_performOCR && g_freeCharArray;
}

std::string toUtf8(JNIEnv *env, jstring value) {
    if (!value) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL Java_desktop_ocr_ScreenAiNative_nativeInit(JNIEnv *env, jclass, jstring resourcesDir) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_initialized) return JNI_TRUE;
    g_resourcesDir = toUtf8(env, resourcesDir);
    // Accept lib/<platform>/ from chimahon-local-models releases as well as direct root DLLs/SOs.
    std::filesystem::path dllPath;
    std::error_code ec;
#ifdef _WIN32
    for (const char *name : {
             "lib/windows-x64/chromescreenai.dll",
             "chromescreenai.dll",
             "chrome_screen_ai.dll",
             "libchromescreenai.dll",
         }) {
        const auto candidate = g_resourcesDir / name;
        if (std::filesystem::exists(candidate, ec)) { dllPath = candidate; break; }
    }
#else
    for (const char *name : {
             "lib/linux-x64/libchromescreenai.so",
             "libchromescreenai.so",
             "chromescreenai.so",
         }) {
        const auto candidate = g_resourcesDir / name;
        if (std::filesystem::exists(candidate, ec)) { dllPath = candidate; break; }
    }
#endif
    if (dllPath.empty()) return JNI_FALSE;
    if (!std::filesystem::exists(dllPath, ec)) return JNI_FALSE;
    if (!loadLibrary(dllPath)) return JNI_FALSE;
    g_setFileContentFunctions(&fileContentSize, &fileContent);
    if (!g_initOCR()) return JNI_FALSE;
    if (g_setLightMode) g_setLightMode(false);
    g_initialized = true;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL Java_desktop_ocr_ScreenAiNative_nativeMaxDimension(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_initialized || !g_getMaxDim) return 0;
    return static_cast<jint>(g_getMaxDim());
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_desktop_ocr_ScreenAiNative_nativePerformOCR(
    JNIEnv *env, jclass, jbyteArray rgba, jint width, jint height, jboolean light) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_initialized || !g_performOCR || !rgba || width <= 0 || height <= 0) return nullptr;
    const jsize expected = width * height * 4;
    if (env->GetArrayLength(rgba) < expected) return nullptr;
    if (g_setLightMode) g_setLightMode(light == JNI_TRUE);
    const uint32_t maxDim = g_getMaxDim ? g_getMaxDim() : 0;
    (void)maxDim; // caller scales oversize pages before calling
    jbyte *pixels = env->GetByteArrayElements(rgba, nullptr);
    if (!pixels) return nullptr;
    SkBitmap bitmap{};
    bitmap.pixelRef = nullptr;
    bitmap.pixmap.pixels = pixels;
    bitmap.pixmap.rowBytes = static_cast<size_t>(width) * 4;
    bitmap.pixmap.info.colorInfo.colorSpace = nullptr;
    bitmap.pixmap.info.colorInfo.colorType = 4;  // kRGBA_8888
    bitmap.pixmap.info.colorInfo.alphaType = 1;  // kPremul
    bitmap.pixmap.info.dimensions.width = width;
    bitmap.pixmap.info.dimensions.height = height;
    bitmap.flags = 0;
    uint32_t length = 0;
    char *result = g_performOCR(&bitmap, &length);
    env->ReleaseByteArrayElements(rgba, pixels, JNI_ABORT);
    if (!result || length == 0) return nullptr;
    jbyteArray out = env->NewByteArray(static_cast<jsize>(length));
    if (out) env->SetByteArrayRegion(out, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte *>(result));
    g_freeCharArray(result);
    return out;
}

extern "C" JNIEXPORT void JNICALL Java_desktop_ocr_ScreenAiNative_nativeShutdown(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_initialized && g_uninitialize) g_uninitialize();
    g_initialized = false;
}
