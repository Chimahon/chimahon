// Lightweight OS-native WebView JNI bridge for Chimahon Desktop (~150 KB, zero bundled browser):
//   - Windows: Microsoft Edge WebView2 (pre-installed on Windows 10/11), loaded dynamically from
//     EmbeddedBrowserWebView.dll via CreateWebViewEnvironmentWithOptionsInternal (no WebView2Loader.dll needed).
//   - Linux:   WebKitGTK, see webview_gtk_jni.cpp.
//
// Supports both headless background WebViews (CloudflareInterceptor, JS extensions) and visible
// embedded WebViews (reparented onto an AWT Canvas HWND / X11 window via put_ParentWindow).

#include <jni.h>
#include "jni_strings.hpp"

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <functional>
#include <memory>
#include <mutex>
#include <queue>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#ifdef _WIN32

#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <objbase.h>
#include <shlwapi.h>
#include <WebView2.h>
#include <cstdio>

namespace {

// Exact WebView2 IIDs (avoids linking WebView2Loader.lib / MSVC-only guid libs under MinGW).
static constexpr IID kIID_ICoreWebView2Environment2 = {
    0x41f3632b, 0x5ef4, 0x404f, {0xad, 0x82, 0x2d, 0x60, 0x6c, 0x5a, 0x9a, 0x21}
};
static constexpr IID kIID_ICoreWebView2_2 = {
    0x9e8f0cf8, 0xe670, 0x4b5e, {0xb2, 0xbc, 0x73, 0xe0, 0x61, 0xe3, 0x18, 0x4c}
};
static constexpr IID kIID_ICoreWebView2Settings2 = {
    0xee9a0f68, 0xf46c, 0x4e32, {0xac, 0x23, 0xef, 0x8c, 0xac, 0x22, 0x4d, 0x2a}
};
static constexpr IID kIID_ICoreWebView2NavigationCompletedEventArgs2 = {
    0xfdf8b738, 0xee1e, 0x4db2, {0xa3, 0x29, 0x8d, 0x7d, 0x7b, 0x74, 0xd7, 0x92}
};

JavaVM *g_jvm = nullptr;
jclass g_bridgeClass = nullptr;
jmethodID g_onNavigationStarting = nullptr;
jmethodID g_onNavigationCompleted = nullptr;
jmethodID g_onTitleChanged = nullptr;
jmethodID g_onUrlChanged = nullptr;
jmethodID g_onHistoryChanged = nullptr;
jmethodID g_onWebResourceRequested = nullptr;
jmethodID g_onEvalResult = nullptr;
jmethodID g_onCookiesSnapshot = nullptr;

// Minimal COM callback template (zero WIL/WRL dependency, MinGW-safe).
template <typename Interface, typename Fn>
class ComCallback final : public Interface {
public:
    explicit ComCallback(Fn fn) : fn_(std::move(fn)) {}

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void **ppv) override {
        if (!ppv) return E_POINTER;
        if (riid == IID_IUnknown) {
            *ppv = static_cast<IUnknown *>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }

    ULONG STDMETHODCALLTYPE AddRef() override { return ++refCount_; }

    ULONG STDMETHODCALLTYPE Release() override {
        const ULONG n = --refCount_;
        if (n == 0) delete this;
        return n;
    }

    template <typename... Args>
    HRESULT invokeImpl(Args... args) {
        return fn_(args...);
    }

private:
    std::atomic<ULONG> refCount_{1};
    Fn fn_;
};

// Concrete COM handler wrappers for each WebView2 callback interface.
#define DEFINE_WV2_HANDLER_2(Name, Iface, T1, T2, d1, d2, d3, b0, b1, b2, b3, b4, b5, b6, b7) \
    static constexpr IID kIID_##Name = { d1, d2, d3, { b0, b1, b2, b3, b4, b5, b6, b7 } };    \
    template <typename Fn>                                                                     \
    class Name final : public Iface {                                                          \
        std::atomic<ULONG> ref_{1};                                                            \
        Fn fn_;                                                                                \
    public:                                                                                    \
        explicit Name(Fn fn) : fn_(std::move(fn)) {}                                           \
        HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void **ppv) override {           \
            if (!ppv) return E_POINTER;                                                        \
            if (IsEqualIID(riid, IID_IUnknown) || IsEqualIID(riid, kIID_##Name)) {             \
                *ppv = static_cast<Iface *>(this); AddRef(); return S_OK;                      \
            }                                                                                  \
            *ppv = nullptr; return E_NOINTERFACE;                                              \
        }                                                                                      \
        ULONG STDMETHODCALLTYPE AddRef() override { return ++ref_; }                           \
        ULONG STDMETHODCALLTYPE Release() override { ULONG n = --ref_; if (!n) delete this; return n; } \
        HRESULT STDMETHODCALLTYPE Invoke(T1 a, T2 b) override { return fn_(a, b); }            \
    };                                                                                         \
    template <typename Fn>                                                                     \
    Iface *make##Name(Fn fn) { return new Name<Fn>(std::move(fn)); }

DEFINE_WV2_HANDLER_2(EnvCompletedHandler,
    ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler,
    HRESULT, ICoreWebView2Environment *,
    0x4e8a3389, 0xc9d8, 0x4bd2, 0xb6, 0xb5, 0x12, 0x4f, 0xee, 0x6c, 0xc1, 0x4d)

DEFINE_WV2_HANDLER_2(ControllerCompletedHandler,
    ICoreWebView2CreateCoreWebView2ControllerCompletedHandler,
    HRESULT, ICoreWebView2Controller *,
    0x6c4819f3, 0xc9b7, 0x4260, 0x81, 0x27, 0xc9, 0xf5, 0xbd, 0xe7, 0xf6, 0x8c)

DEFINE_WV2_HANDLER_2(NavStartingHandler,
    ICoreWebView2NavigationStartingEventHandler,
    ICoreWebView2 *, ICoreWebView2NavigationStartingEventArgs *,
    0x9adbe429, 0xf36d, 0x432b, 0x9d, 0xdc, 0xf8, 0x88, 0x1f, 0xbd, 0x76, 0xe3)

DEFINE_WV2_HANDLER_2(NavCompletedHandler,
    ICoreWebView2NavigationCompletedEventHandler,
    ICoreWebView2 *, ICoreWebView2NavigationCompletedEventArgs *,
    0xd33a35bf, 0x1c49, 0x4f98, 0x93, 0xab, 0x00, 0x6e, 0x05, 0x33, 0xfe, 0x1c)

DEFINE_WV2_HANDLER_2(SourceChangedHandler,
    ICoreWebView2SourceChangedEventHandler,
    ICoreWebView2 *, ICoreWebView2SourceChangedEventArgs *,
    0x3c067f9f, 0x5388, 0x4772, 0x8b, 0x48, 0x79, 0xf7, 0xef, 0x1a, 0xb3, 0x7c)

DEFINE_WV2_HANDLER_2(HistoryChangedHandler,
    ICoreWebView2HistoryChangedEventHandler,
    ICoreWebView2 *, IUnknown *,
    0xc79a420c, 0xefd9, 0x4058, 0x92, 0x95, 0x3e, 0x8b, 0x4b, 0xca, 0xb6, 0x45)

DEFINE_WV2_HANDLER_2(TitleChangedHandler,
    ICoreWebView2DocumentTitleChangedEventHandler,
    ICoreWebView2 *, IUnknown *,
    0xf5f2b923, 0x953e, 0x4042, 0x9f, 0x95, 0xf3, 0xa1, 0x18, 0xe1, 0xaf, 0xd4)

DEFINE_WV2_HANDLER_2(WebResourceRequestedHandler,
    ICoreWebView2WebResourceRequestedEventHandler,
    ICoreWebView2 *, ICoreWebView2WebResourceRequestedEventArgs *,
    0xab00b74c, 0x15f1, 0x4646, 0x80, 0xe8, 0xe7, 0x63, 0x41, 0xd2, 0x5d, 0x71)

DEFINE_WV2_HANDLER_2(NewWindowRequestedHandler,
    ICoreWebView2NewWindowRequestedEventHandler,
    ICoreWebView2 *, ICoreWebView2NewWindowRequestedEventArgs *,
    0xd4c185fe, 0xc81c, 0x4989, 0x97, 0xaf, 0x2d, 0x3f, 0xa7, 0xab, 0x56, 0x51)

DEFINE_WV2_HANDLER_2(ExecuteScriptCompletedHandler,
    ICoreWebView2ExecuteScriptCompletedHandler,
    HRESULT, LPCWSTR,
    0x49511172, 0xcc67, 0x4bca, 0x99, 0x23, 0x13, 0x71, 0x12, 0xf4, 0xc4, 0xcc)

DEFINE_WV2_HANDLER_2(GetCookiesCompletedHandler,
    ICoreWebView2GetCookiesCompletedHandler,
    HRESULT, ICoreWebView2CookieList *,
    0x5a4f5069, 0x5c15, 0x47c3, 0x86, 0x46, 0xf4, 0xde, 0x1c, 0x11, 0x66, 0x70)

DEFINE_WV2_HANDLER_2(WebResourceResponseReceivedHandler,
    ICoreWebView2WebResourceResponseReceivedEventHandler,
    ICoreWebView2 *, ICoreWebView2WebResourceResponseReceivedEventArgs *,
    0x7de9898a, 0x24f5, 0x40c3, 0xa2, 0xde, 0xd4, 0xf4, 0x58, 0xe6, 0x98, 0x28)

using CreateEnvInternalFn = HRESULT(STDAPICALLTYPE *)(
    bool checkRunningInstance,
    int runtimeType,
    PCWSTR userDataFolder,
    IUnknown *environmentOptions,
    ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler *handler);

std::wstring utf8ToWide(const std::string &s) {
    if (s.empty()) return {};
    int len = MultiByteToWideChar(CP_UTF8, 0, s.data(), static_cast<int>(s.size()), nullptr, 0);
    if (len <= 0) return {};
    std::wstring out(len, L'\0');
    MultiByteToWideChar(CP_UTF8, 0, s.data(), static_cast<int>(s.size()), out.data(), len);
    return out;
}

std::string wideToUtf8(const wchar_t *w) {
    if (!w || !*w) return {};
    int len = WideCharToMultiByte(CP_UTF8, 0, w, -1, nullptr, 0, nullptr, nullptr);
    if (len <= 1) return {};
    std::string out(len - 1, '\0');
    WideCharToMultiByte(CP_UTF8, 0, w, -1, out.data(), len - 1, nullptr, nullptr);
    return out;
}

std::wstring takeCoTaskString(LPWSTR p) {
    if (!p) return {};
    std::wstring s(p);
    CoTaskMemFree(p);
    return s;
}

std::wstring readRegistryString(HKEY root, const wchar_t *subKey, const wchar_t *valueName) {
    HKEY key = nullptr;
    if (RegOpenKeyExW(root, subKey, 0, KEY_READ, &key) != ERROR_SUCCESS) return {};
    DWORD type = 0;
    DWORD size = 0;
    std::wstring result;
    if (RegQueryValueExW(key, valueName, nullptr, &type, nullptr, &size) == ERROR_SUCCESS &&
        (type == REG_SZ || type == REG_EXPAND_SZ) && size >= sizeof(wchar_t)) {
        result.resize(size / sizeof(wchar_t));
        if (RegQueryValueExW(key, valueName, nullptr, &type,
                             reinterpret_cast<LPBYTE>(result.data()), &size) == ERROR_SUCCESS) {
            while (!result.empty() && result.back() == L'\0') result.pop_back();
        } else {
            result.clear();
        }
    }
    RegCloseKey(key);
    return result;
}

std::filesystem::path findEmbeddedWebViewDll() {
    namespace fs = std::filesystem;
    const wchar_t *clientKey = L"SOFTWARE\\WOW6432Node\\Microsoft\\EdgeUpdate\\Clients\\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}";
    const wchar_t *clientKey64 = L"SOFTWARE\\Microsoft\\EdgeUpdate\\Clients\\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}";

    std::vector<std::wstring> versions;
    for (auto &[root, key] : std::vector<std::pair<HKEY, const wchar_t *>>{
             {HKEY_LOCAL_MACHINE, clientKey},
             {HKEY_CURRENT_USER, clientKey},
             {HKEY_LOCAL_MACHINE, clientKey64},
             {HKEY_CURRENT_USER, clientKey64},
         }) {
        auto pv = readRegistryString(root, key, L"pv");
        if (!pv.empty() && pv != L"0.0.0.0") versions.push_back(pv);
    }

    std::vector<fs::path> baseDirs;
    wchar_t pf86[MAX_PATH] = {};
    if (GetEnvironmentVariableW(L"ProgramFiles(x86)", pf86, MAX_PATH) > 0) {
        baseDirs.emplace_back(fs::path(pf86) / L"Microsoft" / L"EdgeWebView" / L"Application");
        baseDirs.emplace_back(fs::path(pf86) / L"Microsoft" / L"Edge" / L"Application");
    }
    wchar_t localApp[MAX_PATH] = {};
    if (GetEnvironmentVariableW(L"LOCALAPPDATA", localApp, MAX_PATH) > 0) {
        baseDirs.emplace_back(fs::path(localApp) / L"Microsoft" / L"EdgeWebView" / L"Application");
    }

    for (const auto &base : baseDirs) {
        for (const auto &v : versions) {
            auto candidate = base / v / L"EBWebView" / L"x64" / L"EmbeddedBrowserWebView.dll";
            std::error_code ec;
            if (fs::is_regular_file(candidate, ec)) return candidate;
        }
        std::error_code ec;
        if (fs::is_directory(base, ec)) {
            for (const auto &entry : fs::directory_iterator(base, ec)) {
                if (!entry.is_directory(ec)) continue;
                auto candidate = entry.path() / L"EBWebView" / L"x64" / L"EmbeddedBrowserWebView.dll";
                if (fs::is_regular_file(candidate, ec)) return candidate;
            }
        }
    }
    return {};
}

JNIEnv *getJniEnv(bool &attached) {
    attached = false;
    if (!g_jvm) return nullptr;
    JNIEnv *env = nullptr;
    jint rc = g_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_8);
    if (rc == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThread(reinterpret_cast<void **>(&env), nullptr) == JNI_OK) {
            attached = true;
            return env;
        }
        return nullptr;
    }
    return rc == JNI_OK ? env : nullptr;
}

