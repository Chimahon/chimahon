#include <jni.h>
#include <net.h>
#include <datareader.h>
#include <algorithm>
#include <cmath>
#include <memory>
#include <vector>
#include "live_shapes.h"
#include "live_crop.h"
#include "live_db.h"

#define JNI_METHOD(name) Java_chimahon_local_ocr_MangaLiveOcr_##name
namespace {
struct Engine {
    live::Sampler sampler;
    live::Outputs outputs;
    ncnn::PoolAllocator workspace;
    ncnn::UnlockedPoolAllocator pool;
    ncnn::Mat detIn, recIn;
    ncnn::Net det, rec;
};

struct Path {
    JNIEnv* env;
    jstring value;
    const char* text;
    Path(JNIEnv* e, jstring s) : env(e), value(s), text(e->GetStringUTFChars(s, nullptr)) {}
    ~Path() { if (text) env->ReleaseStringUTFChars(value, text); }
};

// The caller owns the cancellation probe for the duration of this synchronous JNI call.
struct WeightReader final : ncnn::DataReaderFromStdio {
    JNIEnv* env;
    jobject probe;
    jmethodID active;
    WeightReader(FILE* f, JNIEnv* e, jobject j)
        : DataReaderFromStdio(f), env(e), probe(j),
          active(e->GetMethodID(e->GetObjectClass(j), "isLoading", "()Z")) {}
    size_t read(void* output, size_t count) const override {
        size_t done = 0;
        while (done < count && active && env->CallBooleanMethod(probe, active)) {
            auto n = DataReaderFromStdio::read(static_cast<char*>(output) + done,
                std::min<size_t>(count - done, 65536));
            if (!n) break;
            done += n;
        }
        return done;
    }
};

live::Shape shape(const ncnn::Mat& m) {
    return {m.dims, m.w, m.h, m.c, m.elempack, m.elemsize};
}

bool infer(ncnn::Net& net, const ncnn::Mat& input, ncnn::Mat& output) {
    auto ex = net.create_extractor();
    return ex.input("input", input) == 0 && ex.extract("output", output) == 0 && !output.empty();
}
}

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(create)(JNIEnv*, jobject) {
    return reinterpret_cast<jlong>(new Engine());
}
extern "C" JNIEXPORT void JNICALL JNI_METHOD(destroy)(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Engine*>(handle);
}
extern "C" JNIEXPORT jboolean JNICALL JNI_METHOD(load)(
    JNIEnv* env, jobject self, jlong handle, jboolean rec, jstring param, jstring bin, jint threads) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    auto& net = rec ? engine->rec : engine->det;
    net.opt.num_threads = threads;
    net.opt.blob_allocator = &engine->pool;
    net.opt.workspace_allocator = &engine->workspace;
    net.opt.use_fp16_storage = true;
    net.opt.use_fp16_packed = true;
    net.opt.use_fp16_arithmetic = true;
    Path p(env, param), b(env, bin);
    if (!p.text || !b.text || net.load_param(p.text) != 0) return false;
    std::unique_ptr<FILE, decltype(&fclose)> f(fopen(b.text, "rb"), fclose);
    if (!f) return false;
    WeightReader reader(f.get(), env, self);
    return net.load_model(reader) == 0;
}

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(nativePlane)(
    JNIEnv* env, jobject, jlong handle, jobject buffer, jint offset, jint limit,
    jint w, jint h, jint stride, jint step, jboolean reset, jobject destination) {
    auto* base = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    const auto capacity = env->GetDirectBufferCapacity(buffer);
    if (!base || offset < 0 || limit < offset || limit > capacity) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid capture buffer");
        return 0;
    }
    const live::Plane src{base + offset, w, h, stride, step};
    if (!src.valid(limit - offset)) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid capture plane strides");
        return 0;
    }
    if (!destination) return static_cast<jlong>(reinterpret_cast<Engine*>(handle)->sampler.update(src, reset));
    auto* dst = static_cast<uint8_t*>(env->GetDirectBufferAddress(destination));
    if (!dst || env->GetDirectBufferCapacity(destination) < 4LL*w*h) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid snapshot buffer");
        return 0;
    }
    src.copy(dst);
    return 0;
}

extern "C" JNIEXPORT jfloatArray JNICALL JNI_METHOD(predict)(
    JNIEnv* env, jobject, jlong handle, jobject frame, jint fw, jint fh,
    jint l, jint t, jint r, jint b, jboolean rec, jint w, jint h, jint vocab,
    jint width, jfloat start, jfloat end, jfloat skew) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    const auto* src = static_cast<uint8_t*>(env->GetDirectBufferAddress(frame));
    if (!src || env->GetDirectBufferCapacity(frame) < 4LL*fw*fh ||
        l < 0 || t < 0 || r > fw || b > fh || l >= r || t >= b || w <= 0 || h <= 0) return nullptr;
    auto& input = rec ? engine->recIn : engine->detIn;
    if (rec) {
        if (width <= 0 || width > w || h != 48 || !(0 <= start && start < end && end <= 1) ||
            !std::isfinite(skew)) return nullptr;
        live::crop({src,fw,fh,4*fw,4}, l,t,r,b,width,w,start,end,skew, input, &engine->pool);
    } else {
        input = ncnn::Mat::from_pixels_resize(src + (t*fw+l)*4, ncnn::Mat::PIXEL_RGBA2RGB,
            r-l, b-t, fw*4, w, h, &engine->pool);
        const float means[] = {0.485f*255, 0.456f*255, 0.406f*255};
        const float scales[] = {1/(0.229f*255), 1/(0.224f*255), 1/(0.225f*255)};
        input.substract_mean_normalize(means, scales);
    }
    ncnn::Mat out;
    if (!infer(rec ? engine->rec : engine->det, input, out)) return nullptr;
    if (rec ? !shape(out).recognition(vocab) : !shape(out).detection(w,h)) return nullptr;
    auto& outputs = engine->outputs;
    bool finite = rec ? outputs.peaks(out.row(0),vocab,out.h) : outputs.boxes(out.row(0),w,h,l,t,r,b);
    if (!finite) {
        env->ThrowNew(env->FindClass("java/lang/ArithmeticException"), "Non-finite OCR output");
        return nullptr;
    }
    const auto& values = outputs.result;
    auto copy = env->NewFloatArray(values.size());
    if (copy && !values.empty()) env->SetFloatArrayRegion(copy, 0, values.size(), values.data());
    return copy;
}
