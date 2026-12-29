package android.webkit;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.util.AttributeSet;
import android.view.View;
import desktopand.webkit.JavascriptBridge;
import desktopand.webkit.NativeWebViewBridge;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/**
 * Desktop Android runtime leaf: WebView backed by chimahon_webview_jni
 * (Microsoft Edge WebView2 on Windows, WebKitGTK on Linux). Starts headless on
 * a hidden message window so background CloudflareInterceptor and extensions
 * work without UI, and reparents onto an AWT Canvas HWND when mounted in AndroidView.
 */
public class WebView extends View {
    public class WebViewTransport {
        private WebView webView;
        public synchronized void setWebView(WebView webview) { this.webView = webview; }
        public synchronized WebView getWebView() { return webView; }
    }

    private final WebSettings settings = new WebSettings();
    private final JavascriptBridge jsBridge = new JavascriptBridge();
    private final long nativeId;
    private volatile WebViewClient webViewClient;
    private volatile WebChromeClient webChromeClient;
    private volatile String url;
    private volatile String originalUrl;
    private volatile String title = "";
    private volatile WebResourceResponse baseUrlData;
    private volatile String baseUrl;
    private volatile boolean canGoBackFlag;
    private volatile boolean canGoForwardFlag;
    private volatile boolean destroyed;

    public WebView(Context context) {
        this(context, null, 0);
    }

