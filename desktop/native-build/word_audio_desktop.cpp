// Desktop (Windows/Linux) word_audio_jni implementation backed by SQLite amalgamation.
// Resolves the file path recorded by ParcelFileDescriptor.detachFd() via JNI and opens
// the SQLite database directly read-only without POSIX mmap.
#include <jni.h>
#include <sqlite3.h>
#include <cstdint>
#include <cstdio>
#include <string>

namespace {

struct DesktopAudioDb {
    sqlite3* db;
};

DesktopAudioDb* asHandle(jlong h) {
    return reinterpret_cast<DesktopAudioDb*>(static_cast<uintptr_t>(h));
}

std::string takeDesktopPath(JNIEnv* env, jint fd) {
    jclass pfdCls = env->FindClass("android/os/ParcelFileDescriptor");
    if (!pfdCls) {
        env->ExceptionClear();
        return {};
    }
    jmethodID takeMethod = env->GetStaticMethodID(pfdCls, "takeDesktopPath", "(I)Ljava/lang/String;");
    if (!takeMethod) {
        env->ExceptionClear();
        env->DeleteLocalRef(pfdCls);
        return {};
    }
    auto jPath = static_cast<jstring>(env->CallStaticObjectMethod(pfdCls, takeMethod, fd));
    env->DeleteLocalRef(pfdCls);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return {};
    }
    if (!jPath) return {};
    const char* utf = env->GetStringUTFChars(jPath, nullptr);
    std::string out = utf ? std::string(utf) : std::string();
    if (utf) env->ReleaseStringUTFChars(jPath, utf);
    env->DeleteLocalRef(jPath);
    return out;
}

bool isSafeSourceChar(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
           (c >= '0' && c <= '9') || c == '_' || c == '-';
}

std::string buildOrderClause(const char* order) {
    std::string orderClause = "CASE source ";
    std::string list(order ? order : "");
    int idx = 0;
    size_t start = 0;
    while (start <= list.size()) {
        size_t comma = list.find(',', start);
        std::string src = (comma == std::string::npos)
            ? list.substr(start)
            : list.substr(start, comma - start);
        bool valid = !src.empty();
        for (char c : src) {
            if (!isSafeSourceChar(c)) {
                valid = false;
                break;
            }
        }
        if (valid) {
            char buf[160];
            std::snprintf(buf, sizeof(buf), "WHEN '%s' THEN %d ", src.c_str(), idx);
            orderClause += buf;
            ++idx;
        }
        if (comma == std::string::npos) break;
        start = comma + 1;
    }
    orderClause += "ELSE 999 END";
    return orderClause;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) {
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeOpen(
    JNIEnv* env,
    jobject /*thiz*/,
    jint fd,
    jlong size
) {
    std::string path = takeDesktopPath(env, fd);
    if (path.empty() || size <= 0) {
        return 0;
    }

    sqlite3* db = nullptr;
    int rc = sqlite3_open_v2(
        path.c_str(),
        &db,
        SQLITE_OPEN_READONLY | SQLITE_OPEN_FULLMUTEX,
        nullptr
    );
    if (rc != SQLITE_OK || !db) {
        if (db) sqlite3_close(db);
        return 0;
    }

    sqlite3_exec(db, "PRAGMA query_only=1;", nullptr, nullptr, nullptr);
    sqlite3_exec(db, "PRAGMA temp_store=MEMORY;", nullptr, nullptr, nullptr);
    sqlite3_exec(db, "PRAGMA cache_size=-65536;", nullptr, nullptr, nullptr);
    sqlite3_exec(db, "PRAGMA mmap_size=268435456;", nullptr, nullptr, nullptr);

    auto* handle = new DesktopAudioDb{db};
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(handle));
}

