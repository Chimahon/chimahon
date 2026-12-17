// Desktop placeholder for word_audio_jni.
//
// The upstream word_audio_jni.cpp mmaps a SAF file descriptor and hands the
// buffer to sqlite3_deserialize; there is no SAF fd on desktop (WordAudio
// database files open through desktopand's ContentResolver instead), so a
// faithful port needs a Kotlin-side leaf redesign (pass a file path, let
// native open it directly). Until then this stub keeps
// System.loadLibrary("word_audio_jni") succeeding and fails every operation
// gracefully: WordAudioDatabase already handles nativeOpen returning 0
// ("nativeOpen failed" path), nativeClose is a no-op, and the query entry
// points return null/false. The word-audio feature therefore degrades to
// "no audio" instead of crashing with UnsatisfiedLinkError.
#include <jni.h>

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM * /*vm*/, void * /*reserved*/) {
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeOpen(JNIEnv * /*env*/, jobject /*thiz*/, jint /*fd*/, jlong /*size*/) {
    return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeClose(JNIEnv * /*env*/, jobject /*thiz*/, jlong /*handle*/) {
}

extern "C" JNIEXPORT jboolean JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeTestConnection(JNIEnv * /*env*/, jobject /*thiz*/, jlong /*handle*/) {
    return JNI_FALSE;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeFindEntries(
    JNIEnv * /*env*/, jobject /*thiz*/, jlong /*handle*/,
    jstring /*term*/, jstring /*reading*/, jstring /*sourceOrder*/) {
    return nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeGetAudioData(
    JNIEnv * /*env*/, jobject /*thiz*/, jlong /*handle*/,
    jstring /*file*/, jstring /*source*/) {
    return nullptr;
}
