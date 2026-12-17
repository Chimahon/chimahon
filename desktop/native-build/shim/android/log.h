#pragma once
// Desktop shim for <android/log.h>: __android_log_print goes to stderr.
// Only the Android log priorities used by the upstream sources are provided.
#include <stdarg.h>
#include <stdio.h>

#ifdef __cplusplus
extern "C" {
#endif

enum {
    ANDROID_LOG_UNKNOWN = 0,
    ANDROID_LOG_DEFAULT,
    ANDROID_LOG_VERBOSE,
    ANDROID_LOG_DEBUG,
    ANDROID_LOG_INFO,
    ANDROID_LOG_WARN,
    ANDROID_LOG_ERROR,
    ANDROID_LOG_FATAL,
    ANDROID_LOG_SILENT
};

static inline int __chimahon_android_log_print(int priority, const char *tag, const char *fmt, va_list args) {
    (void)priority;
    fprintf(stderr, "[%s] ", tag ? tag : "?");
    int n = vfprintf(stderr, fmt, args);
    fputc('\n', stderr);
    fflush(stderr);
    return n;
}

static inline int __android_log_print(int priority, const char *tag, const char *fmt, ...) {
    va_list args;
    va_start(args, fmt);
    int n = __chimahon_android_log_print(priority, tag, fmt, args);
    va_end(args);
    return n;
}

#ifdef __cplusplus
}
#endif
