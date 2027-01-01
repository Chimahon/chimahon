// WebKitGTK counterpart of webview_jni.cpp for Linux. Each WebView lives in its own X11 window,
// which stays hidden until it is reparented onto an AWT Canvas.

#include <jni.h>
#include "jni_strings.hpp"

#include <gtk/gtkx.h>
#include <webkit2/webkit2.h>

#include <atomic>
#include <chrono>
#include <functional>
#include <future>
#include <memory>
#include <optional>
#include <string>
#include <thread>
#include <unordered_map>
#include <utility>
#include <vector>

namespace {

struct Instance {
    jlong id;
    GtkWidget *window;
    WebKitWebView *view;
    std::string requested;
    std::string navigation;
    std::string failed;
};

struct Response {
    std::string headers;
    std::vector<char> body;
};

JavaVM *g_jvm = nullptr;
jclass g_bridge = nullptr;
std::thread g_thread;
std::atomic<bool> g_quit = false;
bool g_available = false;
WebKitWebContext *g_context = nullptr;
// Parent of the windows that aren't in a Canvas. The window manager would take the keyboard from windows it has seen before.
GtkWidget *g_hidden = nullptr;
WebKitCookieManager *g_cookies = nullptr;
std::unordered_map<jlong, std::unique_ptr<Instance>> g_instances;

void callJava(const std::function<void(JNIEnv *)> &fn) {
    JNIEnv *env = nullptr;
    if (g_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_8) != JNI_OK &&
        g_jvm->AttachCurrentThreadAsDaemon(reinterpret_cast<void **>(&env), nullptr) != JNI_OK) return;
    if (env->PushLocalFrame(16) != JNI_OK) return;
    fn(env);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->PopLocalFrame(nullptr);
}

template <typename... Args>
void callVoid(const char *name, const char *signature, Args... args) {
    callJava([&](JNIEnv *env) {
        auto convert = [env](auto arg) {
            if constexpr (std::is_same_v<decltype(arg), const char *>) return jni_strings::new_string(env, arg ? arg : "");
            else return arg;
        };
        env->CallStaticVoidMethod(g_bridge, env->GetStaticMethodID(g_bridge, name, signature), convert(args)...);
    });
}

// java.awt.Desktop uses GTK on other threads, so it is only used under its lock.
void post(std::function<void()> fn) {
    gdk_threads_add_idle_full(G_PRIORITY_DEFAULT, [](gpointer data) -> gboolean {
        (*static_cast<std::function<void()> *>(data))();
        return G_SOURCE_REMOVE;
    }, new std::function(std::move(fn)), [](gpointer data) { delete static_cast<std::function<void()> *>(data); });
}

void withInstance(jlong id, std::function<void(Instance &)> fn) {
    post([id, fn = std::move(fn)] {
        if (auto it = g_instances.find(id); it != g_instances.end()) fn(*it->second);
    });
}

std::string string(JNIEnv *env, jstring value) {
    return value ? jni_strings::to_utf8(env, value) : "";
}

std::optional<Response> requestFromJava(jlong id, const std::string &uri, const char *method,
                                        const std::string &headers, const std::string &body = "") {
    std::optional<Response> response;
    callJava([&](JNIEnv *env) {
        jbyteArray jBody = env->NewByteArray(static_cast<jsize>(body.size()));
        env->SetByteArrayRegion(jBody, 0, static_cast<jsize>(body.size()), reinterpret_cast<const jbyte *>(body.data()));
        jmethodID request = env->GetStaticMethodID(g_bridge, "onWebResourceRequested",
            "(JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;[B)[Ljava/lang/Object;");
        auto result = static_cast<jobjectArray>(env->CallStaticObjectMethod(g_bridge, request, id,
            jni_strings::new_string(env, uri), jni_strings::new_string(env, method),
            jni_strings::new_string(env, headers), jBody));
        if (env->ExceptionCheck() || !result) return;
        auto data = static_cast<jbyteArray>(env->GetObjectArrayElement(result, 3));
        response.emplace(string(env, static_cast<jstring>(env->GetObjectArrayElement(result, 2))),
                         std::vector<char>(env->GetArrayLength(data)));
        env->GetByteArrayRegion(data, 0, static_cast<jsize>(response->body.size()),
                                reinterpret_cast<jbyte *>(response->body.data()));
    });
    return response;
}