    public WebView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public WebView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        File userDataDir = context != null && context.getFilesDir() != null
                ? new File(context.getFilesDir(), "webview2")
                : new File(System.getProperty("user.home", "."), ".chimahon-desktop/webview2");
        this.nativeId = NativeWebViewBridge.create(this, userDataDir);
        this.settings.setUserAgentListener(ua -> {
            if (!destroyed && nativeId > 0) {
                NativeWebViewBridge.setUserAgent(nativeId, ua);
            }
        });
    }

    public static PackageInfo getCurrentWebViewPackage() {
        PackageInfo info = new PackageInfo();
        info.packageName = "com.microsoft.webview2";
        info.versionName = "WebView2";
        return info;
    }

    public static ClassLoader getWebViewClassLoader() {
        return WebView.class.getClassLoader();
    }

    public static void setDataDirectorySuffix(String suffix) { }

    public static void setWebContentsDebuggingEnabled(boolean enabled) { }

    public JavascriptBridge getJavascriptBridge() {
        return jsBridge;
    }

    public void attachNativeWindow(long hwnd, int width, int height) {
        if (!destroyed && nativeId > 0) {
            NativeWebViewBridge.attachWindow(nativeId, hwnd, width, height);
        }
    }

    public void resizeNativeWindow(int width, int height) {
        if (!destroyed && nativeId > 0) {
            NativeWebViewBridge.setBounds(nativeId, width, height);
        }
    }

    public void detachNativeWindow() {
        if (!destroyed && nativeId > 0) {
            NativeWebViewBridge.attachWindow(nativeId, 0L, 1024, 768);
        }
    }

    public WebSettings getSettings() { return settings; }
    public void setWebViewClient(WebViewClient client) { this.webViewClient = client; }
    public WebViewClient getWebViewClient() { return webViewClient; }
    public void setWebChromeClient(WebChromeClient client) { this.webChromeClient = client; }
    public WebChromeClient getWebChromeClient() { return webChromeClient; }

    public void loadUrl(String url) {
        loadUrl(url, null);
    }

    public void loadUrl(String url, Map<String, String> additionalHttpHeaders) {
        if (destroyed || url == null) return;
        this.baseUrlData = null;
        this.url = url;
        if (this.originalUrl == null) this.originalUrl = url;
        if (nativeId > 0) {
            NativeWebViewBridge.loadUrl(nativeId, url, additionalHttpHeaders);
        }
    }

    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        if (destroyed) return;
        this.url = baseUrl;
        if (this.originalUrl == null) this.originalUrl = baseUrl;
        if (nativeId <= 0 || data == null) return;
        if (baseUrl != null && baseUrl.startsWith("http")) {
            this.baseUrl = withoutFragment(baseUrl);
            this.baseUrlData = new WebResourceResponse(mimeType != null ? mimeType : "text/html", "utf-8",
                    new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
            NativeWebViewBridge.loadUrl(nativeId, baseUrl, null);
        } else {
            this.baseUrlData = null;
            NativeWebViewBridge.loadHtml(nativeId, data);
        }
    }

    /** The page passed to loadDataWithBaseURL, served once in place of its base address. */
    public WebResourceResponse getBaseUrlData(String requestUrl) {
        WebResourceResponse data = baseUrlData;
        if (data == null || !withoutFragment(requestUrl).equals(baseUrl)) return null;
        baseUrlData = null;
        return data;
    }

    private static String withoutFragment(String url) {
        String result = url.split("#", 2)[0];
        return result.endsWith("/") ? result.substring(0, result.length() - 1) : result;
    }

    public String getUrl() { return url; }
    public String getOriginalUrl() { return originalUrl != null ? originalUrl : url; }
    public String getTitle() { return title; }
    public boolean canGoBack() { return canGoBackFlag; }
    public void goBack() { if (!destroyed && nativeId > 0) NativeWebViewBridge.goBack(nativeId); }
    public boolean canGoForward() { return canGoForwardFlag; }
    public void goForward() { if (!destroyed && nativeId > 0) NativeWebViewBridge.goForward(nativeId); }
    public void reload() { if (!destroyed && nativeId > 0) NativeWebViewBridge.reload(nativeId); }
    public void stopLoading() { if (!destroyed && nativeId > 0) NativeWebViewBridge.stopLoading(nativeId); }
    public void clearCache(boolean includeDiskFiles) { }
    public void clearFormData() { }
    public void clearHistory() { }
    public void clearSslPreferences() { }

    public void addJavascriptInterface(Object object, String name) {
        if (destroyed || object == null || name == null) return;
        String script = jsBridge.add(name, object);
        if (nativeId > 0) {
            NativeWebViewBridge.addDocumentScript(nativeId, script);
        }
    }

    public void removeJavascriptInterface(String name) {
        if (name != null) jsBridge.remove(name);
    }

    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        if (destroyed || nativeId <= 0 || script == null) {
            if (resultCallback != null) resultCallback.onReceiveValue("null");
            return;
        }
        NativeWebViewBridge.evaluateJs(nativeId, script, resultCallback);
    }

    public void onPause() { }
    public void onResume() { }
    public void pauseTimers() { }
    public void resumeTimers() { }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        if (nativeId > 0) {
            NativeWebViewBridge.destroy(nativeId);
        }
    }

    protected void onScrollChanged(int l, int t, int oldl, int oldt) { }

    // ---- Native event dispatchers ----

    public boolean dispatchNavigationStarting(String navUrl, boolean isRedirect) {
        if (destroyed) return true;
        WebViewClient client = this.webViewClient;
        if (client != null && navUrl != null) {
            WebResourceRequest req = new WebResourceRequest() {
                @Override public Uri getUrl() { return Uri.parse(navUrl); }
                @Override public boolean isForMainFrame() { return true; }
                @Override public boolean isRedirect() { return isRedirect; }
                @Override public boolean hasGesture() { return true; }
                @Override public String getMethod() { return "GET"; }
                @Override public Map<String, String> getRequestHeaders() { return Collections.emptyMap(); }
            };
            if (client.shouldOverrideUrlLoading(this, req) || client.shouldOverrideUrlLoading(this, navUrl)) {
                return true;
            }
            this.url = navUrl;
            client.onPageStarted(this, navUrl, null);
            WebChromeClient chrome = this.webChromeClient;
            if (chrome != null) chrome.onProgressChanged(this, 10);
        } else if (navUrl != null) {
            this.url = navUrl;
        }
        return false;
    }

    public void dispatchNavigationCompleted(String navUrl, boolean success, int errorStatus, int httpStatus) {
        if (destroyed) return;
        if (navUrl != null && !navUrl.isEmpty()) this.url = navUrl;
        WebChromeClient chrome = this.webChromeClient;
        if (chrome != null) chrome.onProgressChanged(this, 100);
        WebViewClient client = this.webViewClient;
        if (client != null) {
            if (httpStatus >= 400) {
                client.onReceivedHttpError(this, mainFrameRequest(this.url),
                        new WebResourceResponse("text/html", null, httpStatus, "", Collections.emptyMap(), null));
            }
            client.onPageFinished(this, this.url);
            if (!success && httpStatus < 400 && this.url != null) {
                WebResourceError err = new WebResourceError() {
                    @Override public int getErrorCode() { return errorStatus; }
                    @Override public CharSequence getDescription() { return "WebView error " + errorStatus; }
                };
                client.onReceivedError(this, mainFrameRequest(this.url), err);
            }
        }
    }

    private static WebResourceRequest mainFrameRequest(String url) {
        return new WebResourceRequest() {
            @Override public Uri getUrl() { return Uri.parse(url); }
            @Override public boolean isForMainFrame() { return true; }
            @Override public boolean isRedirect() { return false; }
            @Override public boolean hasGesture() { return false; }
            @Override public String getMethod() { return "GET"; }
            @Override public Map<String, String> getRequestHeaders() { return Collections.emptyMap(); }
        };
    }

    public void dispatchTitleChanged(String newTitle) {
        if (destroyed) return;
        this.title = newTitle != null ? newTitle : "";
        WebChromeClient chrome = this.webChromeClient;
        if (chrome != null) chrome.onReceivedTitle(this, this.title);
    }

    public void dispatchUrlChanged(String newUrl) {
        if (destroyed || newUrl == null) return;
        this.url = newUrl;
        WebViewClient client = this.webViewClient;
        if (client != null) client.doUpdateVisitedHistory(this, newUrl, false);
    }

    public void dispatchHistoryChanged(boolean canBack, boolean canForward) {
        this.canGoBackFlag = canBack;
        this.canGoForwardFlag = canForward;
    }
}
