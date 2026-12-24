#include <jni.h>
#include <pthread.h>

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <string_view>
#include <vector>

#include "hoshidicts/include/hoshidicts.h"
#include "hoshidicts_profile.hpp"

namespace {
    struct LegacySlot {
        uint64_t hash;
        uint64_t offset;
    };

    struct PhfSlot {
        uint32_t tag;
        uint32_t offset;
    };

    struct LookupObject {
        DictionaryQuery query;
        Deinflector deinflector;
        std::unique_ptr<Lookup> lookup;
        /* Retained so card grouping can happen natively without a second query. */
        std::mutex last_mutex;
        std::vector<LookupResult> last_results;

        LookupObject() : lookup(std::make_unique<Lookup>(query, deinflector)) {}
    };

    LookupObject *as_object(jlong handle) { return reinterpret_cast<LookupObject *>(handle); }

    void failure(JNIEnv *env, const char *message) {
        if (env->ExceptionCheck())
            return;
        auto type = env->FindClass("java/lang/IllegalStateException");
        if (type) {
            env->ThrowNew(type, message);
            env->DeleteLocalRef(type);
        }
    }

    /*
     * Every entry point that takes a session handle validates it first. A zero handle used to be
     * dereferenced straight through, which killed the process instead of raising to Kotlin.
     */
    LookupObject *valid_object(JNIEnv *env, jlong session) {
        LookupObject *obj = as_object(session);
        if (!obj) failure(env, "Dictionary session is closed");
        return obj;
    }

    std::string jstring_to_std_string(JNIEnv *env, jstring input) {
        const char *chars = env->GetStringUTFChars(input, nullptr);
        std::string output(chars);
        env->ReleaseStringUTFChars(input, chars);
        return output;
    }

    template<typename Fn>
    void for_each_string(JNIEnv *env, jobjectArray arr, Fn fn) {
        const jsize count = env->GetArrayLength(arr);
        for (jsize i = 0; i < count; ++i) {
            auto element = reinterpret_cast<jstring>(env->GetObjectArrayElement(arr, i));
            fn(jstring_to_std_string(env, element));
            env->DeleteLocalRef(element);
        }
    }

    jstring new_string(JNIEnv *env, const std::string &value) {
        return env->NewStringUTF(value.c_str());
    }

    struct JniLookupIds {
        jclass transform_group_cls = nullptr;
        jmethodID transform_group_ctor = nullptr;
        jclass glossary_entry_cls = nullptr;
        jmethodID glossary_entry_ctor = nullptr;
        jclass frequency_cls = nullptr;
        jmethodID frequency_ctor = nullptr;
        jclass frequency_entry_cls = nullptr;
        jmethodID frequency_entry_ctor = nullptr;
        jclass pitch_entry_cls = nullptr;
        jmethodID pitch_entry_ctor = nullptr;
        jclass term_result_cls = nullptr;
        jmethodID term_result_ctor = nullptr;
        jclass lookup_result_cls = nullptr;
        jmethodID lookup_result_ctor = nullptr;
        jclass dictionary_style_cls = nullptr;
        jmethodID dictionary_style_ctor = nullptr;
    };