std::string quote(const char *text) {
    std::string out = "\"";
    for (; text && *text; ++text) {
        if (*text == '\\' || *text == '"') out += '\\';
        if (static_cast<unsigned char>(*text) >= 0x20) out += *text;
    }
    return out + '"';
}

void importCookies(const std::string &uri, std::function<void()> done = [] {}) {
    webkit_cookie_manager_get_cookies(g_cookies, uri.c_str(), nullptr, [](GObject *, GAsyncResult *result, gpointer data) {
        std::unique_ptr<std::function<void()>> done(static_cast<std::function<void()> *>(data));
        GList *cookies = webkit_cookie_manager_get_cookies_finish(g_cookies, result, nullptr);
        std::string json = "[";
        for (GList *it = cookies; it; it = it->next) {
            auto *cookie = static_cast<SoupCookie *>(it->data);
            if (json.size() > 1) json += ',';
            json += "{\"name\":" + quote(soup_cookie_get_name(cookie)) + ",\"value\":" + quote(soup_cookie_get_value(cookie)) +
                    ",\"domain\":" + quote(soup_cookie_get_domain(cookie)) + ",\"path\":" + quote(soup_cookie_get_path(cookie)) +
                    ",\"secure\":" + (soup_cookie_get_secure(cookie) ? "true" : "false") +
                    ",\"httpOnly\":" + (soup_cookie_get_http_only(cookie) ? "true" : "false") + "}";
        }
        g_list_free_full(cookies, reinterpret_cast<GDestroyNotify>(soup_cookie_free));
        callVoid("onCookiesSnapshot", "(Ljava/lang/String;)V", (json + "]").c_str());
        (*done)();
    }, new std::function(std::move(done)));
}

void onLoadChanged(WebKitWebView *view, WebKitLoadEvent event, Instance *inst) {
    const char *current = webkit_web_view_get_uri(view);
    std::string uri = current ? current : "";
    if (event == WEBKIT_LOAD_STARTED || event == WEBKIT_LOAD_REDIRECTED) {
        // WebKit's own error page.
        if (inst->navigation.empty() && uri == inst->failed) return;
        inst->failed.clear();
        // When the page itself starts it, the view still has the previous address.
        if (event == WEBKIT_LOAD_STARTED && !inst->navigation.empty()) uri = std::exchange(inst->navigation, "");
        bool cancel = false;
        callJava([&](JNIEnv *env) {
            jmethodID starting = env->GetStaticMethodID(g_bridge, "onNavigationStarting", "(JLjava/lang/String;Z)Z");
            cancel = env->CallStaticBooleanMethod(g_bridge, starting, inst->id, jni_strings::new_string(env, uri),
                                                  static_cast<jboolean>(event == WEBKIT_LOAD_REDIRECTED));
        });
        if (cancel) webkit_web_view_stop_loading(view);
    } else if (event == WEBKIT_LOAD_FINISHED && inst->failed.empty()) {
        WebKitWebResource *resource = webkit_web_view_get_main_resource(view);
        WebKitURIResponse *response = resource ? webkit_web_resource_get_response(resource) : nullptr;
        jint status = response ? static_cast<jint>(webkit_uri_response_get_status_code(response)) : 0;
        // onPageFinished callers read the page's cookies, so import them first.
        importCookies(uri, [id = inst->id, uri, status] {
            callVoid("onNavigationCompleted", "(JLjava/lang/String;ZII)V", id, uri.c_str(),
                     static_cast<jboolean>(status < 400), jint{0}, status);
        });
    }
}

gboolean onLoadFailed(WebKitWebView *, WebKitLoadEvent, const char *uri, GError *error, Instance *inst) {
    inst->failed = uri;
    if (!g_error_matches(error, WEBKIT_NETWORK_ERROR, WEBKIT_NETWORK_ERROR_CANCELLED)) {
        callVoid("onNavigationCompleted", "(JLjava/lang/String;ZII)V", inst->id, uri, jboolean{JNI_FALSE}, jint{error->code}, jint{0});
    }
    return FALSE;
}

