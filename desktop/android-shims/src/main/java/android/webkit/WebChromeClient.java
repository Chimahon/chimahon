package android.webkit;

import android.os.Message;

/** Desktop Android runtime leaf: WebChromeClient. */
public class WebChromeClient {
    public WebChromeClient() { }

    public void onProgressChanged(WebView view, int newProgress) { }
    public void onReceivedTitle(WebView view, String title) { }
    public boolean onConsoleMessage(ConsoleMessage consoleMessage) { return false; }
    public boolean onJsAlert(WebView view, String url, String message, JsResult result) { return false; }
    public boolean onJsConfirm(WebView view, String url, String message, JsResult result) { return false; }
    public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) { return false; }
}