    const JniLookupIds &jni_ids(JNIEnv *env) {
        static std::once_flag once;
        static JniLookupIds ids;
        std::call_once(once, [&] {
            auto load_class = [&](const char *name) -> jclass {
                jclass local = env->FindClass(name);
                if (!local) return nullptr;
                jclass global = static_cast<jclass>(env->NewGlobalRef(local));
                env->DeleteLocalRef(local);
                return global;
            };
            ids.transform_group_cls = load_class("chimahon/TransformGroup");
            ids.transform_group_ctor = env->GetMethodID(ids.transform_group_cls, "<init>",
                                                        "(Ljava/lang/String;Ljava/lang/String;)V");
            ids.glossary_entry_cls = load_class("chimahon/GlossaryEntry");
            ids.glossary_entry_ctor = env->GetMethodID(
                    ids.glossary_entry_cls, "<init>",
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");
            ids.frequency_cls = load_class("chimahon/Frequency");
            ids.frequency_ctor = env->GetMethodID(ids.frequency_cls, "<init>",
                                                  "(ILjava/lang/String;)V");
            ids.frequency_entry_cls = load_class("chimahon/FrequencyEntry");
            ids.frequency_entry_ctor = env->GetMethodID(
                    ids.frequency_entry_cls, "<init>",
                    "(Ljava/lang/String;[Lchimahon/Frequency;)V");
            ids.pitch_entry_cls = load_class("chimahon/PitchEntry");
            ids.pitch_entry_ctor = env->GetMethodID(ids.pitch_entry_cls, "<init>",
                                                    "(Ljava/lang/String;[I)V");
            ids.term_result_cls = load_class("chimahon/TermResult");
            ids.term_result_ctor = env->GetMethodID(
                    ids.term_result_cls, "<init>",
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;[Lchimahon/GlossaryEntry;[Lchimahon/FrequencyEntry;[Lchimahon/PitchEntry;)V");
            ids.lookup_result_cls = load_class("chimahon/LookupResult");
            ids.lookup_result_ctor = env->GetMethodID(
                    ids.lookup_result_cls, "<init>",
                    "(Ljava/lang/String;Ljava/lang/String;[Lchimahon/TransformGroup;Lchimahon/TermResult;I)V");
            ids.dictionary_style_cls = load_class("chimahon/DictionaryStyle");
            ids.dictionary_style_ctor = env->GetMethodID(
                    ids.dictionary_style_cls, "<init>",
                    "(Ljava/lang/String;Ljava/lang/String;)V");
        });
        return ids;
    }

    jobject new_import_result(JNIEnv *env, bool success, const std::string &title,
                              jlong term_count, jlong meta_count, jlong freq_count,
                              jlong pitch_count, jlong kanji_count, jlong media_count) {
        jclass cls = env->FindClass("chimahon/ImportResult");
        jmethodID ctor = env->GetMethodID(cls, "<init>", "(ZLjava/lang/String;JJJJJJ)V");
        jstring jtitle = new_string(env, title);
        jobject out = env->NewObject(cls, ctor, static_cast<jboolean>(success), jtitle,
                                     term_count, meta_count, freq_count, pitch_count, kanji_count, media_count);
        env->DeleteLocalRef(jtitle);
        env->DeleteLocalRef(cls);
        return out;
    }

    jobject new_transform_group(JNIEnv *env, const JniLookupIds &ids, const TransformGroup &tg) {
        jstring name = new_string(env, tg.name);
        jstring desc = new_string(env, tg.description);
        jobject out = env->NewObject(ids.transform_group_cls, ids.transform_group_ctor, name, desc);
        env->DeleteLocalRef(name);
        env->DeleteLocalRef(desc);
        return out;
    }

    jobjectArray
    new_process_array(JNIEnv *env, const JniLookupIds &ids, const std::vector<TransformGroup> &trace) {
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(trace.size()), ids.transform_group_cls, nullptr);
        for (size_t i = 0; i < trace.size(); ++i) {
            jobject item = new_transform_group(env, ids, trace[i]);
            env->SetObjectArrayElement(array, static_cast<jsize>(i), item);
            env->DeleteLocalRef(item);
        }
        return array;
    }

    jobject new_glossary_entry(JNIEnv *env, const JniLookupIds &ids, const GlossaryEntry &entry) {
        jstring dict_name = new_string(env, entry.dict_name);
        jstring glossary = new_string(env, entry.glossary);
        jstring definition_tags = new_string(env, entry.definition_tags);
        jstring term_tags = new_string(env, entry.term_tags);
        jobject out = env->NewObject(ids.glossary_entry_cls, ids.glossary_entry_ctor, dict_name, glossary, definition_tags, term_tags);
        env->DeleteLocalRef(dict_name);
        env->DeleteLocalRef(glossary);
        env->DeleteLocalRef(definition_tags);
        env->DeleteLocalRef(term_tags);
        return out;
    }

    jobjectArray new_glossary_entry_array(JNIEnv *env, const JniLookupIds &ids, const std::vector<GlossaryEntry> &entries) {
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(entries.size()), ids.glossary_entry_cls, nullptr);
        for (size_t i = 0; i < entries.size(); ++i) {
            jobject item = new_glossary_entry(env, ids, entries[i]);
            env->SetObjectArrayElement(array, static_cast<jsize>(i), item);
            env->DeleteLocalRef(item);
        }
        return array;
    }

    jobject new_frequency(JNIEnv *env, const JniLookupIds &ids, const Frequency &frequency) {
        jstring display_value = new_string(env, frequency.display_value);
        jobject out = env->NewObject(ids.frequency_cls, ids.frequency_ctor, static_cast<jint>(frequency.value), display_value);
        env->DeleteLocalRef(display_value);
        return out;
    }

    jobjectArray new_frequency_array(JNIEnv *env, const JniLookupIds &ids, const std::vector<Frequency> &frequencies) {
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(frequencies.size()), ids.frequency_cls,
                                                 nullptr);
        for (size_t i = 0; i < frequencies.size(); ++i) {
            jobject item = new_frequency(env, ids, frequencies[i]);
            env->SetObjectArrayElement(array, static_cast<jsize>(i), item);
            env->DeleteLocalRef(item);
        }
        return array;
    }

    jobject new_frequency_entry(JNIEnv *env, const JniLookupIds &ids, const FrequencyEntry &entry) {
        jstring dict_name = new_string(env, entry.dict_name);
        jobjectArray frequencies = new_frequency_array(env, ids, entry.frequencies);
        jobject out = env->NewObject(ids.frequency_entry_cls, ids.frequency_entry_ctor, dict_name, frequencies);
        env->DeleteLocalRef(dict_name);
        env->DeleteLocalRef(frequencies);
        return out;
    }

    jobjectArray
    new_frequency_entry_array(JNIEnv *env, const JniLookupIds &ids, const std::vector<FrequencyEntry> &entries) {
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(entries.size()), ids.frequency_entry_cls, nullptr);
        for (size_t i = 0; i < entries.size(); ++i) {
            jobject item = new_frequency_entry(env, ids, entries[i]);
            env->SetObjectArrayElement(array, static_cast<jsize>(i), item);
            env->DeleteLocalRef(item);
        }
        return array;
    }