gboolean onDecidePolicy(WebKitWebView *, WebKitPolicyDecision *decision, WebKitPolicyDecisionType type, Instance *inst) {
    if (type == WEBKIT_POLICY_DECISION_TYPE_NAVIGATION_ACTION) {
        auto *action = webkit_navigation_policy_decision_get_navigation_action(WEBKIT_NAVIGATION_POLICY_DECISION(decision));
        inst->navigation = webkit_uri_request_get_uri(webkit_navigation_action_get_request(action));
    }
    return FALSE;
}

void onResourceStarted(WebKitWebView *, WebKitWebResource *, WebKitURIRequest *request, Instance *inst) {
    std::string uri = webkit_uri_request_get_uri(request);
    if (uri == inst->requested) {
        inst->requested.clear();
        return;
    }
    std::string headers;
    if (SoupMessageHeaders *list = webkit_uri_request_get_http_headers(request)) {
        soup_message_headers_foreach(list, [](const char *name, const char *value, gpointer out) {
            static_cast<std::string *>(out)->append(name).append(": ").append(value).append("\n");
        }, &headers);
    }
    // WebKitGTK can't replace responses, but extensions also use this to find addresses.
    const char *method = webkit_uri_request_get_http_method(request);
    requestFromJava(inst->id, uri, method ? method : "GET", headers);
}

// JavascriptBridge calls prompt(), which waits for the answer and isn't subject to the page's CSP.
gboolean onScriptDialog(WebKitWebView *, WebKitScriptDialog *dialog, Instance *inst) {
    if (webkit_script_dialog_get_dialog_type(dialog) != WEBKIT_SCRIPT_DIALOG_PROMPT) return FALSE;
    std::string uri = webkit_script_dialog_get_message(dialog);
    if (!uri.starts_with("https://") || !uri.ends_with(".invalid/")) return FALSE;
    const char *body = webkit_script_dialog_prompt_get_default_text(dialog);
    auto response = requestFromJava(inst->id, uri, "POST", "", body ? body : "");
    std::string text = response ? std::string(response->body.begin(), response->body.end()) : "";
    webkit_script_dialog_prompt_set_text(dialog, text.c_str());
    return TRUE;
}

void moveTo(Instance &inst, Window parent, int width, int height) {
    GdkWindow *window = gtk_widget_get_window(inst.window);
    Display *display = GDK_WINDOW_XDISPLAY(window);
    int scale = gtk_widget_get_scale_factor(inst.window);
    XReparentWindow(display, GDK_WINDOW_XID(window), parent ? parent : GDK_WINDOW_XID(gtk_widget_get_window(g_hidden)), 0, 0);
    gtk_window_resize(GTK_WINDOW(inst.window), std::max(width / scale, 1), std::max(height / scale, 1));
    XSync(display, False);
}

