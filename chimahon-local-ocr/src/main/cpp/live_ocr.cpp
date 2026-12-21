#include <jni.h>
#include <net.h>
#include <datareader.h>
#include <algorithm>
#include <cmath>
#include <memory>
#include <vector>
#include "live_shapes.h"

#define JNI_METHOD(name) Java_chimahon_local_ocr_MangaLiveOcr_##name
namespace {
struct Engine {
    ncnn::Net det, rec;
};

struct Path {
    JNIEnv* env;
    jstring value;
    const char* text;
    Path(JNIEnv* e, jstring s) : env(e), value(s), text(e->GetStringUTFChars(s, nullptr)) {}
    ~Path() { if (text) env->ReleaseStringUTFChars(value, text); }
};

// The caller owns job for the duration of this synchronous JNI call.
struct WeightReader final : ncnn::DataReaderFromStdio {
    JNIEnv* env;
    jobject job;
    jmethodID active;
    WeightReader(FILE* f, JNIEnv* e, jobject j)
        : DataReaderFromStdio(f), env(e), job(j),
          active(e->GetMethodID(e->GetObjectClass(j), "isActive", "()Z")) {}
    size_t read(void* output, size_t count) const override {
        size_t done = 0;
        while (done < count && active && env->CallBooleanMethod(job, active)) {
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
    JNIEnv* env, jobject, jlong handle, jboolean rec, jstring param, jstring bin, jint threads, jobject job) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    auto& net = rec ? engine->rec : engine->det;
    net.opt.num_threads = threads;
    net.opt.use_fp16_storage = true;
    net.opt.use_fp16_packed = true;
    net.opt.use_fp16_arithmetic = true;
    Path p(env, param), b(env, bin);
    if (!p.text || !b.text || net.load_param(p.text) != 0) return false;
    std::unique_ptr<FILE, decltype(&fclose)> f(fopen(b.text, "rb"), fclose);
    if (!f) return false;
    WeightReader reader(f.get(), env, job);
    return net.load_model(reader) == 0;
}

extern "C" JNIEXPORT jfloatArray JNICALL JNI_METHOD(predict)(
    JNIEnv* env, jobject, jlong handle, jboolean rec, jobject rgba, jint w, jint h, jint vocab) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    auto* pixels = static_cast<unsigned char*>(env->GetDirectBufferAddress(rgba));
    if (!pixels || env->GetDirectBufferCapacity(rgba) < 4LL*w*h) return nullptr;
    auto input = ncnn::Mat::from_pixels(pixels, ncnn::Mat::PIXEL_RGBA2RGB, w, h);
    const float means[] = {0.485f*255, 0.456f*255, 0.406f*255};
    const float scales[] = {1/(0.229f*255), 1/(0.224f*255), 1/(0.225f*255)};
    const float gray[] = {127.5f, 127.5f, 127.5f};
    const float norm[] = {1/127.5f, 1/127.5f, 1/127.5f};
    input.substract_mean_normalize(rec ? gray : means, rec ? norm : scales);
    ncnn::Mat out;
    if (!infer(rec ? engine->rec : engine->det, input, out)) return nullptr;
    if (rec ? !shape(out).recognition(vocab) : !shape(out).detection(w,h)) return nullptr;
    // Transfer owned values before out and its allocator go out of scope.
    auto copy = env->NewFloatArray(out.w * out.h);
    if (copy) env->SetFloatArrayRegion(copy, 0, out.w * out.h, out.row(0));
    return copy;
}
