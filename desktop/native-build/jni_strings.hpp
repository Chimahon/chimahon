#pragma once

#include <jni.h>

#include <cstdint>
#include <string>

/*
 * JNI strings are Modified UTF-8, which stores supplementary characters (rare kanji, emoji) as two
 * three-byte surrogates. ART also accepts and returns standard UTF-8, other JVMs do not.
 */
namespace jni_strings {
    inline jstring new_string(JNIEnv *env, const std::string &utf8) {
        std::string modified;
        modified.reserve(utf8.size());
        for (size_t i = 0; i < utf8.size(); ++i) {
            const auto byte = [&](size_t offset) { return static_cast<uint8_t>(utf8[i + offset]); };
            if ((byte(0) & 0xf8) != 0xf0 || i + 3 >= utf8.size()) {
                modified += utf8[i];
                continue;
            }
            const uint32_t code_point = (byte(0) & 0x07) << 18 | (byte(1) & 0x3f) << 12 |
                                        (byte(2) & 0x3f) << 6 | (byte(3) & 0x3f);
            const uint32_t offset = code_point - 0x10000;
            for (const uint32_t unit : {0xd800 + (offset >> 10), 0xdc00 + (offset & 0x3ff)}) {
                modified += static_cast<char>(0xe0 | unit >> 12);
                modified += static_cast<char>(0x80 | (unit >> 6 & 0x3f));
                modified += static_cast<char>(0x80 | (unit & 0x3f));
            }
            i += 3;
        }
        return env->NewStringUTF(modified.c_str());
    }

    inline std::string to_utf8(JNIEnv *env, jstring input) {
        const char *chars = env->GetStringUTFChars(input, nullptr);
        const std::string modified(chars);
        env->ReleaseStringUTFChars(input, chars);
        std::string utf8;
        utf8.reserve(modified.size());
        for (size_t i = 0; i < modified.size(); ++i) {
            const auto byte = [&](size_t offset) { return static_cast<uint8_t>(modified[i + offset]); };
            if (i + 5 >= modified.size() || byte(0) != 0xed || (byte(1) & 0xf0) != 0xa0 ||
                byte(3) != 0xed || (byte(4) & 0xf0) != 0xb0) {
                utf8 += modified[i];
                continue;
            }
            const uint32_t code_point = 0x10000 + ((byte(1) & 0x0f) << 16 | (byte(2) & 0x3f) << 10 |
                                                   (byte(4) & 0x0f) << 6 | (byte(5) & 0x3f));
            utf8 += static_cast<char>(0xf0 | code_point >> 18);
            utf8 += static_cast<char>(0x80 | (code_point >> 12 & 0x3f));
            utf8 += static_cast<char>(0x80 | (code_point >> 6 & 0x3f));
            utf8 += static_cast<char>(0x80 | (code_point & 0x3f));
            i += 5;
        }
        return utf8;
    }
}