extern "C" JNIEXPORT void JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeClose(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong h
) {
    DesktopAudioDb* handle = asHandle(h);
    if (!handle) return;
    if (handle->db) {
        sqlite3_close(handle->db);
    }
    delete handle;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeTestConnection(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong h
) {
    DesktopAudioDb* handle = asHandle(h);
    if (!handle || !handle->db) return JNI_FALSE;
    sqlite3_stmt* stmt = nullptr;
    jboolean ok = JNI_FALSE;
    if (sqlite3_prepare_v2(handle->db, "SELECT count(*) FROM entries LIMIT 1", -1, &stmt, nullptr) == SQLITE_OK) {
        if (sqlite3_step(stmt) == SQLITE_ROW) {
            ok = JNI_TRUE;
        }
        sqlite3_finalize(stmt);
    }
    return ok;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeFindEntries(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong h,
    jstring jTerm,
    jstring jReading,
    jstring jSourceOrder
) {
    DesktopAudioDb* handle = asHandle(h);
    if (!handle || !handle->db) return nullptr;

    jclass entryCls = env->FindClass("chimahon/audio/WordAudioDatabase$LocalEntry");
    if (!entryCls) {
        env->ExceptionClear();
        return nullptr;
    }
    jmethodID ctor = env->GetMethodID(
        entryCls,
        "<init>",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"
    );
    if (!ctor) {
        env->ExceptionClear();
        env->DeleteLocalRef(entryCls);
        return nullptr;
    }

    const char* term = jTerm ? env->GetStringUTFChars(jTerm, nullptr) : "";
    const char* read = jReading ? env->GetStringUTFChars(jReading, nullptr) : "";
    const char* order = jSourceOrder ? env->GetStringUTFChars(jSourceOrder, nullptr) : "";

    std::string orderClause = buildOrderClause(order);
    std::string sql;
    if (read[0] == '\0') {
        sql = "SELECT file, source, speaker, display, reading, expression "
              "FROM entries WHERE expression = ? "
              "ORDER BY " + orderClause + " LIMIT 1";
    } else {
        sql = "SELECT file, source, speaker, display, reading, expression "
              "FROM entries WHERE expression = ? OR reading = ? "
              "ORDER BY CASE WHEN reading = ? THEN 0 ELSE 1 END, " + orderClause + " LIMIT 1";
    }

    jobjectArray result = env->NewObjectArray(1, entryCls, nullptr);
    sqlite3_stmt* stmt = nullptr;
    if (result && sqlite3_prepare_v2(handle->db, sql.c_str(), -1, &stmt, nullptr) == SQLITE_OK) {
        sqlite3_bind_text(stmt, 1, term, -1, SQLITE_TRANSIENT);
        if (read[0] != '\0') {
            sqlite3_bind_text(stmt, 2, read, -1, SQLITE_TRANSIENT);
            sqlite3_bind_text(stmt, 3, read, -1, SQLITE_TRANSIENT);
        }
        if (sqlite3_step(stmt) == SQLITE_ROW) {
            auto js = [&](int col, bool allowNull) -> jstring {
                const unsigned char* v = sqlite3_column_text(stmt, col);
                if (!v && allowNull) return nullptr;
                return env->NewStringUTF(v ? reinterpret_cast<const char*>(v) : "");
            };
            jobject obj = env->NewObject(
                entryCls,
                ctor,
                js(0, false),
                js(1, false),
                js(2, true),
                js(3, true),
                js(4, false),
                js(5, false)
            );
            if (obj) {
                env->SetObjectArrayElement(result, 0, obj);
                env->DeleteLocalRef(obj);
            }
        }
        sqlite3_finalize(stmt);
    }

    if (jTerm && term) env->ReleaseStringUTFChars(jTerm, term);
    if (jReading && read) env->ReleaseStringUTFChars(jReading, read);
    if (jSourceOrder && order) env->ReleaseStringUTFChars(jSourceOrder, order);
    env->DeleteLocalRef(entryCls);
    return result;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_chimahon_audio_WordAudioDatabase_nativeGetAudioData(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong h,
    jstring jFile,
    jstring jSource
) {
    DesktopAudioDb* handle = asHandle(h);
    if (!handle || !handle->db) return nullptr;

    const char* file = jFile ? env->GetStringUTFChars(jFile, nullptr) : "";
    const char* src = jSource ? env->GetStringUTFChars(jSource, nullptr) : "";

    jbyteArray out = nullptr;
    sqlite3_stmt* stmt = nullptr;
    if (sqlite3_prepare_v2(
            handle->db,
            "SELECT data FROM android WHERE file = ? AND source = ?",
            -1,
            &stmt,
            nullptr) == SQLITE_OK) {
        sqlite3_bind_text(stmt, 1, file, -1, SQLITE_TRANSIENT);
        sqlite3_bind_text(stmt, 2, src, -1, SQLITE_TRANSIENT);
        if (sqlite3_step(stmt) == SQLITE_ROW) {
            const void* blob = sqlite3_column_blob(stmt, 0);
            int n = sqlite3_column_bytes(stmt, 0);
            if (blob && n > 0) {
                out = env->NewByteArray(n);
                if (out) {
                    env->SetByteArrayRegion(out, 0, n, static_cast<const jbyte*>(blob));
                }
            }
        }
        sqlite3_finalize(stmt);
    }

    if (jFile && file) env->ReleaseStringUTFChars(jFile, file);
    if (jSource && src) env->ReleaseStringUTFChars(jSource, src);
    return out;
}