void create(jlong id, int width, int height) {
    auto inst = std::make_unique<Instance>(id, gtk_window_new(GTK_WINDOW_POPUP), WEBKIT_WEB_VIEW(g_object_new(
        WEBKIT_TYPE_WEB_VIEW, "web-context", g_context, "user-content-manager", webkit_user_content_manager_new(), nullptr)));
    auto *view = inst->view;
    gtk_container_add(GTK_CONTAINER(inst->window), GTK_WIDGET(view));
    g_signal_connect(view, "load-changed", G_CALLBACK(onLoadChanged), inst.get());
    g_signal_connect(view, "load-failed", G_CALLBACK(onLoadFailed), inst.get());
    g_signal_connect(view, "decide-policy", G_CALLBACK(onDecidePolicy), inst.get());
    g_signal_connect(view, "resource-load-started", G_CALLBACK(onResourceStarted), inst.get());
    g_signal_connect(view, "script-dialog", G_CALLBACK(onScriptDialog), inst.get());
    g_signal_connect(view, "notify::uri", G_CALLBACK(+[](WebKitWebView *view, GParamSpec *, Instance *inst) {
        callVoid("onUrlChanged", "(JLjava/lang/String;)V", inst->id, webkit_web_view_get_uri(view));
    }), inst.get());
    g_signal_connect(view, "notify::title", G_CALLBACK(+[](WebKitWebView *view, GParamSpec *, Instance *inst) {
        callVoid("onTitleChanged", "(JLjava/lang/String;)V", inst->id, webkit_web_view_get_title(view));
    }), inst.get());
    g_signal_connect(webkit_web_view_get_back_forward_list(view), "changed", G_CALLBACK(+[](WebKitBackForwardList *, gpointer, gpointer, Instance *inst) {
        callVoid("onHistoryChanged", "(JZZ)V", inst->id, static_cast<jboolean>(webkit_web_view_can_go_back(inst->view)),
                 static_cast<jboolean>(webkit_web_view_can_go_forward(inst->view)));
    }), inst.get());
    g_signal_connect(view, "create", G_CALLBACK(+[](WebKitWebView *view, WebKitNavigationAction *action, gpointer) -> GtkWidget * {
        webkit_web_view_load_request(view, webkit_navigation_action_get_request(action));
        return nullptr;
    }), nullptr);
    // Without a window manager, a window only gets the keyboard when it asks for it.
    g_signal_connect(view, "button-press-event", G_CALLBACK(+[](GtkWidget *view, GdkEventButton *event, gpointer) -> gboolean {
        GdkWindow *window = gtk_widget_get_window(gtk_widget_get_toplevel(view));
        XSetInputFocus(GDK_WINDOW_XDISPLAY(window), GDK_WINDOW_XID(window), RevertToParent, event->time);
        return FALSE;
    }), nullptr);
    gtk_widget_realize(inst->window);
    // GTK would stop drawing until the window manager confirms each frame, which it doesn't for a child window.
    gdk_x11_window_set_frame_sync_enabled(gtk_widget_get_window(inst->window), FALSE);
    moveTo(*inst, 0, width, height);
    gtk_widget_show_all(inst->window);
    g_instances[id] = std::move(inst);
}

void run(const std::string &dir, std::promise<bool> ready) {
    // mpv needs the "C" number format, and GTK would replace Java's X11 error handler.
    gtk_disable_setlocale();
    gdk_set_allowed_backends("x11");
    gdk_threads_init();
    XErrorHandler errorHandler = XSetErrorHandler(nullptr);
    bool ok = gtk_init_check(nullptr, nullptr);
    XSetErrorHandler(errorHandler);
    if (ok) {
        gdk_threads_enter();
        g_hidden = gtk_window_new(GTK_WINDOW_POPUP);
        gtk_widget_realize(g_hidden);
        auto *data = webkit_website_data_manager_new("base-data-directory", dir.c_str(),
                                                     "base-cache-directory", (dir + "/cache").c_str(), nullptr);
        g_context = webkit_web_context_new_with_website_data_manager(data);
        g_cookies = webkit_website_data_manager_get_cookie_manager(data);
        webkit_cookie_manager_set_accept_policy(g_cookies, WEBKIT_COOKIE_POLICY_ACCEPT_ALWAYS);
        webkit_cookie_manager_set_persistent_storage(g_cookies, (dir + "/cookies.sqlite").c_str(),
                                                     WEBKIT_COOKIE_PERSISTENT_STORAGE_SQLITE);
        gdk_threads_leave();
    }
    ready.set_value(ok);
    while (ok && !g_quit) g_main_context_iteration(nullptr, TRUE);
    g_jvm->DetachCurrentThread();
}

} // namespace

#define BRIDGE(type, name) extern "C" JNIEXPORT type JNICALL Java_desktopand_webkit_NativeWebViewBridge_##name

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_jvm = vm;
    return JNI_VERSION_1_8;
}

BRIDGE(jboolean, nativeInit)(JNIEnv *env, jclass cls, jstring dir) {
    g_bridge = static_cast<jclass>(env->NewGlobalRef(cls));
    std::promise<bool> ready;
    auto result = ready.get_future();
    g_thread = std::thread(run, string(env, dir), std::move(ready));
    g_available = result.get();
    if (!g_available) g_thread.join();
    return g_available;
}

BRIDGE(jboolean, nativeCreate)(JNIEnv *, jclass, jlong id, jlong, jint width, jint height) {
    if (g_available) post([=] { create(id, width, height); });
    return g_available;
}