struct ScopedJniEnv {
    JNIEnv *env = nullptr;
    bool attached = false;
    ScopedJniEnv() { env = getJniEnv(attached); }
    ~ScopedJniEnv() {
        if (attached && g_jvm) g_jvm->DetachCurrentThread();
    }
};

// Dedicated STA thread & message dispatcher for all WebView2 COM calls.
constexpr UINT WM_RUN_TASK = WM_APP + 101;
constexpr UINT WM_SHUTDOWN_STA = WM_APP + 102;

struct WebViewInstance {
    int64_t id = 0;
    ICoreWebView2Controller *controller = nullptr;
    ICoreWebView2 *webview = nullptr;
    ICoreWebView2_2 *webview2 = nullptr;
    HWND attachedHwnd = nullptr;
    int width = 1024;
    int height = 768;
    bool visible = false;
    bool destroyed = false;
    std::vector<std::function<void()>> pendingActions;
    std::wstring referer;
};

struct StaState {
    std::mutex mutex;
    std::condition_variable cv;
    std::thread thread;
    std::atomic<DWORD> threadId{0};
    HWND msgHwnd = nullptr;
    bool started = false;
    bool ready = false;
    bool envFailed = false;
    std::wstring userDataDir;
    HMODULE wv2Module = nullptr;
    ICoreWebView2Environment *env = nullptr;
    ICoreWebView2Environment2 *env2 = nullptr;
    ICoreWebView2CookieManager *cookieManager = nullptr;
    std::vector<std::function<void()>> pendingCookies;
    std::queue<std::function<void()>> tasks;
    std::unordered_map<int64_t, std::shared_ptr<WebViewInstance>> instances;
};