    jobject new_pitch_entry(JNIEnv *env, const JniLookupIds &ids, const PitchEntry &entry) {
        jstring dict_name = new_string(env, entry.dict_name);
        const jsize n = static_cast<jsize>(entry.pitches.size());
        jintArray positions = env->NewIntArray(n);
        if (n > 0) {
            if (n <= 16) {
                jint stack_pos[16];
                for (jsize i = 0; i < n; ++i) stack_pos[i] = static_cast<jint>(entry.pitches[i].position);
                env->SetIntArrayRegion(positions, 0, n, stack_pos);
            } else {
                std::vector<jint> pos;
                pos.reserve(entry.pitches.size());
                for (const auto &pitch : entry.pitches) {
                    pos.push_back(static_cast<jint>(pitch.position));
                }
                env->SetIntArrayRegion(positions, 0, n, pos.data());
            }
        }
        jobject out = env->NewObject(ids.pitch_entry_cls, ids.pitch_entry_ctor, dict_name, positions);
        env->DeleteLocalRef(dict_name);
        env->DeleteLocalRef(positions);
        return out;
    }

    jobjectArray new_pitch_entry_array(JNIEnv *env, const JniLookupIds &ids, const std::vector<PitchEntry> &entries) {
        jsize count = 0;
        for (const auto &entry : entries) {
            if (!entry.pitches.empty()) {
                ++count;
            }
        }
        jobjectArray array = env->NewObjectArray(count, ids.pitch_entry_cls, nullptr);
        jsize index = 0;
        for (const auto &entry : entries) {
            if (entry.pitches.empty()) continue;
            jobject item = new_pitch_entry(env, ids, entry);
            env->SetObjectArrayElement(array, index++, item);
            env->DeleteLocalRef(item);
        }
        return array;
    }

    jobject new_term_result(JNIEnv *env, const JniLookupIds &ids, const TermResult &term) {
        jstring expression = new_string(env, term.expression);
        jstring reading = new_string(env, term.reading);
        jstring rules = new_string(env, term.rules);
        jobjectArray glossaries = new_glossary_entry_array(env, ids, term.glossaries);
        jobjectArray frequencies = new_frequency_entry_array(env, ids, term.frequencies);
        jobjectArray pitches = new_pitch_entry_array(env, ids, term.pitches);
        jobject out = env->NewObject(ids.term_result_cls, ids.term_result_ctor, expression, reading, rules, glossaries, frequencies,
                                     pitches);
        env->DeleteLocalRef(expression);
        env->DeleteLocalRef(reading);
        env->DeleteLocalRef(rules);
        env->DeleteLocalRef(glossaries);
        env->DeleteLocalRef(frequencies);
        env->DeleteLocalRef(pitches);
        return out;
    }

    jobject new_lookup_result(JNIEnv *env, const JniLookupIds &ids, const LookupResult &result) {
        jstring matched = new_string(env, result.matched);
        jstring deinflected = new_string(env, result.deinflected);
        jobjectArray process = new_process_array(env, ids, result.trace);
        jobject term = new_term_result(env, ids, result.term);
        jobject out = env->NewObject(ids.lookup_result_cls, ids.lookup_result_ctor, matched, deinflected, process, term,
                                     static_cast<jint>(result.preprocessor_steps));
        env->DeleteLocalRef(matched);
        env->DeleteLocalRef(deinflected);
        env->DeleteLocalRef(process);
        env->DeleteLocalRef(term);
        return out;
    }