BRIDGE(void, nativeAttachWindow)(JNIEnv *, jclass, jlong id, jlong parent, jint width, jint height) {
    auto done = std::make_shared<std::promise<void>>();
    withInstance(id, [=](Instance &inst) {
        moveTo(inst, static_cast<Window>(parent), width, height);
        done->set_value();
    });
    // The Canvas is destroyed after detaching, together with any window still in it.
    if (!parent) done->get_future().wait_for(std::chrono::seconds(2));
}

BRIDGE(void, nativeSetBounds)(JNIEnv *, jclass, jlong id, jint width, jint height) {
    withInstance(id, [=](Instance &inst) {
        int scale = gtk_widget_get_scale_factor(inst.window);
        gtk_window_resize(GTK_WINDOW(inst.window), std::max(width / scale, 1), std::max(height / scale, 1));
    });
}

BRIDGE(void, nativeLoadUrl)(JNIEnv *env, jclass, jlong id, jstring jUrl, jstring jHeaders) {
    withInstance(id, [url = string(env, jUrl), headers = string(env, jHeaders)](Instance &inst) {
        inst.requested = url;
        if (auto response = requestFromJava(inst.id, url, "GET", headers)) {
            SoupMessageHeaders *list = soup_message_headers_new(SOUP_MESSAGE_HEADERS_RESPONSE);
            soup_headers_parse(("\r\n" + response->headers).c_str(), static_cast<int>(response->headers.size() + 2), list);
            GHashTable *params = nullptr;
            const char *type = soup_message_headers_get_content_type(list, &params);
            const char *charset = params ? static_cast<char *>(g_hash_table_lookup(params, "charset")) : nullptr;
            GBytes *body = g_bytes_new(response->body.data(), response->body.size());
            webkit_web_view_load_bytes(inst.view, body, type, charset, url.c_str());
            g_bytes_unref(body);
            if (params) g_hash_table_unref(params);
            soup_message_headers_unref(list);
            return;
        }
        WebKitURIRequest *request = webkit_uri_request_new(url.c_str());
        if (SoupMessageHeaders *list = webkit_uri_request_get_http_headers(request)) {
            for (size_t start = 0, end; (end = headers.find("\r\n", start)) != std::string::npos; start = end + 2) {
                size_t colon = headers.find(": ", start);
                if (colon < end) {
                    soup_message_headers_replace(list, headers.substr(start, colon - start).c_str(),
                                                 headers.substr(colon + 2, end - colon - 2).c_str());
                }
            }
        }
        webkit_web_view_load_request(inst.view, request);
        g_object_unref(request);
    });
}

BRIDGE(void, nativeLoadHtml)(JNIEnv *env, jclass, jlong id, jstring jHtml) {
    withInstance(id, [html = string(env, jHtml)](Instance &inst) { webkit_web_view_load_html(inst.view, html.c_str(), nullptr); });
}

BRIDGE(void, nativeSetUserAgent)(JNIEnv *env, jclass, jlong id, jstring jUa) {
    withInstance(id, [ua = string(env, jUa)](Instance &inst) {
        webkit_settings_set_user_agent(webkit_web_view_get_settings(inst.view), ua.c_str());
    });
}

BRIDGE(void, nativeAddDocumentScript)(JNIEnv *env, jclass, jlong id, jstring jScript) {
    withInstance(id, [source = string(env, jScript)](Instance &inst) {
        WebKitUserScript *script = webkit_user_script_new(source.c_str(), WEBKIT_USER_CONTENT_INJECT_ALL_FRAMES,
                                                          WEBKIT_USER_SCRIPT_INJECT_AT_DOCUMENT_START, nullptr, nullptr);
        webkit_user_content_manager_add_script(webkit_web_view_get_user_content_manager(inst.view), script);
        webkit_user_script_unref(script);
        webkit_web_view_evaluate_javascript(inst.view, source.c_str(), -1, nullptr, nullptr, nullptr, nullptr, nullptr);
    });
}