StaState g_sta;

bool postToSta(std::function<void()> fn) {
    HWND target = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_sta.mutex);
        if (!g_sta.msgHwnd) return false;
        target = g_sta.msgHwnd;
        g_sta.tasks.push(std::move(fn));
    }
    return PostMessageW(target, WM_RUN_TASK, 0, 0) != FALSE;
}

void runOnStaSync(std::function<void()> fn) {
    std::mutex m;
    std::condition_variable cv;
    bool done = false;
    postToSta([&]() {
        fn();
        {
            std::lock_guard<std::mutex> lock(m);
            done = true;
        }
        cv.notify_one();
    });
    std::unique_lock<std::mutex> lock(m);
    cv.wait(lock, [&]() { return done; });
}

LRESULT CALLBACK staWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_RUN_TASK) {
        while (true) {
            std::function<void()> task;
            {
                std::lock_guard<std::mutex> lock(g_sta.mutex);
                if (g_sta.tasks.empty()) break;
                task = std::move(g_sta.tasks.front());
                g_sta.tasks.pop();
            }
            if (task) task();
        }
        return 0;
    }
    if (msg == WM_SHUTDOWN_STA) {
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

bool isHttpUrl(const std::wstring &url) {
    return _wcsnicmp(url.c_str(), L"http://", 7) == 0 ||
           _wcsnicmp(url.c_str(), L"https://", 8) == 0;
}

void syncCookiesForUrlOnSta(ICoreWebView2CookieManager *cm, const std::wstring &url,
                            std::function<void()> done = [] {}) {
    if (!cm) return done();
    if (!url.empty() && !isHttpUrl(url)) return done();
    HRESULT started = cm->GetCookies(url.empty() ? nullptr : url.c_str(),
        makeGetCookiesCompletedHandler([done](HRESULT hr, ICoreWebView2CookieList *list) -> HRESULT {
            if (FAILED(hr) || !list) {
                done();
                return S_OK;
            }
            UINT count = 0;
            list->get_Count(&count);
            std::string json = "[";
            for (UINT i = 0; i < count; ++i) {
                ICoreWebView2Cookie *cookie = nullptr;
                if (FAILED(list->GetValueAtIndex(i, &cookie)) || !cookie) continue;
                LPWSTR nameW = nullptr, valueW = nullptr, domainW = nullptr, pathW = nullptr;
                cookie->get_Name(&nameW);
                cookie->get_Value(&valueW);
                cookie->get_Domain(&domainW);
                cookie->get_Path(&pathW);
                BOOL isSecure = FALSE, isHttpOnly = FALSE, isSession = FALSE;
                cookie->get_IsSecure(&isSecure);
                cookie->get_IsHttpOnly(&isHttpOnly);
                cookie->get_IsSession(&isSession);
                double expires = 0.0;
                cookie->get_Expires(&expires);

                auto esc = [](const std::string &in) {
                    std::string out;
                    out.reserve(in.size() + 4);
                    for (unsigned char c : in) {
                        if (c == '\\') out += "\\\\";
                        else if (c == '"') out += "\\\"";
                        else if (c == '\n') out += "\\n";
                        else if (c == '\r') out += "\\r";
                        else if (c == '\t') out += "\\t";
                        else if (c >= 0x20) out += static_cast<char>(c);
                    }
                    return out;
                };
                if (i > 0) json += ",";
                json += "{\"name\":\"" + esc(wideToUtf8(takeCoTaskString(nameW).c_str())) +
                        "\",\"value\":\"" + esc(wideToUtf8(takeCoTaskString(valueW).c_str())) +
                        "\",\"domain\":\"" + esc(wideToUtf8(takeCoTaskString(domainW).c_str())) +
                        "\",\"path\":\"" + esc(wideToUtf8(takeCoTaskString(pathW).c_str())) +
                        "\",\"secure\":" + (isSecure ? "true" : "false") +
                        ",\"httpOnly\":" + (isHttpOnly ? "true" : "false") +
                        ",\"session\":" + (isSession ? "true" : "false") +
                        ",\"expires\":" + std::to_string(static_cast<long long>(expires)) + "}";
                cookie->Release();
            }
            json += "]";
            ScopedJniEnv jni;
            if (jni.env && g_bridgeClass && g_onCookiesSnapshot) {
                jstring jJson = jni_strings::new_string(jni.env, json);
                jni.env->CallStaticVoidMethod(g_bridgeClass, g_onCookiesSnapshot, jJson);
                jni.env->DeleteLocalRef(jJson);
                if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
            }
            done();
            return S_OK;
        }));
    if (FAILED(started)) done();
}

void attachEventsOnSta(const std::shared_ptr<WebViewInstance> &inst) {
    if (!inst->webview) return;
    const int64_t id = inst->id;
    std::weak_ptr<WebViewInstance> weak = inst;

    inst->webview->AddWebResourceRequestedFilter(L"*", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL);

    EventRegistrationToken tok{};
    inst->webview->add_NavigationStarting(makeNavStartingHandler(
        [id, weak](ICoreWebView2 *, ICoreWebView2NavigationStartingEventArgs *args) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed) return S_OK;
            LPWSTR uriW = nullptr;
            args->get_Uri(&uriW);
            std::string uri = wideToUtf8(takeCoTaskString(uriW).c_str());
            BOOL isRedirect = FALSE;
            args->get_IsRedirected(&isRedirect);
            ScopedJniEnv jni;
            if (jni.env && g_bridgeClass && g_onNavigationStarting) {
                jstring jUri = jni_strings::new_string(jni.env, uri);
                jboolean cancel = jni.env->CallStaticBooleanMethod(
                    g_bridgeClass, g_onNavigationStarting, static_cast<jlong>(id), jUri,
                    static_cast<jboolean>(isRedirect != FALSE));
                jni.env->DeleteLocalRef(jUri);
                if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
                else if (cancel) args->put_Cancel(TRUE);
            }
            return S_OK;
        }), &tok);

    inst->webview->add_NavigationCompleted(makeNavCompletedHandler(
        [id, weak](ICoreWebView2 *sender, ICoreWebView2NavigationCompletedEventArgs *args) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed) return S_OK;
            BOOL ok = FALSE;
            args->get_IsSuccess(&ok);
            COREWEBVIEW2_WEB_ERROR_STATUS errStatus = COREWEBVIEW2_WEB_ERROR_STATUS_UNKNOWN;
            args->get_WebErrorStatus(&errStatus);
            int httpStatus = 0;
            ICoreWebView2NavigationCompletedEventArgs2 *args2 = nullptr;
            if (SUCCEEDED(args->QueryInterface(kIID_ICoreWebView2NavigationCompletedEventArgs2,
                                               reinterpret_cast<void **>(&args2))) && args2) {
                args2->get_HttpStatusCode(&httpStatus);
                args2->Release();
            }
            LPWSTR uriW = nullptr;
            sender->get_Source(&uriW);
            std::wstring uriWide = takeCoTaskString(uriW);
            std::string uri = wideToUtf8(uriWide.c_str());
            // onPageFinished callers read the page's cookies, so import them first. Only the page's
            // own manager returns those partitioned to its site, like Cloudflare's.
            ICoreWebView2CookieManager *cookies = nullptr;
            if (locked->webview2) locked->webview2->get_CookieManager(&cookies);
            syncCookiesForUrlOnSta(cookies, uriWide, [id, uri, ok, errStatus, httpStatus] {
                ScopedJniEnv jni;
                if (jni.env && g_bridgeClass && g_onNavigationCompleted) {
                    jstring jUri = jni_strings::new_string(jni.env, uri);
                    jni.env->CallStaticVoidMethod(
                        g_bridgeClass, g_onNavigationCompleted, static_cast<jlong>(id), jUri,
                        static_cast<jboolean>(ok != FALSE), static_cast<jint>(errStatus),
                        static_cast<jint>(httpStatus));
                    jni.env->DeleteLocalRef(jUri);
                    if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
                }
            });
            if (cookies) cookies->Release();
            return S_OK;
        }), &tok);

    inst->webview->add_SourceChanged(makeSourceChangedHandler(
        [id, weak](ICoreWebView2 *sender, ICoreWebView2SourceChangedEventArgs *) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed) return S_OK;
            LPWSTR uriW = nullptr;
            sender->get_Source(&uriW);
            std::string uri = wideToUtf8(takeCoTaskString(uriW).c_str());
            ScopedJniEnv jni;
            if (jni.env && g_bridgeClass && g_onUrlChanged) {
                jstring jUri = jni_strings::new_string(jni.env, uri);
                jni.env->CallStaticVoidMethod(g_bridgeClass, g_onUrlChanged, static_cast<jlong>(id), jUri);
                jni.env->DeleteLocalRef(jUri);
                if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
            }
            return S_OK;
        }), &tok);

    inst->webview->add_HistoryChanged(makeHistoryChangedHandler(
        [id, weak](ICoreWebView2 *sender, IUnknown *) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed) return S_OK;
            BOOL canBack = FALSE, canFwd = FALSE;
            sender->get_CanGoBack(&canBack);
            sender->get_CanGoForward(&canFwd);
            ScopedJniEnv jni;
            if (jni.env && g_bridgeClass && g_onHistoryChanged) {
                jni.env->CallStaticVoidMethod(
                    g_bridgeClass, g_onHistoryChanged, static_cast<jlong>(id),
                    static_cast<jboolean>(canBack != FALSE), static_cast<jboolean>(canFwd != FALSE));
                if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
            }
            return S_OK;
        }), &tok);

    inst->webview->add_DocumentTitleChanged(makeTitleChangedHandler(
        [id, weak](ICoreWebView2 *sender, IUnknown *) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed) return S_OK;
            LPWSTR titleW = nullptr;
            sender->get_DocumentTitle(&titleW);
            std::string title = wideToUtf8(takeCoTaskString(titleW).c_str());
            ScopedJniEnv jni;
            if (jni.env && g_bridgeClass && g_onTitleChanged) {
                jstring jTitle = jni_strings::new_string(jni.env, title);
                jni.env->CallStaticVoidMethod(g_bridgeClass, g_onTitleChanged, static_cast<jlong>(id), jTitle);
                jni.env->DeleteLocalRef(jTitle);
                if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
            }
            return S_OK;
        }), &tok);

    inst->webview->add_NewWindowRequested(makeNewWindowRequestedHandler(
        [weak](ICoreWebView2 *sender, ICoreWebView2NewWindowRequestedEventArgs *args) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed) return S_OK;
            LPWSTR uriW = nullptr;
            args->get_Uri(&uriW);
            std::wstring uri = takeCoTaskString(uriW);
            args->put_Handled(TRUE);
            if (!uri.empty()) sender->Navigate(uri.c_str());
            return S_OK;
        }), &tok);

    inst->webview->add_WebResourceRequested(makeWebResourceRequestedHandler(
        [id, weak](ICoreWebView2 *, ICoreWebView2WebResourceRequestedEventArgs *args) -> HRESULT {
            auto locked = weak.lock();
            if (!locked || locked->destroyed || !g_sta.env) return S_OK;
            ICoreWebView2WebResourceRequest *req = nullptr;
            if (FAILED(args->get_Request(&req)) || !req) return S_OK;
            LPWSTR uriW = nullptr, methodW = nullptr;
            req->get_Uri(&uriW);
            req->get_Method(&methodW);
            std::string uri = wideToUtf8(takeCoTaskString(uriW).c_str());
            std::string method = wideToUtf8(takeCoTaskString(methodW).c_str());

            // Collect request headers as "Key: Value\n".
            std::string headersStr;
            ICoreWebView2HttpRequestHeaders *hdrs = nullptr;
            if (SUCCEEDED(req->get_Headers(&hdrs)) && hdrs) {
                // NavigateWithWebResourceRequest drops the Referer.
                if (!locked->referer.empty()) {
                    hdrs->SetHeader(L"Referer", locked->referer.c_str());
                    locked->referer.clear();
                }
                ICoreWebView2HttpHeadersCollectionIterator *it = nullptr;
                if (SUCCEEDED(hdrs->GetIterator(&it)) && it) {
                    BOOL hasCurrent = FALSE;
                    it->get_HasCurrentHeader(&hasCurrent);
                    while (hasCurrent) {
                        LPWSTR kW = nullptr, vW = nullptr;
                        if (SUCCEEDED(it->GetCurrentHeader(&kW, &vW))) {
                            headersStr += wideToUtf8(takeCoTaskString(kW).c_str());
                            headersStr += ": ";
                            headersStr += wideToUtf8(takeCoTaskString(vW).c_str());
                            headersStr += "\n";
                        }
                        if (FAILED(it->MoveNext(&hasCurrent))) break;
                    }
                    it->Release();
                }
                hdrs->Release();
            }

            // Read optional POST body (used by synchronous JavascriptBridge XHR).
            std::vector<uint8_t> postBytes;
            IStream *contentStream = nullptr;
            if (SUCCEEDED(req->get_Content(&contentStream)) && contentStream) {
                uint8_t buf[4096];
                ULONG read = 0;
                while (SUCCEEDED(contentStream->Read(buf, sizeof(buf), &read)) && read > 0) {
                    postBytes.insert(postBytes.end(), buf, buf + read);
                }
                contentStream->Release();
            }
            req->Release();

            ScopedJniEnv jni;
            if (!jni.env || !g_bridgeClass || !g_onWebResourceRequested) return S_OK;

            jstring jUri = jni_strings::new_string(jni.env, uri);
            jstring jMethod = jni_strings::new_string(jni.env, method);
            jstring jHeaders = jni_strings::new_string(jni.env, headersStr);
            jbyteArray jBody = nullptr;
            if (!postBytes.empty()) {
                jBody = jni.env->NewByteArray(static_cast<jsize>(postBytes.size()));
                if (jBody) {
                    jni.env->SetByteArrayRegion(jBody, 0, static_cast<jsize>(postBytes.size()),
                                                reinterpret_cast<const jbyte *>(postBytes.data()));
                }
            }

            // Returns null if not intercepted, or Object[4]: { Integer status, String reason, String rawHeaders, byte[] body }.
            jobjectArray respArr = static_cast<jobjectArray>(jni.env->CallStaticObjectMethod(
                g_bridgeClass, g_onWebResourceRequested, static_cast<jlong>(id),
                jUri, jMethod, jHeaders, jBody));

            jni.env->DeleteLocalRef(jUri);
            jni.env->DeleteLocalRef(jMethod);
            jni.env->DeleteLocalRef(jHeaders);
            if (jBody) jni.env->DeleteLocalRef(jBody);

            if (jni.env->ExceptionCheck()) {
                jni.env->ExceptionClear();
                return S_OK;
            }
            if (!respArr) return S_OK;

            if (jni.env->GetArrayLength(respArr) >= 4) {
                jobject statusObj = jni.env->GetObjectArrayElement(respArr, 0);
                jstring reasonObj = static_cast<jstring>(jni.env->GetObjectArrayElement(respArr, 1));
                jstring rawHdrObj = static_cast<jstring>(jni.env->GetObjectArrayElement(respArr, 2));
                jbyteArray bodyArr = static_cast<jbyteArray>(jni.env->GetObjectArrayElement(respArr, 3));

                int status = 200;
                if (statusObj) {
                    jclass intCls = jni.env->FindClass("java/lang/Integer");
                    jmethodID intVal = jni.env->GetMethodID(intCls, "intValue", "()I");
                    status = jni.env->CallIntMethod(statusObj, intVal);
                    jni.env->DeleteLocalRef(intCls);
                    jni.env->DeleteLocalRef(statusObj);
                }
                std::wstring reasonW = reasonObj ? utf8ToWide(jni_strings::to_utf8(jni.env, reasonObj)) : L"OK";
                std::wstring rawHdrW = rawHdrObj ? utf8ToWide(jni_strings::to_utf8(jni.env, rawHdrObj)) : L"";
                if (reasonObj) jni.env->DeleteLocalRef(reasonObj);
                if (rawHdrObj) jni.env->DeleteLocalRef(rawHdrObj);

                IStream *respStream = nullptr;
                if (bodyArr) {
                    jsize len = jni.env->GetArrayLength(bodyArr);
                    if (len > 0) {
                        jbyte *elems = jni.env->GetByteArrayElements(bodyArr, nullptr);
                        if (elems) {
                            respStream = SHCreateMemStream(reinterpret_cast<const BYTE *>(elems), static_cast<UINT>(len));
                            jni.env->ReleaseByteArrayElements(bodyArr, elems, JNI_ABORT);
                        }
                    } else {
                        respStream = SHCreateMemStream(nullptr, 0);
                    }
                    jni.env->DeleteLocalRef(bodyArr);
                }

                ICoreWebView2WebResourceResponse *wvResp = nullptr;
                if (SUCCEEDED(g_sta.env->CreateWebResourceResponse(
                        respStream, status, reasonW.c_str(), rawHdrW.c_str(), &wvResp)) && wvResp) {
                    args->put_Response(wvResp);
                    wvResp->Release();
                }
                if (respStream) respStream->Release();
            }
            jni.env->DeleteLocalRef(respArr);
            return S_OK;
        }), &tok);

    if (inst->webview2) {
        inst->webview2->add_WebResourceResponseReceived(makeWebResourceResponseReceivedHandler(
            [weak](ICoreWebView2 *, ICoreWebView2WebResourceResponseReceivedEventArgs *args) -> HRESULT {
                auto locked = weak.lock();
                if (!locked || locked->destroyed || !locked->webview2 || !args) return S_OK;
                ICoreWebView2WebResourceResponseView *resp = nullptr;
                if (FAILED(args->get_Response(&resp)) || !resp) return S_OK;
                ICoreWebView2HttpResponseHeaders *hdrs = nullptr;
                BOOL hasSetCookie = FALSE;
                if (SUCCEEDED(resp->get_Headers(&hdrs)) && hdrs) {
                    hdrs->Contains(L"Set-Cookie", &hasSetCookie);
                    hdrs->Release();
                }
                resp->Release();
                if (!hasSetCookie) return S_OK;

                ICoreWebView2WebResourceRequest *req = nullptr;
                std::wstring uriWide;
                if (SUCCEEDED(args->get_Request(&req)) && req) {
                    LPWSTR uriW = nullptr;
                    req->get_Uri(&uriW);
                    uriWide = takeCoTaskString(uriW);
                    req->Release();
                }
                if (!isHttpUrl(uriWide)) return S_OK;
                ICoreWebView2CookieManager *cookies = nullptr;
                if (SUCCEEDED(locked->webview2->get_CookieManager(&cookies)) && cookies) {
                    syncCookiesForUrlOnSta(cookies, uriWide);
                    cookies->Release();
                }
                return S_OK;
            }), &tok);
    }
}

