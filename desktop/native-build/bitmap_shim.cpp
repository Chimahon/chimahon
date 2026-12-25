// Desktop implementation of the <android/bitmap.h> surface used by
// dictionary_core_jni.cpp (rasterPortable), on top of the desktopand
// android.graphics.Bitmap getPixels/setPixels API.
//
// Byte-order note: the portable renderer writes RGBA byte order into the
// locked buffer (matching AndroidBitmap RGBA_8888 memory layout), while
// Java ARGB ints are 0xAARRGGBB values. The buffer is premultiplied as well,
// unlike the ints of getPixels/setPixels. Lock and unlock convert both.
#include "android/bitmap.h"

#include <algorithm>
#include <mutex>
#include <unordered_map>
#include <vector>

namespace {

struct BitmapApi {
    jclass cls = nullptr;
    jmethodID get_width = nullptr;
    jmethodID get_height = nullptr;
    jmethodID get_pixels = nullptr;
    jmethodID set_pixels = nullptr;
};

BitmapApi &api(JNIEnv *env) {
    static BitmapApi instance;
    static std::once_flag once;
    std::call_once(once, [&] {
        jclass local = env->FindClass("android/graphics/Bitmap");
        if (!local) return;
        instance.cls = static_cast<jclass>(env->NewGlobalRef(local));
        env->DeleteLocalRef(local);
        instance.get_width = env->GetMethodID(instance.cls, "getWidth", "()I");
        instance.get_height = env->GetMethodID(instance.cls, "getHeight", "()I");
        instance.get_pixels = env->GetMethodID(instance.cls, "getPixels", "([IIIIIII)V");
        instance.set_pixels = env->GetMethodID(instance.cls, "setPixels", "([IIIIIII)V");
    });
    return instance;
}

uint32_t swap_rb(uint32_t v) {
    return (v & 0xFF00FF00u) | ((v & 0x00FF0000u) >> 16) | ((v & 0x000000FFu) << 16);
}

template <typename Convert>
uint32_t map_colors(uint32_t v, Convert convert) {
    return (v & 0xFF000000u) | (convert((v >> 16) & 255) << 16) | (convert((v >> 8) & 255) << 8) | convert(v & 255);
}

uint32_t premultiply(uint32_t v) {
    const uint32_t a = v >> 24;
    return map_colors(v, [a](uint32_t c) { return (c * a + 127) / 255; });
}

uint32_t unpremultiply(uint32_t v) {
    const uint32_t a = v >> 24;
    if (a == 0) return 0;
    return map_colors(v, [a](uint32_t c) { return std::min(255u, (c * 255 + a / 2) / a); });
}

struct Locked {
    jintArray array = nullptr;
    jint *elements = nullptr;
    int width = 0;
    int height = 0;
};

std::mutex &registry_mutex() {
    static std::mutex m;
    return m;
}
std::unordered_map<jobject, Locked *> &registry() {
    static std::unordered_map<jobject, Locked *> r;
    return r;
}

bool ensure_api(JNIEnv *env, BitmapApi &out) {
    out = api(env);
    return out.cls && out.get_width && out.get_height && out.get_pixels && out.set_pixels;
}

} // namespace

extern "C" int32_t AndroidBitmap_getInfo(JNIEnv *env, jobject bitmap, AndroidBitmapInfo *info) {
    if (!env || !bitmap || !info) return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    BitmapApi a;
    if (!ensure_api(env, a)) return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    const jint w = env->CallIntMethod(bitmap, a.get_width);
    const jint h = env->CallIntMethod(bitmap, a.get_height);
    if (env->ExceptionCheck() || w <= 0 || h <= 0) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    }
    info->width = static_cast<uint32_t>(w);
    info->height = static_cast<uint32_t>(h);
    info->stride = static_cast<uint32_t>(w) * 4;
    info->format = ANDROID_BITMAP_FORMAT_RGBA_8888;
    info->flags = 0;
    return ANDROID_BITMAP_RESULT_SUCCESS;
}

extern "C" int32_t AndroidBitmap_lockPixels(JNIEnv *env, jobject bitmap, void **addr) {
    if (!env || !bitmap || !addr) return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    BitmapApi a;
    if (!ensure_api(env, a)) return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    }
    auto *locked = new Locked();
    locked->width = static_cast<int>(info.width);
    locked->height = static_cast<int>(info.height);
    locked->array = env->NewIntArray(static_cast<jsize>(static_cast<size_t>(locked->width) * locked->height));
    if (!locked->array) {
        delete locked;
        return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    }
    env->CallVoidMethod(bitmap, a.get_pixels, locked->array, 0, locked->width, 0, 0, locked->width, locked->height);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(locked->array);
        delete locked;
        return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    }
    locked->elements = env->GetIntArrayElements(locked->array, nullptr);
    if (!locked->elements) {
        env->DeleteLocalRef(locked->array);
        delete locked;
        return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    }
    const size_t count = static_cast<size_t>(locked->width) * locked->height;
    for (size_t i = 0; i < count; ++i) {
        locked->elements[i] = static_cast<jint>(swap_rb(premultiply(static_cast<uint32_t>(locked->elements[i]))));
    }
    *addr = locked->elements;
    std::lock_guard<std::mutex> lock(registry_mutex());
    registry()[bitmap] = locked;
    return ANDROID_BITMAP_RESULT_SUCCESS;
}

extern "C" int32_t AndroidBitmap_unlockPixels(JNIEnv *env, jobject bitmap) {
    if (!env || !bitmap) return ANDROID_BITMAP_RESULT_INVALID_INPUT;
    Locked *locked = nullptr;
    {
        std::lock_guard<std::mutex> lock(registry_mutex());
        auto it = registry().find(bitmap);
        if (it == registry().end()) return ANDROID_BITMAP_RESULT_INVALID_INPUT;
        locked = it->second;
        registry().erase(it);
    }
    BitmapApi a;
    const bool have_api = ensure_api(env, a);
    const size_t count = static_cast<size_t>(locked->width) * locked->height;
    for (size_t i = 0; i < count; ++i) {
        locked->elements[i] = static_cast<jint>(unpremultiply(swap_rb(static_cast<uint32_t>(locked->elements[i]))));
    }
    env->ReleaseIntArrayElements(locked->array, locked->elements, 0);
    if (have_api) {
        env->CallVoidMethod(bitmap, a.set_pixels, locked->array, 0, locked->width, 0, 0, locked->width, locked->height);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    env->DeleteLocalRef(locked->array);
    delete locked;
    return ANDROID_BITMAP_RESULT_SUCCESS;
}