BRIDGE(void, nativeEvaluateJs)(JNIEnv *env, jclass, jlong id, jlong callback, jstring jScript) {
    withInstance(id, [callback, script = string(env, jScript)](Instance &inst) {
        webkit_web_view_evaluate_javascript(inst.view, script.c_str(), -1, nullptr, nullptr, nullptr,
            [](GObject *view, GAsyncResult *result, gpointer callback) {
                JSCValue *value = webkit_web_view_evaluate_javascript_finish(WEBKIT_WEB_VIEW(view), result, nullptr);
                char *json = value ? jsc_value_to_json(value, 0) : nullptr;
                callVoid("onEvalResult", "(JLjava/lang/String;)V", reinterpret_cast<jlong>(callback),
                         json ? static_cast<const char *>(json) : "null");
                g_free(json);
                if (value) g_object_unref(value);
            }, reinterpret_cast<gpointer>(callback));
    });
}

BRIDGE(void, nativeGoBack)(JNIEnv *, jclass, jlong id) {
    withInstance(id, [](Instance &inst) { webkit_web_view_go_back(inst.view); });
}

BRIDGE(void, nativeGoForward)(JNIEnv *, jclass, jlong id) {
    withInstance(id, [](Instance &inst) { webkit_web_view_go_forward(inst.view); });
}

BRIDGE(void, nativeReload)(JNIEnv *, jclass, jlong id) {
    withInstance(id, [](Instance &inst) { webkit_web_view_reload(inst.view); });
}

BRIDGE(void, nativeStopLoading)(JNIEnv *, jclass, jlong id) {
    withInstance(id, [](Instance &inst) { webkit_web_view_stop_loading(inst.view); });
}

BRIDGE(void, nativeDestroy)(JNIEnv *, jclass, jlong id) {
    withInstance(id, [id](Instance &inst) {
        const char *current = webkit_web_view_get_uri(inst.view);
        std::string uri = current ? current : "";
        auto cleanup = [id]() {
            if (auto it = g_instances.find(id); it != g_instances.end()) {
                Instance &target = *it->second;
                g_signal_handlers_disconnect_by_data(target.view, &target);
                g_signal_handlers_disconnect_by_data(webkit_web_view_get_back_forward_list(target.view), &target);
                gtk_widget_destroy(target.window);
                g_instances.erase(it);
            }
        };
        if (uri.rfind("http://", 0) == 0 || uri.rfind("https://", 0) == 0) {
            gtk_widget_hide(inst.window);
            importCookies(uri, cleanup);
        } else {
            cleanup();
        }
    });
}

BRIDGE(void, nativeSetCookie)(JNIEnv *env, jclass, jstring jName, jstring jValue, jstring jDomain, jstring jPath,
                              jboolean secure, jboolean httpOnly) {
    post([name = string(env, jName), value = string(env, jValue), domain = string(env, jDomain),
          path = string(env, jPath), secure, httpOnly, remove = !jValue] {
        SoupCookie *cookie = soup_cookie_new(name.c_str(), value.c_str(), domain.c_str(), path.empty() ? "/" : path.c_str(), -1);
        soup_cookie_set_secure(cookie, secure);
        soup_cookie_set_http_only(cookie, httpOnly);
        if (remove) webkit_cookie_manager_delete_cookie(g_cookies, cookie, nullptr, nullptr, nullptr);
        else webkit_cookie_manager_add_cookie(g_cookies, cookie, nullptr, nullptr, nullptr);
        soup_cookie_free(cookie);
    });
}

BRIDGE(void, nativeSyncCookies)(JNIEnv *env, jclass, jstring jUrl) {
    std::string url = string(env, jUrl);
    if (std::this_thread::get_id() == g_thread.get_id()) {
        importCookies(url);
        return;
    }
    auto done = std::make_shared<std::promise<void>>();
    auto fut = done->get_future();
    post([url = std::move(url), done]() {
        importCookies(url, [done]() { done->set_value(); });
    });
    fut.wait_for(std::chrono::milliseconds(500));
}

BRIDGE(void, nativeRemoveAllCookies)(JNIEnv *, jclass) {
    post([] {
        webkit_website_data_manager_clear(webkit_web_context_get_website_data_manager(g_context),
                                          WEBKIT_WEBSITE_DATA_COOKIES, 0, nullptr, nullptr, nullptr);
    });
}

BRIDGE(void, nativeShutdown)(JNIEnv *, jclass) {
    post([] { g_quit = true; });
    if (g_thread.joinable()) g_thread.join();
}