    jobjectArray new_lookup_result_array(JNIEnv *env, const std::vector<LookupResult> &results) {
        const auto &ids = jni_ids(env);
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(results.size()), ids.lookup_result_cls, nullptr);
        for (size_t i = 0; i < results.size(); ++i) {
            jobject item = new_lookup_result(env, ids, results[i]);
            env->SetObjectArrayElement(array, static_cast<jsize>(i), item);
            env->DeleteLocalRef(item);
        }
        return array;
    }

    jobject new_dictionary_style(JNIEnv *env, const JniLookupIds &ids, const DictionaryStyle &style) {
        jstring dict_name = new_string(env, style.dict_name);
        jstring styles = new_string(env, style.styles);
        jobject out = env->NewObject(ids.dictionary_style_cls, ids.dictionary_style_ctor, dict_name, styles);
        env->DeleteLocalRef(dict_name);
        env->DeleteLocalRef(styles);
        return out;
    }

    jobjectArray
    new_dictionary_style_array(JNIEnv *env, const std::vector<DictionaryStyle> &styles) {
        const auto &ids = jni_ids(env);
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(styles.size()), ids.dictionary_style_cls, nullptr);
        for (size_t i = 0; i < styles.size(); ++i) {
            jobject entry = new_dictionary_style(env, ids, styles[i]);
            env->SetObjectArrayElement(array, static_cast<jsize>(i), entry);
            env->DeleteLocalRef(entry);
        }
        return array;
    }

    // Import thread arguments
    struct ImportArgs {
        std::string zip_path;
        std::string output_dir;
        ImportResult result;
    };

    // Thread function for import with large stack
    void* import_thread_func(void* arg) {
        ImportArgs* args = static_cast<ImportArgs*>(arg);
        args->result = dictionary_importer::import(args->zip_path, args->output_dir, true);
        return nullptr;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_chimahon_HoshiDicts_createLookupObject(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new LookupObject());
}

extern "C" JNIEXPORT void JNICALL
Java_chimahon_HoshiDicts_destroyLookupObject(JNIEnv *, jobject, jlong session) {
    delete as_object(session);
}

extern "C" JNIEXPORT void JNICALL
Java_chimahon_HoshiDicts_rebuildQuery(JNIEnv *env, jobject, jlong session,
                                      jobjectArray term_paths, jobjectArray freq_paths,
                                      jobjectArray pitch_paths, jobjectArray kanji_paths) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return;
    obj->query = DictionaryQuery{};
    for_each_string(env, term_paths,
                    [&](const std::string &path) { obj->query.add_term_dict(path); });
    for_each_string(env, freq_paths,
                    [&](const std::string &path) { obj->query.add_freq_dict(path); });
    for_each_string(env, pitch_paths,
                    [&](const std::string &path) { obj->query.add_pitch_dict(path); });
    for_each_string(env, kanji_paths,
                    [&](const std::string &path) { obj->query.add_kanji_dict(path); });
    obj->lookup = std::make_unique<Lookup>(obj->query, obj->deinflector);
}

extern "C" JNIEXPORT jobject JNICALL
Java_chimahon_HoshiDicts_queryKanji(JNIEnv *env, jobject, jlong session, jstring character) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return nullptr;
    auto text_str = jstring_to_std_string(env, character);
    auto result = obj->query.query_kanji(text_str);

    jclass entryCls = env->FindClass("chimahon/KanjiEntry");
    jmethodID entryCtor = env->GetMethodID(entryCls, "<init>",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;Ljava/util/Map;)V");
    jclass mapCls = env->FindClass("java/util/HashMap");
    jmethodID mapCtor = env->GetMethodID(mapCls, "<init>", "()V");
    jmethodID mapPut = env->GetMethodID(mapCls, "put",
        "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
    jclass strCls = env->FindClass("java/lang/String");

    jobjectArray entryArray = env->NewObjectArray(
        static_cast<jsize>(result.entries.size()), entryCls, nullptr);

    for (size_t i = 0; i < result.entries.size(); ++i) {
        const auto& e = result.entries[i];

        jobject dictName = new_string(env, e.dict_name);
        jobject onyomi = new_string(env, e.onyomi);
        jobject kunyomi = new_string(env, e.kunyomi);
        jobject tags = new_string(env, e.tags);

        jobjectArray defs = env->NewObjectArray(
            static_cast<jsize>(e.definitions.size()), strCls, nullptr);
        for (size_t j = 0; j < e.definitions.size(); ++j) {
            jobject def = new_string(env, e.definitions[j]);
            env->SetObjectArrayElement(defs, static_cast<jsize>(j), def);
            env->DeleteLocalRef(def);
        }

        jobject stats = env->NewObject(mapCls, mapCtor);
        for (const auto& [k, v] : e.stats) {
            jobject key = new_string(env, k);
            jobject val = new_string(env, v);
            env->CallObjectMethod(stats, mapPut, key, val);
            env->DeleteLocalRef(key);
            env->DeleteLocalRef(val);
        }

        jobject entry = env->NewObject(entryCls, entryCtor, dictName, onyomi, kunyomi, tags, defs, stats);
        env->SetObjectArrayElement(entryArray, static_cast<jsize>(i), entry);

        env->DeleteLocalRef(dictName);
        env->DeleteLocalRef(onyomi);
        env->DeleteLocalRef(kunyomi);
        env->DeleteLocalRef(tags);
        env->DeleteLocalRef(defs);
        env->DeleteLocalRef(stats);
        env->DeleteLocalRef(entry);
    }

    jclass resultCls = env->FindClass("chimahon/KanjiResult");
    jmethodID resultCtor = env->GetMethodID(resultCls, "<init>",
        "(Ljava/lang/String;[Lchimahon/KanjiEntry;)V");
    jobject character_jstr = new_string(env, result.character);
    jobject out = env->NewObject(resultCls, resultCtor, character_jstr, entryArray);
    env->DeleteLocalRef(character_jstr);
    env->DeleteLocalRef(entryArray);
    env->DeleteLocalRef(entryCls);
    env->DeleteLocalRef(mapCls);
    env->DeleteLocalRef(strCls);
    env->DeleteLocalRef(resultCls);
    return out;
}

