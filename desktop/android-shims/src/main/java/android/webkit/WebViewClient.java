package android.webkit;

import android.graphics.Bitmap;

/** Desktop Android runtime leaf: WebViewClient. */
public class WebViewClient {
    public WebViewClient() { }

    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return false; }
    public boolean shouldOverrideUrlLoading(WebView view, String url) { return false; }
    public void onPageStarted(WebView view, String url, Bitmap favicon) { }
    public void onPageFinished(WebView view, String url) { }
    public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) { }
    public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) { }
    public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) { }
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) { return null; }
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) { return false; }
}