void staThreadMain() {
    g_sta.threadId.store(GetCurrentThreadId(), std::memory_order_release);
    CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);

    WNDCLASSW wc{};
    wc.lpfnWndProc = staWndProc;
    wc.hInstance = GetModuleHandleW(nullptr);
    wc.lpszClassName = L"ChimahonWebView2StaClass";
    RegisterClassW(&wc);

    HWND hwnd = CreateWindowExW(0, wc.lpszClassName, L"", 0, 0, 0, 0, 0, HWND_MESSAGE, nullptr, wc.hInstance, nullptr);
    {
        std::lock_guard<std::mutex> lock(g_sta.mutex);
        g_sta.msgHwnd = hwnd;
    }
    g_sta.cv.notify_all();

    auto dllPath = findEmbeddedWebViewDll();
    if (dllPath.empty()) {
        std::lock_guard<std::mutex> lock(g_sta.mutex);
        g_sta.envFailed = true;
        g_sta.ready = true;
        g_sta.cv.notify_all();
    } else {
        HMODULE mod = LoadLibraryExW(dllPath.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        auto createFn = mod ? reinterpret_cast<CreateEnvInternalFn>(
                                  GetProcAddress(mod, "CreateWebViewEnvironmentWithOptionsInternal"))
                            : nullptr;
        if (!createFn) {
            std::lock_guard<std::mutex> lock(g_sta.mutex);
            g_sta.envFailed = true;
            g_sta.ready = true;
            g_sta.cv.notify_all();
        } else {
            g_sta.wv2Module = mod;
            HRESULT hr = createFn(
                true, 0, g_sta.userDataDir.empty() ? nullptr : g_sta.userDataDir.c_str(), nullptr,
                makeEnvCompletedHandler([](HRESULT res, ICoreWebView2Environment *env) -> HRESULT {
                    std::lock_guard<std::mutex> lock(g_sta.mutex);
                    if (SUCCEEDED(res) && env) {
                        env->AddRef();
                        g_sta.env = env;
                        env->QueryInterface(kIID_ICoreWebView2Environment2,
                                            reinterpret_cast<void **>(&g_sta.env2));
                    } else {
                        std::fprintf(stderr, "[chimahon-webview] env completed failed: hr=0x%08lx\n",
                                     static_cast<unsigned long>(res));
                        g_sta.envFailed = true;
                    }
                    g_sta.ready = true;
                    g_sta.cv.notify_all();
                    return S_OK;
                }));
            if (FAILED(hr)) {
                std::fprintf(stderr, "[chimahon-webview] CreateWebViewEnvironmentWithOptionsInternal failed: hr=0x%08lx\n",
                             static_cast<unsigned long>(hr));
                std::lock_guard<std::mutex> lock(g_sta.mutex);
                g_sta.envFailed = true;
                g_sta.ready = true;
                g_sta.cv.notify_all();
            }
        }
    }

    MSG msg{};
    while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }

    for (auto &[_, inst] : g_sta.instances) {
        if (inst->controller) {
            inst->controller->Close();
            inst->controller->Release();
            inst->controller = nullptr;
        }
        if (inst->webview2) { inst->webview2->Release(); inst->webview2 = nullptr; }
        if (inst->webview) { inst->webview->Release(); inst->webview = nullptr; }
    }
    g_sta.instances.clear();
    if (g_sta.cookieManager) { g_sta.cookieManager->Release(); g_sta.cookieManager = nullptr; }
    if (g_sta.env2) { g_sta.env2->Release(); g_sta.env2 = nullptr; }
    if (g_sta.env) { g_sta.env->Release(); g_sta.env = nullptr; }
    if (hwnd) DestroyWindow(hwnd);
    CoUninitialize();
}