extern "C" JNIEXPORT jobject JNICALL
Java_chimahon_HoshiDicts_importDictionary(JNIEnv *env, jobject, jstring zip_path,
                                          jstring output_dir) {
    ImportArgs args;
    args.zip_path = jstring_to_std_string(env, zip_path);
    args.output_dir = jstring_to_std_string(env, output_dir);

    // Create thread with 16 MB stack to handle radix sort's large stack allocations
    pthread_t thread;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 16 * 1024 * 1024);  // 16 MB stack

    int rc = pthread_create(&thread, &attr, import_thread_func, &args);
    pthread_attr_destroy(&attr);

    if (rc == 0) {
        pthread_join(thread, nullptr);
    } else {
        // Fallback: run on current thread (risky, but better than silent failure)
        args.result = dictionary_importer::import(args.zip_path, args.output_dir, true);
    }

    const auto &counts = args.result.summary.counts;
    jlong freq_count = 0;
    jlong pitch_count = 0;
    jlong meta_count = 0;
    for (const auto &[mode, count] : counts.termMeta) {
        meta_count += static_cast<jlong>(count);
        if (mode == "freq") {
            freq_count += static_cast<jlong>(count);
        } else if (mode == "pitch") {
            pitch_count += static_cast<jlong>(count);
        }
    }
    std::string title_or_error = args.result.title;
    if (!args.result.success && !args.result.error.empty()) {
        title_or_error = args.result.error;
    }
    return new_import_result(env, args.result.success, title_or_error,
                             static_cast<jlong>(counts.terms.total),
                             meta_count,
                             freq_count,
                             pitch_count,
                             static_cast<jlong>(counts.kanji.total),
                             static_cast<jlong>(counts.media.total));
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_chimahon_HoshiDicts_lookup(JNIEnv *env, jobject, jlong session, jstring text,
                                jint max_results, jint scan_length) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return nullptr;
    auto text_str = jstring_to_std_string(env, text);
    auto result = obj->lookup->lookup(text_str, static_cast<int>(max_results),
                                      static_cast<size_t>(scan_length));
    std::lock_guard<std::mutex> lock(obj->last_mutex);
    obj->last_results = std::move(result);
    return new_lookup_result_array(env, obj->last_results);
}

// DICT_PROFILE: separate entry point keeps the ordinary lookup path unchanged.
extern "C" JNIEXPORT jobjectArray JNICALL
Java_chimahon_HoshiDicts_lookupProfiled(JNIEnv *env, jobject, jlong session, jstring text,
                                      jint max_results, jint scan_length, jlong request_id) {
    dict_profile::Context context(request_id);
    dict_profile::Scope total("native.total");
    LookupObject *obj = valid_object(env, session);
    if (!obj) return nullptr;
    auto text_str = dict_profile::measure("jni.input", [&] { return jstring_to_std_string(env, text); });
    auto result = obj->lookup->lookup(text_str, static_cast<int>(max_results), static_cast<size_t>(scan_length));
    std::lock_guard<std::mutex> lock(obj->last_mutex);
    obj->last_results = std::move(result);
    return dict_profile::measure("jni.results", [&] { return new_lookup_result_array(env, obj->last_results); });
}

