package android.webkit;

import android.graphics.Bitmap;

/** Desktop Android runtime leaf: WebViewClient. */
public class WebViewClient {
    public static final int ERROR_UNKNOWN = -1;

    public WebViewClient() { }

    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return request != null && request.getUrl() != null && shouldOverrideUrlLoading(view, request.getUrl().toString());
    }
    public boolean shouldOverrideUrlLoading(WebView view, String url) { return false; }
    public void onPageStarted(WebView view, String url, Bitmap favicon) { }
    public void onPageFinished(WebView view, String url) { }
    public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) { }
    public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) { }
    public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) { }
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        return request != null && request.getUrl() != null ? shouldInterceptRequest(view, request.getUrl().toString()) : null;
    }
    public WebResourceResponse shouldInterceptRequest(WebView view, String url) { return null; }
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) { return false; }
}