bool ensureStaInitialized(const std::wstring &userDataDir) {
    std::unique_lock<std::mutex> lock(g_sta.mutex);
    if (!g_sta.started) {
        g_sta.userDataDir = userDataDir;
        g_sta.started = true;
        g_sta.thread = std::thread(staThreadMain);
    }
    g_sta.cv.wait(lock, []() { return g_sta.ready; });
    return g_sta.env != nullptr && !g_sta.envFailed;
}

void withWebView(int64_t id, std::function<void(const std::shared_ptr<WebViewInstance> &)> fn) {
    postToSta([id, fn = std::move(fn)]() mutable {
        auto it = g_sta.instances.find(id);
        if (it == g_sta.instances.end() || it->second->destroyed) return;
        auto inst = it->second;
        if (inst->webview) {
            fn(inst);
        } else {
            inst->pendingActions.push_back([inst, fn = std::move(fn)]() {
                if (!inst->destroyed && inst->webview) fn(inst);
            });
        }
    });
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_jvm = vm;
    return JNI_VERSION_1_8;
}

JNIEXPORT jboolean JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeInit(
    JNIEnv *env, jclass cls, jstring jUserDataDir) {
    if (!g_bridgeClass) {
        g_bridgeClass = static_cast<jclass>(env->NewGlobalRef(cls));
        g_onNavigationStarting = env->GetStaticMethodID(g_bridgeClass, "onNavigationStarting", "(JLjava/lang/String;Z)Z");
        g_onNavigationCompleted = env->GetStaticMethodID(g_bridgeClass, "onNavigationCompleted", "(JLjava/lang/String;ZII)V");
        g_onTitleChanged = env->GetStaticMethodID(g_bridgeClass, "onTitleChanged", "(JLjava/lang/String;)V");
        g_onUrlChanged = env->GetStaticMethodID(g_bridgeClass, "onUrlChanged", "(JLjava/lang/String;)V");
        g_onHistoryChanged = env->GetStaticMethodID(g_bridgeClass, "onHistoryChanged", "(JZZ)V");
        g_onWebResourceRequested = env->GetStaticMethodID(
            g_bridgeClass, "onWebResourceRequested",
            "(JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;[B)[Ljava/lang/Object;");
        g_onEvalResult = env->GetStaticMethodID(g_bridgeClass, "onEvalResult", "(JLjava/lang/String;)V");
        g_onCookiesSnapshot = env->GetStaticMethodID(g_bridgeClass, "onCookiesSnapshot", "(Ljava/lang/String;)V");
    }
    std::wstring dir = jUserDataDir ? utf8ToWide(jni_strings::to_utf8(env, jUserDataDir)) : L"";
    return ensureStaInitialized(dir) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeCreate(
    JNIEnv *, jclass, jlong id, jlong initialHwnd, jint width, jint height) {
    if (!g_sta.env) return JNI_FALSE;
    postToSta([id, initialHwnd, width, height]() {
        auto inst = std::make_shared<WebViewInstance>();
        inst->id = id;
        inst->attachedHwnd = initialHwnd ? reinterpret_cast<HWND>(static_cast<intptr_t>(initialHwnd)) : g_sta.msgHwnd;
        inst->width = width > 0 ? width : 1024;
        inst->height = height > 0 ? height : 768;
        inst->visible = initialHwnd != 0;
        g_sta.instances[id] = inst;

        HWND hostHwnd = inst->attachedHwnd ? inst->attachedHwnd : g_sta.msgHwnd;
        g_sta.env->CreateCoreWebView2Controller(
            hostHwnd,
            makeControllerCompletedHandler([inst, hostHwnd](HRESULT hr, ICoreWebView2Controller *ctrl) -> HRESULT {
                if (FAILED(hr) || !ctrl || inst->destroyed) {
                    if (FAILED(hr)) {
                        std::fprintf(stderr, "[chimahon-webview] CreateCoreWebView2Controller failed: hr=0x%08lx\n",
                                     static_cast<unsigned long>(hr));
                    }
                    if (ctrl) ctrl->Close();
                    return S_OK;
                }
                ctrl->AddRef();
                inst->controller = ctrl;
                ctrl->get_CoreWebView2(&inst->webview);
                if (inst->webview) {
                    inst->webview->QueryInterface(kIID_ICoreWebView2_2, reinterpret_cast<void **>(&inst->webview2));
                    if (inst->webview2 && !g_sta.cookieManager) {
                        inst->webview2->get_CookieManager(&g_sta.cookieManager);
                        for (auto &cookie : g_sta.pendingCookies) cookie();
                        g_sta.pendingCookies.clear();
                        if (g_sta.cookieManager) {
                            // Import cookies persisted in WebView2's profile from earlier sessions.
                            syncCookiesForUrlOnSta(g_sta.cookieManager, L"");
                        }
                    }
                    attachEventsOnSta(inst);
                }
                // nativeAttachWindow may have arrived while the controller was being created asynchronously.
                if (inst->attachedHwnd && inst->attachedHwnd != hostHwnd) {
                    ctrl->put_ParentWindow(inst->attachedHwnd);
                }
                RECT r{0, 0, inst->width, inst->height};
                ctrl->put_Bounds(r);
                ctrl->put_IsVisible(inst->visible ? TRUE : FALSE);
                ctrl->NotifyParentWindowPositionChanged();
                auto actions = std::move(inst->pendingActions);
                inst->pendingActions.clear();
                for (auto &act : actions) act();
                return S_OK;
            }));
    });
    return JNI_TRUE;
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeAttachWindow(
    JNIEnv *, jclass, jlong id, jlong hwndVal, jint width, jint height) {
    postToSta([id, hwndVal, width, height]() {
        auto it = g_sta.instances.find(id);
        if (it == g_sta.instances.end() || it->second->destroyed) return;
        auto inst = it->second;
        HWND hwnd = hwndVal ? reinterpret_cast<HWND>(static_cast<intptr_t>(hwndVal)) : g_sta.msgHwnd;
        inst->attachedHwnd = hwnd;
        inst->width = width > 0 ? width : inst->width;
        inst->height = height > 0 ? height : inst->height;
        inst->visible = hwndVal != 0;
        if (inst->controller) {
            inst->controller->put_ParentWindow(hwnd);
            RECT r{0, 0, inst->width, inst->height};
            inst->controller->put_Bounds(r);
            inst->controller->put_IsVisible(inst->visible ? TRUE : FALSE);
            inst->controller->NotifyParentWindowPositionChanged();
        }
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSetBounds(
    JNIEnv *, jclass, jlong id, jint width, jint height) {
    postToSta([id, width, height]() {
        auto it = g_sta.instances.find(id);
        if (it == g_sta.instances.end() || it->second->destroyed) return;
        auto inst = it->second;
        inst->width = width > 0 ? width : 1;
        inst->height = height > 0 ? height : 1;
        if (inst->controller) {
            RECT r{0, 0, inst->width, inst->height};
            inst->controller->put_Bounds(r);
            inst->controller->NotifyParentWindowPositionChanged();
        }
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeLoadUrl(
    JNIEnv *env, jclass, jlong id, jstring jUrl, jstring jHeaders) {
    std::wstring urlW = jUrl ? utf8ToWide(jni_strings::to_utf8(env, jUrl)) : L"";
    std::wstring hdrsW = jHeaders ? utf8ToWide(jni_strings::to_utf8(env, jHeaders)) : L"";
    std::wstring refererW;
    for (size_t start = 0, end; (end = hdrsW.find(L"\r\n", start)) != std::wstring::npos; start = end + 2) {
        if (_wcsnicmp(hdrsW.c_str() + start, L"referer: ", 9) == 0) refererW = hdrsW.substr(start + 9, end - start - 9);
    }
    withWebView(id, [urlW = std::move(urlW), hdrsW = std::move(hdrsW), refererW = std::move(refererW)](const auto &inst) {
        inst->referer = refererW;
        if (!hdrsW.empty() && g_sta.env2 && inst->webview2) {
            ICoreWebView2WebResourceRequest *req = nullptr;
            if (SUCCEEDED(g_sta.env2->CreateWebResourceRequest(urlW.c_str(), L"GET", nullptr, hdrsW.c_str(), &req)) && req) {
                inst->webview2->NavigateWithWebResourceRequest(req);
                req->Release();
                return;
            }
        }
        inst->webview->Navigate(urlW.c_str());
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeLoadHtml(
    JNIEnv *env, jclass, jlong id, jstring jHtml) {
    std::wstring htmlW = jHtml ? utf8ToWide(jni_strings::to_utf8(env, jHtml)) : L"";
    withWebView(id, [htmlW = std::move(htmlW)](const auto &inst) {
        inst->webview->NavigateToString(htmlW.c_str());
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSetUserAgent(
    JNIEnv *env, jclass, jlong id, jstring jUa) {
    std::wstring uaW = jUa ? utf8ToWide(jni_strings::to_utf8(env, jUa)) : L"";
    withWebView(id, [uaW = std::move(uaW)](const auto &inst) {
        ICoreWebView2Settings *settings = nullptr;
        if (SUCCEEDED(inst->webview->get_Settings(&settings)) && settings) {
            ICoreWebView2Settings2 *s2 = nullptr;
            if (SUCCEEDED(settings->QueryInterface(kIID_ICoreWebView2Settings2, reinterpret_cast<void **>(&s2))) && s2) {
                s2->put_UserAgent(uaW.c_str());
                s2->Release();
            }
            settings->Release();
        }
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeAddDocumentScript(
    JNIEnv *env, jclass, jlong id, jstring jScript) {
    std::wstring scriptW = jScript ? utf8ToWide(jni_strings::to_utf8(env, jScript)) : L"";
    withWebView(id, [scriptW = std::move(scriptW)](const auto &inst) {
        // The interfaces are called through requests that a page's CSP would block.
        inst->webview->CallDevToolsProtocolMethod(L"Page.setBypassCSP", L"{\"enabled\":true}", nullptr);
        inst->webview->AddScriptToExecuteOnDocumentCreated(scriptW.c_str(), nullptr);
        inst->webview->ExecuteScript(scriptW.c_str(), nullptr);
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeEvaluateJs(
    JNIEnv *env, jclass, jlong id, jlong callbackId, jstring jScript) {
    std::wstring scriptW = jScript ? utf8ToWide(jni_strings::to_utf8(env, jScript)) : L"";
    withWebView(id, [callbackId, scriptW = std::move(scriptW)](const auto &inst) {
        inst->webview->ExecuteScript(
            scriptW.c_str(),
            makeExecuteScriptCompletedHandler([callbackId](HRESULT hr, LPCWSTR resultW) -> HRESULT {
                std::string res = (SUCCEEDED(hr) && resultW) ? wideToUtf8(resultW) : "null";
                ScopedJniEnv jni;
                if (jni.env && g_bridgeClass && g_onEvalResult) {
                    jstring jRes = jni_strings::new_string(jni.env, res);
                    jni.env->CallStaticVoidMethod(g_bridgeClass, g_onEvalResult, static_cast<jlong>(callbackId), jRes);
                    jni.env->DeleteLocalRef(jRes);
                    if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
                }
                return S_OK;
            }));
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeGoBack(JNIEnv *, jclass, jlong id) {
    withWebView(id, [](const auto &inst) { inst->webview->GoBack(); });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeGoForward(JNIEnv *, jclass, jlong id) {
    withWebView(id, [](const auto &inst) { inst->webview->GoForward(); });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeReload(JNIEnv *, jclass, jlong id) {
    withWebView(id, [](const auto &inst) { inst->webview->Reload(); });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeStopLoading(JNIEnv *, jclass, jlong id) {
    withWebView(id, [](const auto &inst) { inst->webview->Stop(); });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeDestroy(JNIEnv *, jclass, jlong id) {
    postToSta([id]() {
        auto it = g_sta.instances.find(id);
        if (it == g_sta.instances.end()) return;
        auto inst = it->second;
        inst->destroyed = true;
        inst->pendingActions.clear();
        if (inst->controller) {
            inst->controller->put_IsVisible(FALSE);
            if (g_sta.msgHwnd) inst->controller->put_ParentWindow(g_sta.msgHwnd);
        }
        auto cleanup = [id, inst]() {
            if (inst->controller) {
                inst->controller->Close();
                inst->controller->Release();
                inst->controller = nullptr;
            }
            if (inst->webview2) { inst->webview2->Release(); inst->webview2 = nullptr; }
            if (inst->webview) { inst->webview->Release(); inst->webview = nullptr; }
            g_sta.instances.erase(id);
        };
        std::wstring uriWide;
        if (inst->webview) {
            LPWSTR uriW = nullptr;
            inst->webview->get_Source(&uriW);
            uriWide = takeCoTaskString(uriW);
        }
        ICoreWebView2CookieManager *cookies = nullptr;
        if (isHttpUrl(uriWide)) {
            if (inst->webview2) inst->webview2->get_CookieManager(&cookies);
            if (!cookies && g_sta.cookieManager) {
                cookies = g_sta.cookieManager;
                cookies->AddRef();
            }
        }
        if (cookies) {
            syncCookiesForUrlOnSta(cookies, uriWide, cleanup);
            cookies->Release();
        } else {
            cleanup();
        }
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSetCookie(
    JNIEnv *env, jclass, jstring jName, jstring jValue, jstring jDomain, jstring jPath,
    jboolean isSecure, jboolean isHttpOnly) {
    std::wstring nameW = jName ? utf8ToWide(jni_strings::to_utf8(env, jName)) : L"";
    std::wstring valW = jValue ? utf8ToWide(jni_strings::to_utf8(env, jValue)) : L"";
    std::wstring domW = jDomain ? utf8ToWide(jni_strings::to_utf8(env, jDomain)) : L"";
    std::wstring pathW = jPath ? utf8ToWide(jni_strings::to_utf8(env, jPath)) : L"/";
    bool remove = !jValue;
    auto setCookie = [nameW, valW, domW, pathW, isSecure, isHttpOnly, remove]() {
        ICoreWebView2Cookie *cookie = nullptr;
        if (SUCCEEDED(g_sta.cookieManager->CreateCookie(nameW.c_str(), valW.c_str(), domW.c_str(), pathW.c_str(), &cookie)) && cookie) {
            cookie->put_IsSecure(isSecure ? TRUE : FALSE);
            cookie->put_IsHttpOnly(isHttpOnly ? TRUE : FALSE);
            if (remove) g_sta.cookieManager->DeleteCookie(cookie);
            else g_sta.cookieManager->AddOrUpdateCookie(cookie);
            cookie->Release();
        }
    };
    postToSta([setCookie]() {
        if (g_sta.cookieManager) setCookie();
        else g_sta.pendingCookies.push_back(setCookie);
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSyncCookies(
    JNIEnv *env, jclass, jstring jUrl) {
    std::wstring urlW = jUrl ? utf8ToWide(jni_strings::to_utf8(env, jUrl)) : L"";
    if (!urlW.empty() && !isHttpUrl(urlW)) return;

    if (GetCurrentThreadId() == g_sta.threadId.load(std::memory_order_acquire)) {
        if (g_sta.cookieManager) syncCookiesForUrlOnSta(g_sta.cookieManager, urlW);
        return;
    }

    auto state = std::make_shared<std::pair<std::mutex, std::condition_variable>>();
    auto done = std::make_shared<std::atomic<bool>>(false);
    auto finish = [state, done]() {
        {
            std::lock_guard<std::mutex> lock(state->first);
            done->store(true, std::memory_order_release);
        }
        state->second.notify_all();
    };

    bool posted = postToSta([urlW, finish]() {
        ICoreWebView2CookieManager *cookies = nullptr;
        for (const auto &[_, inst] : g_sta.instances) {
            if (!inst->destroyed && inst->webview2) {
                if (SUCCEEDED(inst->webview2->get_CookieManager(&cookies)) && cookies) break;
            }
        }
        if (!cookies && g_sta.cookieManager) {
            cookies = g_sta.cookieManager;
            cookies->AddRef();
        }
        if (cookies) {
            syncCookiesForUrlOnSta(cookies, urlW, finish);
            cookies->Release();
        } else {
            finish();
        }
    });
    if (!posted) return;

    std::unique_lock<std::mutex> lock(state->first);
    state->second.wait_for(lock, std::chrono::milliseconds(500), [&]() {
        return done->load(std::memory_order_acquire);
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeRemoveAllCookies(JNIEnv *, jclass) {
    postToSta([]() {
        g_sta.pendingCookies.clear();
        if (g_sta.cookieManager) g_sta.cookieManager->DeleteAllCookies();
    });
}

JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeShutdown(JNIEnv *, jclass) {
    if (g_sta.msgHwnd) {
        PostMessageW(g_sta.msgHwnd, WM_SHUTDOWN_STA, 0, 0);
    }
    if (g_sta.thread.joinable()) {
        g_sta.thread.join();
    }
}

} // extern "C"

#else
// macOS stub.
extern "C" {
JNIEXPORT jboolean JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeInit(JNIEnv *, jclass, jstring) { return JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeCreate(JNIEnv *, jclass, jlong, jlong, jint, jint) { return JNI_FALSE; }
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeAttachWindow(JNIEnv *, jclass, jlong, jlong, jint, jint) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSetBounds(JNIEnv *, jclass, jlong, jint, jint) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeLoadUrl(JNIEnv *, jclass, jlong, jstring, jstring) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeLoadHtml(JNIEnv *, jclass, jlong, jstring) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSetUserAgent(JNIEnv *, jclass, jlong, jstring) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeAddDocumentScript(JNIEnv *, jclass, jlong, jstring) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeEvaluateJs(JNIEnv *, jclass, jlong, jlong, jstring) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeGoBack(JNIEnv *, jclass, jlong) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeGoForward(JNIEnv *, jclass, jlong) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeReload(JNIEnv *, jclass, jlong) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeStopLoading(JNIEnv *, jclass, jlong) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeDestroy(JNIEnv *, jclass, jlong) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSetCookie(JNIEnv *, jclass, jstring, jstring, jstring, jstring, jboolean, jboolean) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeSyncCookies(JNIEnv *, jclass, jstring) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeRemoveAllCookies(JNIEnv *, jclass) {}
JNIEXPORT void JNICALL Java_desktopand_webkit_NativeWebViewBridge_nativeShutdown(JNIEnv *, jclass) {}
}
#endif
