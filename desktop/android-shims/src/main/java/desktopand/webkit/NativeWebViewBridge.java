package desktopand.webkit;

import android.net.Uri;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * JNI bridge to chimahon_webview_jni (Microsoft Edge WebView2 on Windows,
 * WebKitGTK on Linux). Keeps the desktop bundle lightweight (~150 KB, zero
 * bundled Chromium download).
 */
public final class NativeWebViewBridge {
    private static final String TAG = "NativeWebView";
    private static final AtomicBoolean LOAD_ATTEMPTED = new AtomicBoolean(false);
    private static volatile boolean AVAILABLE = false;
    private static final AtomicBoolean PENDING_COOKIE_SYNC = new AtomicBoolean(false);
    private static final AtomicLong NEXT_ID = new AtomicLong(1L);
    private static final AtomicLong NEXT_EVAL_ID = new AtomicLong(1L);
    private static final Map<Long, WebView> INSTANCES = new ConcurrentHashMap<>();
    private static final Map<Long, ValueCallback<String>> EVAL_CALLBACKS = new ConcurrentHashMap<>();

    private NativeWebViewBridge() {}

    public static boolean ensureInitialized(File userDataDir) {
        if (LOAD_ATTEMPTED.compareAndSet(false, true)) {
            try {
                System.loadLibrary("chimahon_webview_jni");
                if (userDataDir != null) userDataDir.mkdirs();
                AVAILABLE = nativeInit(userDataDir != null ? userDataDir.getAbsolutePath() : "");
                if (AVAILABLE) {
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                        try { nativeShutdown(); } catch (Throwable ignored) {}
                    }, "chimahon-webview-shutdown"));
                    CookieManager.getInstance().exportToNative();
                }
            } catch (Throwable t) {
                Log.w(TAG, "Native WebView unavailable: " + t.getMessage());
                AVAILABLE = false;
            }
        }
        return AVAILABLE;
    }

    /** False on Linux without WebKitGTK, which the library links to. */
    public static boolean isInstalled() {
        try {
            System.loadLibrary("chimahon_webview_jni");
            return true;
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static long create(WebView view, File userDataDir) {
        if (!ensureInitialized(userDataDir)) return 0L;
        long id = NEXT_ID.getAndIncrement();
        INSTANCES.put(id, view);
        if (!nativeCreate(id, 0L, 1024, 768)) {
            INSTANCES.remove(id);
            return 0L;
        }
        return id;
    }

    public static void attachWindow(long id, long hwnd, int width, int height) {
        if (id > 0 && AVAILABLE) nativeAttachWindow(id, hwnd, width, height);
    }

    public static void setBounds(long id, int width, int height) {
        if (id > 0 && AVAILABLE) nativeSetBounds(id, width, height);
    }

    public static void loadUrl(long id, String url, Map<String, String> headers) {
        if (id <= 0 || !AVAILABLE || url == null) return;
        StringBuilder hdrs = new StringBuilder();
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    hdrs.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
        }
        nativeLoadUrl(id, url, hdrs.toString());
    }

    public static void loadHtml(long id, String html) {
        if (id > 0 && AVAILABLE && html != null) nativeLoadHtml(id, html);
    }

    public static void setUserAgent(long id, String ua) {
        if (id > 0 && AVAILABLE && ua != null) nativeSetUserAgent(id, ua);
    }

    public static void addDocumentScript(long id, String script) {
        if (id > 0 && AVAILABLE && script != null) nativeAddDocumentScript(id, script);
    }

    public static void evaluateJs(long id, String script, ValueCallback<String> callback) {
        if (id <= 0 || !AVAILABLE || script == null) {
            if (callback != null) callback.onReceiveValue("null");
            return;
        }
        long cbId = NEXT_EVAL_ID.getAndIncrement();
        if (callback != null) EVAL_CALLBACKS.put(cbId, callback);
        nativeEvaluateJs(id, cbId, script);
    }

    public static void goBack(long id) { if (id > 0 && AVAILABLE) nativeGoBack(id); }
    public static void goForward(long id) { if (id > 0 && AVAILABLE) nativeGoForward(id); }
    public static void reload(long id) { if (id > 0 && AVAILABLE) nativeReload(id); }
    public static void stopLoading(long id) { if (id > 0 && AVAILABLE) nativeStopLoading(id); }

    public static void destroy(long id) {
        INSTANCES.remove(id);
        if (id > 0 && AVAILABLE) {
            PENDING_COOKIE_SYNC.set(true);
            nativeDestroy(id);
        }
    }

    /** Deletes the cookie if the value is null. */
    public static void setCookie(String name, String value, String domain, String path, boolean secure, boolean httpOnly) {
        if (AVAILABLE) nativeSetCookie(name, value, domain, path, secure, httpOnly);
    }

    public static void syncCookies(String url) {
        if (AVAILABLE) nativeSyncCookies(url == null ? "" : url);
    }

    /**
     * Ensures cookies updated in a recently closed WebView have finished syncing into
     * CookieManager before background HTTP requests read them. Skips blocking on AWT EDT.
     */
    public static void syncIfPending(String url) {
        if (!AVAILABLE || url == null || url.isEmpty()) return;
        if (!PENDING_COOKIE_SYNC.get()) return;
        try {
            if (java.awt.EventQueue.isDispatchThread()) return;
        } catch (Throwable ignored) {}
        if (PENDING_COOKIE_SYNC.compareAndSet(true, false)) {
            nativeSyncCookies(url);
        }
    }

    public static void removeAllCookies() {
        if (AVAILABLE) nativeRemoveAllCookies();
    }

    // ---- Callbacks invoked from native code ----

    public static boolean onNavigationStarting(long id, String url, boolean isRedirect) {
        WebView view = INSTANCES.get(id);
        if (view == null) return false;
        return view.dispatchNavigationStarting(url, isRedirect);
    }

    public static void onNavigationCompleted(long id, String url, boolean success, int errorStatus, int httpStatus) {
        WebView view = INSTANCES.get(id);
        if (view != null) view.dispatchNavigationCompleted(url, success, errorStatus, httpStatus);
    }

    public static void onTitleChanged(long id, String title) {
        WebView view = INSTANCES.get(id);
        if (view != null) view.dispatchTitleChanged(title);
    }

    public static void onUrlChanged(long id, String url) {
        WebView view = INSTANCES.get(id);
        if (view != null) view.dispatchUrlChanged(url);
    }

    public static void onHistoryChanged(long id, boolean canGoBack, boolean canGoForward) {
        WebView view = INSTANCES.get(id);
        if (view != null) view.dispatchHistoryChanged(canGoBack, canGoForward);
    }

    public static void onEvalResult(long callbackId, String result) {
        ValueCallback<String> cb = EVAL_CALLBACKS.remove(callbackId);
        if (cb != null) {
            try { cb.onReceiveValue(result); } catch (Throwable ignored) {}
        }
    }

    public static void onCookiesSnapshot(String json) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(json);
            CookieManager cm = CookieManager.getInstance();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject c = arr.optJSONObject(i);
                if (c == null) continue;
                String name = c.optString("name", "");
                String value = c.optString("value", "");
                String domain = c.optString("domain", "");
                String path = c.optString("path", "/");
                if (name.isEmpty() || domain.isEmpty()) continue;
                boolean secure = c.optBoolean("secure", false);
                boolean httpOnly = c.optBoolean("httpOnly", false);
                boolean isSession = c.optBoolean("session", true);
                long expires = c.optLong("expires", -1L);
                cm.importFromNative(name, value, domain, path, secure, httpOnly, expires, isSession);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to sync cookies snapshot: " + t.getMessage());
        }
    }

    public static Object[] onWebResourceRequested(
            long id, String url, String method, String rawHeaders, byte[] body) {
        WebView view = INSTANCES.get(id);
        if (view == null || url == null) return null;

        JavascriptBridge jsBridge = view.getJavascriptBridge();
        if (jsBridge != null && url.equals(jsBridge.url)) {
            String reqStr = body != null ? new String(body, StandardCharsets.UTF_8) : "";
            return packResponse(jsBridge.call(reqStr));
        }

        WebResourceResponse data = view.getBaseUrlData(url);
        if (data != null) return packResponse(data);

        WebViewClient client = view.getWebViewClient();
        if (client == null) return null;

        Map<String, String> headers = parseHeaders(rawHeaders);
        WebResourceRequest req = new WebResourceRequest() {
            @Override public Uri getUrl() { return Uri.parse(url); }
            @Override public boolean isForMainFrame() { return url.equals(view.getUrl()); }
            @Override public boolean isRedirect() { return false; }
            @Override public boolean hasGesture() { return false; }
            @Override public String getMethod() { return method != null ? method : "GET"; }
            @Override public Map<String, String> getRequestHeaders() { return headers; }
        };
        try {
            WebResourceResponse resp = client.shouldInterceptRequest(view, req);
            return resp != null ? packResponse(resp) : null;
        } catch (Throwable t) {
            Log.w(TAG, "shouldInterceptRequest failed: " + t.getMessage());
            return null;
        }
    }

    private static Map<String, String> parseHeaders(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        for (String line : raw.split("\n")) {
            int sep = line.indexOf(':');
            if (sep > 0) {
                map.put(line.substring(0, sep).trim(), line.substring(sep + 1).trim());
            }
        }
        return map;
    }

    private static Object[] packResponse(WebResourceResponse resp) {
        int status = resp.getStatusCode();
        if (status <= 0) status = 200;
        String reason = resp.getReasonPhrase();
        if (reason == null || reason.isEmpty()) reason = "OK";
        StringBuilder hdrs = new StringBuilder();
        String mime = resp.getMimeType();
        if (mime != null && !mime.isEmpty()) {
            hdrs.append("Content-Type: ").append(mime);
            String enc = resp.getEncoding();
            if (enc != null && !enc.isEmpty()) hdrs.append("; charset=").append(enc);
            hdrs.append("\r\n");
        }
        Map<String, String> extra = resp.getResponseHeaders();
        if (extra != null) {
            for (Map.Entry<String, String> e : extra.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    hdrs.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
        }
        byte[] data = readAll(resp.getData());
        return new Object[]{Integer.valueOf(status), reason, hdrs.toString(), data};
    }

    private static byte[] readAll(InputStream in) {
        if (in == null) return new byte[0];
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable ignored) {
            return new byte[0];
        }
    }

    private static native boolean nativeInit(String userDataDir);
    private static native boolean nativeCreate(long id, long initialHwnd, int width, int height);
    private static native void nativeAttachWindow(long id, long hwnd, int width, int height);
    private static native void nativeSetBounds(long id, int width, int height);
    private static native void nativeLoadUrl(long id, String url, String headers);
    private static native void nativeLoadHtml(long id, String html);
    private static native void nativeSetUserAgent(long id, String userAgent);
    private static native void nativeAddDocumentScript(long id, String script);
    private static native void nativeEvaluateJs(long id, long callbackId, String script);
    private static native void nativeGoBack(long id);
    private static native void nativeGoForward(long id);
    private static native void nativeReload(long id);
    private static native void nativeStopLoading(long id);
    private static native void nativeDestroy(long id);
    private static native void nativeSetCookie(String name, String value, String domain, String path, boolean secure, boolean httpOnly);
    private static native void nativeSyncCookies(String url);
    private static native void nativeRemoveAllCookies();
    private static native void nativeShutdown();
}