extern "C" JNIEXPORT jint JNICALL
Java_chimahon_HoshiDicts_matchLength(JNIEnv *env, jobject, jlong session, jstring text,
                                     jint scan_length) {
    LookupObject *obj = valid_object(env, session);
    if (!obj || scan_length <= 0) return 0;
    auto text_str = jstring_to_std_string(env, text);
    return static_cast<jint>(obj->lookup->match_length(text_str, static_cast<size_t>(scan_length)));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_chimahon_HoshiDicts_hasTerm(JNIEnv *env, jobject, jlong session, jstring text) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return JNI_FALSE;
    auto text_str = jstring_to_std_string(env, text);
    return obj->query.has_match(text_str) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_chimahon_HoshiDicts_query(JNIEnv *env, jobject, jlong session, jstring text) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return nullptr;
    auto text_str = jstring_to_std_string(env, text);
    auto results = obj->query.query(text_str);
    const auto &ids = jni_ids(env);
    jobjectArray array = env->NewObjectArray(static_cast<jsize>(results.size()), ids.term_result_cls, nullptr);
    for (size_t i = 0; i < results.size(); ++i) {
        jobject item = new_term_result(env, ids, results[i]);
        env->SetObjectArrayElement(array, static_cast<jsize>(i), item);
        env->DeleteLocalRef(item);
    }
    return array;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_chimahon_HoshiDicts_getStyles(JNIEnv *env, jobject, jlong session) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return nullptr;
    auto styles = obj->query.get_styles();
    return new_dictionary_style_array(env, styles);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_chimahon_HoshiDicts_getMediaFile(JNIEnv *env, jobject, jlong session,
                                      jstring dict_name, jstring media_path) {
    LookupObject *obj = valid_object(env, session);
    if (!obj) return nullptr;
    auto dict_name_str = jstring_to_std_string(env, dict_name);
    auto media_path_str = jstring_to_std_string(env, media_path);
    auto data = obj->query.get_media_file(dict_name_str, media_path_str);
    if (data.empty()) {
        return nullptr;
    }

    jbyteArray result = env->NewByteArray(static_cast<jsize>(data.size()));
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(data.size()),
                            reinterpret_cast<const jbyte *>(data.data()));
    return result;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_chimahon_HoshiDicts_probeEntryTypes(JNIEnv *env, jobject, jstring dict_path) {
    auto dir = jstring_to_std_string(env, dict_path);
    std::string phfPath = dir + "/phf.table";
    std::string hashPath = dir + "/hash.table";
    std::string blobsPath = dir + "/blobs.bin";

    auto make_result = [&](uint64_t termCount, uint64_t freqCount, uint64_t pitchCount, uint64_t kanjiCount) {
        jlongArray result = env->NewLongArray(4);
        jlong counts[4] = {
            static_cast<jlong>(termCount),
            static_cast<jlong>(freqCount),
            static_cast<jlong>(pitchCount),
            static_cast<jlong>(kanjiCount),
        };
        env->SetLongArrayRegion(result, 0, 4, counts);
        return result;
    };

    FILE* blobsFile = fopen(blobsPath.c_str(), "rb");
    if (!blobsFile) return make_result(0, 0, 0, 0);

    fseek(blobsFile, 0, SEEK_END);
    long rawBlobsSize = ftell(blobsFile);
    if (rawBlobsSize <= 0) {
        fclose(blobsFile);
        return make_result(0, 0, 0, 0);
    }
    size_t blobsSize = static_cast<size_t>(rawBlobsSize);
    fseek(blobsFile, 0, SEEK_SET);
    std::vector<uint8_t> blobs(blobsSize);
    if (fread(blobs.data(), 1, blobsSize, blobsFile) != blobsSize) {
        fclose(blobsFile);
        return make_result(0, 0, 0, 0);
    }
    fclose(blobsFile);

    uint64_t termCount = 0, freqCount = 0, pitchCount = 0, kanjiCount = 0;
    auto count_entry = [&](uint64_t entryOffset) {
        if (entryOffset + 1 > blobsSize) return;
        uint8_t type = blobs[entryOffset];
        if (type == 0) {
            termCount++;
        } else if (type == 1 || type == 3) {
            size_t pos = entryOffset + 1;
            if (pos + 2 > blobsSize) return;
            uint16_t exprLen;
            std::memcpy(&exprLen, blobs.data() + pos, sizeof(exprLen));
            pos += 2 + exprLen;
            if (pos + 1 > blobsSize) return;
            uint8_t modeLen = blobs[pos++];
            if (pos + static_cast<size_t>(modeLen) > blobsSize) return;
            std::string_view mode(reinterpret_cast<const char*>(blobs.data() + pos), modeLen);
            if (mode == "freq") {
                freqCount++;
            } else if (mode == "pitch") {
                pitchCount++;
            }
        } else if (type == 2) {
            kanjiCount++;
        }
    };

    auto count_list = [&](uint64_t blobOffset) {
        if (blobOffset + sizeof(uint32_t) > blobsSize) return;
        uint32_t entryCount;
        std::memcpy(&entryCount, blobs.data() + blobOffset, sizeof(entryCount));
        size_t idx = blobOffset + sizeof(entryCount);
        for (uint32_t j = 0; j < entryCount; j++) {
            if (idx + sizeof(uint64_t) > blobsSize) break;
            uint64_t entryOffset;
            std::memcpy(&entryOffset, blobs.data() + idx, sizeof(entryOffset));
            idx += sizeof(entryOffset);
            count_entry(entryOffset);
        }
    };

    if (FILE* phfFile = fopen(phfPath.c_str(), "rb")) {
        constexpr uint64_t kPartitionSize = 4096;
        constexpr uint64_t kPilotsSize = 256 * sizeof(uint16_t);
        constexpr uint64_t kSlotsPerPartition = (kPartitionSize - kPilotsSize) / sizeof(PhfSlot);
        constexpr uint64_t kBlockSize = 8 * sizeof(uint32_t);
        constexpr uint32_t kOccupiedBit = 1U << 30;
        constexpr uint32_t kSingleBit = 1U << 31;

        fseek(phfFile, 0, SEEK_END);
        long rawPhfSize = ftell(phfFile);
        fseek(phfFile, 0, SEEK_SET);
        uint64_t header[2] = {0, 0};
        if (rawPhfSize >= 16 && fread(header, sizeof(uint64_t), 2, phfFile) == 2) {
            uint64_t numPartitions = header[0];
            uint64_t numBlocks = header[1];
            uint64_t partOffset = ((16 + numBlocks * kBlockSize + kPartitionSize - 1) / kPartitionSize) * kPartitionSize;
            if (static_cast<uint64_t>(rawPhfSize) == partOffset + numPartitions * kPartitionSize &&
                fseek(phfFile, static_cast<long>(partOffset), SEEK_SET) == 0) {
                std::vector<uint8_t> part(kPartitionSize);
                for (uint64_t p = 0; p < numPartitions; p++) {
                    if (fread(part.data(), 1, kPartitionSize, phfFile) != kPartitionSize) break;
                    const auto* slots = reinterpret_cast<const PhfSlot*>(part.data() + kPilotsSize);
                    for (uint64_t s = 0; s < kSlotsPerPartition; s++) {
                        if ((slots[s].tag & kOccupiedBit) == 0) continue;
                        if ((slots[s].tag & kSingleBit) != 0) {
                            count_entry(slots[s].offset);
                        } else {
                            count_list(slots[s].offset);
                        }
                    }
                }
            }
        }
        fclose(phfFile);
        return make_result(termCount, freqCount, pitchCount, kanjiCount);
    }

    FILE* hashFile = fopen(hashPath.c_str(), "rb");
    if (!hashFile) return make_result(0, 0, 0, 0);

    uint32_t capacity;
    if (fread(&capacity, sizeof(capacity), 1, hashFile) != 1) {
        fclose(hashFile);
        return make_result(0, 0, 0, 0);
    }

    std::vector<LegacySlot> slots(capacity);
    if (fread(slots.data(), sizeof(LegacySlot), capacity, hashFile) != capacity) {
        fclose(hashFile);
        return make_result(0, 0, 0, 0);
    }
    fclose(hashFile);

    for (uint32_t i = 0; i < capacity; i++) {
        if (slots[i].hash == 0) continue;
        count_list(slots[i].offset);
    }

    return make_result(termCount, freqCount, pitchCount, kanjiCount);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_chimahon_HoshiDicts_cards(JNIEnv *env, jobject, jlong session, jboolean group_terms) {
    try {
        LookupObject *obj = valid_object(env, session);
        if (!obj) return nullptr;
        std::lock_guard<std::mutex> lock(obj->last_mutex);
        const auto &results = obj->last_results;

        struct Group {
            std::string name;
            struct Gloss { std::string glossary, def_tags, term_tags; };
            std::vector<Gloss> glosses;
            std::set<std::pair<std::string, std::string>> seen;
        };
        struct Card {
            std::string expression, reading, matched, deinflected, term_tags, rules;
            std::vector<std::pair<std::string, std::string>> process;
            std::set<std::pair<std::string, std::string>> process_seen;
            std::vector<Group> groups;
            std::vector<FrequencyEntry> frequencies;
            std::vector<PitchEntry> pitches;
        };

        std::vector<Card> cards;
        for (const auto &result : results) {
            const auto &term = result.term;
            const bool merge = group_terms && !cards.empty() &&
                               cards.back().expression == term.expression &&
                               cards.back().reading == term.reading;
            if (!merge) {
                Card fresh;
                fresh.expression = term.expression;
                fresh.reading = term.reading;
                fresh.matched = result.matched;
                fresh.deinflected = result.deinflected;
                fresh.rules = term.rules;
                fresh.term_tags = term.glossaries.empty() ? std::string() : term.glossaries.front().term_tags;
                cards.push_back(std::move(fresh));
            }
            Card &card = cards.back();
            if (card.term_tags.empty() && !term.glossaries.empty()) card.term_tags = term.glossaries.front().term_tags;
            if (card.rules.empty()) card.rules = term.rules;
            if (card.matched.empty()) card.matched = result.matched;
            if (card.deinflected.empty()) card.deinflected = result.deinflected;
            for (const auto &step : result.trace)
                if (card.process_seen.insert({step.name, step.description}).second)
                    card.process.push_back({step.name, step.description});
            for (const auto &entry : term.glossaries) {
                Group *group = nullptr;
                for (auto &candidate : card.groups)
                    if (candidate.name == entry.dict_name) { group = &candidate; break; }
                if (!group) {
                    card.groups.push_back(Group{entry.dict_name, {}, {}});
                    group = &card.groups.back();
                }
                if (group->seen.insert({entry.glossary, entry.definition_tags}).second)
                    group->glosses.push_back({entry.glossary, entry.definition_tags, entry.term_tags});
            }
            for (const auto &entry : term.frequencies) {
                FrequencyEntry *existing = nullptr;
                for (auto &candidate : card.frequencies)
                    if (candidate.dict_name == entry.dict_name) { existing = &candidate; break; }
                if (existing)
                    existing->frequencies.insert(existing->frequencies.end(),
                                                 entry.frequencies.begin(), entry.frequencies.end());
                else
                    card.frequencies.push_back(entry);
            }
            for (const auto &entry : term.pitches) {
                if (entry.pitches.empty()) continue;
                bool replaced = false;
                for (auto &candidate : card.pitches)
                    if (candidate.dict_name == entry.dict_name) { candidate = entry; replaced = true; break; }
                if (!replaced) card.pitches.push_back(entry);
            }
        }

        std::vector<uint32_t> records;
        std::string pool;
        auto str = [&](const std::string &value) {
            records.push_back(static_cast<uint32_t>(pool.size()));
            records.push_back(static_cast<uint32_t>(value.size()));
            pool += value;
        };
        for (const auto &card : cards) {
            str(card.expression); str(card.reading); str(card.matched); str(card.deinflected);
            str(card.term_tags); str(card.rules);
            records.push_back(static_cast<uint32_t>(card.process.size()));
            for (const auto &step : card.process) { str(step.first); str(step.second); }
            records.push_back(static_cast<uint32_t>(card.groups.size()));
            for (const auto &group : card.groups) {
                str(group.name);
                records.push_back(static_cast<uint32_t>(group.glosses.size()));
                for (const auto &gloss : group.glosses) { str(gloss.glossary); str(gloss.def_tags); str(gloss.term_tags); }
            }
            records.push_back(static_cast<uint32_t>(card.frequencies.size()));
            for (const auto &entry : card.frequencies) {
                str(entry.dict_name);
                records.push_back(static_cast<uint32_t>(entry.frequencies.size()));
                for (const auto &value : entry.frequencies) {
                    records.push_back(static_cast<uint32_t>(value.value));
                    str(value.display_value);
                }
            }
            records.push_back(static_cast<uint32_t>(card.pitches.size()));
            for (const auto &entry : card.pitches) {
                str(entry.dict_name);
                records.push_back(static_cast<uint32_t>(entry.pitches.size()));
                for (const auto &pitch : entry.pitches) records.push_back(static_cast<uint32_t>(pitch.position));
            }
        }

        const size_t header = 12;
        const size_t total = header + pool.size() + records.size() * 4;
        std::vector<uint8_t> out(total);
        uint32_t values[3] = {0x47525031u, static_cast<uint32_t>(cards.size()),
                              static_cast<uint32_t>(pool.size())};
        std::memcpy(out.data(), values, header);
        std::memcpy(out.data() + header, pool.data(), pool.size());
        std::memcpy(out.data() + header + pool.size(), records.data(), records.size() * 4);
        auto array = env->NewByteArray(static_cast<jsize>(total));
        if (array) env->SetByteArrayRegion(array, 0, static_cast<jsize>(total),
                                           reinterpret_cast<const jbyte *>(out.data()));
        return array;
    } catch (const std::exception &e) {
        failure(env, e.what());
    }
    return nullptr;
}
