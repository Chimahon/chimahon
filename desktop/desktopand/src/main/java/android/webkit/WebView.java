package android.webkit;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.util.AttributeSet;
import android.view.View;
import java.util.Map;

/** Desktop Android runtime leaf: WebView container surface. */
public class WebView extends View {
    public class WebViewTransport {
        private WebView webView;
        public synchronized void setWebView(WebView webview) { this.webView = webview; }
        public synchronized WebView getWebView() { return webView; }
    }

    private final WebSettings settings = new WebSettings();
    private WebViewClient webViewClient;
    private WebChromeClient webChromeClient;
    private String url;

    public WebView(Context context) {
        super(context);
    }

    public WebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WebView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public static PackageInfo getCurrentWebViewPackage() {
        return null;
    }

    public static void setDataDirectorySuffix(String suffix) { }

    public static void setWebContentsDebuggingEnabled(boolean enabled) { }

    public WebSettings getSettings() { return settings; }
    public void setWebViewClient(WebViewClient client) { this.webViewClient = client; }
    public WebViewClient getWebViewClient() { return webViewClient; }
    public void setWebChromeClient(WebChromeClient client) { this.webChromeClient = client; }
    public WebChromeClient getWebChromeClient() { return webChromeClient; }

    public void loadUrl(String url) {
        this.url = url;
    }

    public void loadUrl(String url, Map<String, String> additionalHttpHeaders) {
        this.url = url;
    }

    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        this.url = baseUrl;
    }

    public String getUrl() { return url; }
    public String getOriginalUrl() { return url; }
    public String getTitle() { return ""; }
    public boolean canGoBack() { return false; }
    public void goBack() { }
    public boolean canGoForward() { return false; }
    public void goForward() { }
    public void reload() { }
    public void stopLoading() { }
    public void clearCache(boolean includeDiskFiles) { }
    public void clearFormData() { }
    public void clearHistory() { }
    public void clearSslPreferences() { }
    public void addJavascriptInterface(Object object, String name) { }
    public void removeJavascriptInterface(String name) { }
    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        if (resultCallback != null) resultCallback.onReceiveValue("null");
    }
    public void onPause() { }
    public void onResume() { }
    public void pauseTimers() { }
    public void resumeTimers() { }
    public void destroy() { }

    protected void onScrollChanged(int l, int t, int oldl, int oldt) { }
}
