package android.webkit;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.AttributeSet;
import android.view.View;
import desktopand.webkit.Chromium;
import desktopand.webkit.JavascriptBridge;
import desktopand.webkit.ResponseHandler;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import okhttp3.Cookie;
import okhttp3.HttpUrl;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefDevToolsClient;
import org.cef.browser.CefFrame;
import org.cef.browser.OffscreenBrowser;
import org.cef.callback.CefJSDialogCallback;
import org.cef.handler.CefCookieAccessFilter;
import org.cef.handler.CefCookieAccessFilterAdapter;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.handler.CefResourceHandler;
import org.cef.handler.CefResourceRequestHandler;
import org.cef.handler.CefResourceRequestHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.network.CefCookie;
import org.cef.network.CefPostDataElement;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.cef.network.CefURLRequest;
import org.jetbrains.skia.ColorAlphaType;
import org.jetbrains.skia.ColorType;
import org.jetbrains.skia.Image;
import org.jetbrains.skia.ImageInfo;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Desktop Android runtime leaf: WebView showing an off-screen Chromium page.
 * The browser is created with the first page. As on Android, clients are
 * called on the main thread, except for shouldInterceptRequest.
 */
public class WebView extends View {
    public class WebViewTransport {
        private WebView webView;
        public synchronized void setWebView(WebView webview) { this.webView = webview; }
        public synchronized WebView getWebView() { return webView; }
    }

    /** Page size of views that are never shown, such as those solving a Cloudflare challenge. */
    private static final Rectangle DEFAULT_BOUNDS = new Rectangle(0, 0, 1280, 720);

    private final WebSettings settings = new WebSettings();
    private final JavascriptBridge bridge = new JavascriptBridge();
    private final Map<String, String> interfaceScripts = new HashMap<>();
    private final Map<String, CompletableFuture<String>> interfaceIds = new HashMap<>();

    private volatile WebViewClient webViewClient = new WebViewClient();
    private volatile WebChromeClient webChromeClient = new WebChromeClient();
    private volatile String url;
    private volatile String title = "";
    private volatile boolean canGoBack;
    private volatile boolean canGoForward;
    private volatile boolean destroyed;

    /** Completes with the browser once all earlier calls have been passed on to it. */
    private CompletableFuture<OffscreenBrowser> browser;
    private volatile Load load;

    private Image frame;
    private Image popupFrame;
    private volatile Rectangle popupBounds;

    /** A page requested by the app rather than by the previous page. */
    private static final class Load {
        final Map<String, String> headers;
        final WebResourceResponse data;
        volatile boolean started;
        volatile boolean requested;

        Load(Map<String, String> headers, WebResourceResponse data) {
            this.headers = headers;
            this.data = data;
        }
    }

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

    public static ClassLoader getWebViewClassLoader() { return WebView.class.getClassLoader(); }

    public static void setDataDirectorySuffix(String suffix) { }

    public static void setWebContentsDebuggingEnabled(boolean enabled) { }

    public WebSettings getSettings() { return settings; }

    public void setWebViewClient(WebViewClient client) {
        webViewClient = client != null ? client : new WebViewClient();
    }

    public WebViewClient getWebViewClient() { return webViewClient; }

    public void setWebChromeClient(WebChromeClient client) {
        webChromeClient = client != null ? client : new WebChromeClient();
    }

    public WebChromeClient getWebChromeClient() { return webChromeClient; }

    public void loadUrl(String url) {
        loadUrl(url, Map.of());
    }

    public void loadUrl(String url, Map<String, String> additionalHttpHeaders) {
        if (url.startsWith("javascript:")) evaluateJavascript(url.substring("javascript:".length()), null);
        else load(url, new Load(Map.copyOf(additionalHttpHeaders), null));
    }

    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
        String type = mimeType == null ? "text/html" : mimeType;
        if (baseUrl == null || !baseUrl.startsWith("http")) {
            load("data:" + type + ";charset=utf-8;base64," + Base64.getEncoder().encodeToString(bytes),
                    new Load(Map.of(), null));
        } else {
            load(baseUrl, new Load(Map.of(), new WebResourceResponse(type, "utf-8", new ByteArrayInputStream(bytes))));
        }
    }

    private void load(String url, Load load) {
        this.url = url;
        run(browser -> {
            this.load = load;
            String userAgent = settings.getUserAgentString();
            devTools(browser, "Emulation.setUserAgentOverride", json("userAgent",
                    userAgent.equals(WebSettings.getDefaultUserAgent(getContext())) ? "" : userAgent));
            browser.loadURL(url);
        });
        browser.exceptionally(error -> {
            reportError(new Request(url, "GET", Map.of(), true, false), error.getMessage());
            return null;
        });
    }

    private void reportError(WebResourceRequest request, String description) {
        post(() -> webViewClient.onReceivedError(this, request, new WebResourceError() {
            @Override
            public int getErrorCode() { return WebViewClient.ERROR_UNKNOWN; }

            @Override
            public CharSequence getDescription() { return description; }
        }));
    }

    public String getUrl() { return url; }
    public String getOriginalUrl() { return url; }
    public String getTitle() { return title; }
    public boolean canGoBack() { return canGoBack; }
    public void goBack() { runIfCreated(CefBrowser::goBack); }
    public boolean canGoForward() { return canGoForward; }
    public void goForward() { runIfCreated(CefBrowser::goForward); }
    public void reload() { runIfCreated(CefBrowser::reload); }
    public void stopLoading() { runIfCreated(CefBrowser::stopLoad); }
    public void clearCache(boolean includeDiskFiles) {
        runIfCreated(browser -> devTools(browser, "Network.clearBrowserCache", null));
    }
    public void clearFormData() { }
    public void clearHistory() { runIfCreated(browser -> devTools(browser, "Page.resetNavigationHistory", null)); }
    public void clearSslPreferences() { }

    public void addJavascriptInterface(Object object, String name) {
        removeJavascriptInterface(name);
        interfaceScripts.put(name, bridge.add(name, object));
        runIfCreated(browser -> install(browser, name));
    }

    public void removeJavascriptInterface(String name) {
        bridge.remove(name);
        interfaceScripts.remove(name);
        runIfCreated(browser -> {
            CompletableFuture<String> id = interfaceIds.remove(name);
            if (id != null) {
                id.thenAccept(result -> devTools(browser, "Page.removeScriptToEvaluateOnNewDocument", result));
            }
        });
    }

    private void install(OffscreenBrowser browser, String name) {
        String script = interfaceScripts.get(name);
        if (script == null || interfaceIds.containsKey(name)) return;
        // The page's content security policy would block the requests of the bridge.
        devTools(browser, "Page.setBypassCSP", "{\"enabled\":true}");
        interfaceIds.put(name, devTools(browser, "Page.addScriptToEvaluateOnNewDocument", json("source", script)));
    }

    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        run(browser -> devTools(browser, "Runtime.evaluate",
                "{\"returnByValue\":true,\"userGesture\":true,\"expression\":" + JSONObject.quote(script) + "}")
                .handle((result, error) -> error == null ? value(result) : "null")
                .thenAccept(value -> {
                    if (resultCallback != null) post(() -> resultCallback.onReceiveValue(value));
                }));
    }

    private static String value(String result) {
        try {
            JSONObject response = new JSONObject(result);
            Object value = response.has("exceptionDetails") ? null : response.getJSONObject("result").opt("value");
            return value instanceof String ? JSONObject.quote((String) value) : String.valueOf(value);
        } catch (JSONException e) {
            return "null";
        }
    }

    public void onPause() { }
    public void onResume() { }
    public void pauseTimers() { }
    public void resumeTimers() { }

    public void destroy() {
        runIfCreated(browser -> {
            destroyed = true;
            browser.setCloseAllowed();
            browser.getClient().dispose();
        });
    }

    protected void onScrollChanged(int l, int t, int oldl, int oldt) { }

    // --- browser ---

    private void run(Consumer<OffscreenBrowser> action) {
        synchronized (this) {
            if (browser == null || browser.isCompletedExceptionally()) {
                browser = Chromium
                        .start(getContext(), percent -> post(() -> webChromeClient.onProgressChanged(this, percent)))
                        .thenCompose(this::create);
            }
            browser = browser.thenApplyAsync(browser -> {
                if (destroyed) return browser;
                CookieManager.getInstance().takeChanges().forEach(cookie -> writeCookie(browser, cookie));
                action.accept(browser);
                return browser;
            }, SwingUtilities::invokeLater);
        }
    }

    private void runIfCreated(Consumer<OffscreenBrowser> action) {
        synchronized (this) {
            if (browser == null) return;
        }
        run(action);
    }

    private CompletableFuture<OffscreenBrowser> create(CefApp app) {
        CompletableFuture<OffscreenBrowser> created = new CompletableFuture<>();
        CefClient client = app.createClient();
        client.addLoadHandler(new LoadHandler(created));
        client.addDisplayHandler(new DisplayHandler());
        client.addRequestHandler(new RequestHandler());
        client.addJSDialogHandler(new DialogHandler());
        new OffscreenBrowser(client, new PageSurface()).createImmediately();
        return created.thenComposeAsync(browser -> {
            browser.getDevToolsClient().addEventListener(this::onDevToolsEvent);
            CompletableFuture<?> enabled = devTools(browser, "Page.enable", null);
            interfaceScripts.keySet().forEach(name -> install(browser, name));
            return CompletableFuture.allOf(interfaceIds.values().toArray(CompletableFuture[]::new))
                    .thenCombine(enabled, (installed, result) -> browser);
        }, SwingUtilities::invokeLater);
    }

    private static CompletableFuture<String> devTools(CefBrowser browser, String method, String parameters) {
        CefDevToolsClient client = browser.getDevToolsClient();
        return client == null
                ? CompletableFuture.failedFuture(new IllegalStateException("Browser is closed"))
                : client.executeDevToolsMethod(method, parameters);
    }

    private static String json(String key, String value) {
        return "{" + JSONObject.quote(key) + ":" + JSONObject.quote(value) + "}";
    }

    /** The cookie manager of JCEF loses cookies with an expiry date. */
    private static void writeCookie(CefBrowser browser, Cookie cookie) {
        try {
            JSONObject parameters = new JSONObject()
                    .put("name", cookie.name())
                    .put("value", cookie.value())
                    .put("url", CookieManager.url(cookie))
                    .put("path", cookie.path())
                    .put("secure", cookie.secure())
                    .put("httpOnly", cookie.httpOnly());
            if (!cookie.hostOnly()) parameters.put("domain", cookie.domain());
            if (cookie.persistent()) parameters.put("expires", Math.max(cookie.expiresAt() / 1000, 1));
            devTools(browser, "Network.setCookie", parameters.toString());
        } catch (JSONException e) {
            android.util.Log.e("WebView", "Cannot write cookie", e);
        }
    }

    private static CompletableFuture<Void> readCookies(CefBrowser browser, String url) {
        HttpUrl httpUrl = HttpUrl.parse(url);
        if (httpUrl == null) return CompletableFuture.completedFuture(null);
        return devTools(browser, "Network.getCookies", "{\"urls\":[" + JSONObject.quote(url) + "]}")
                .thenAccept(result -> {
                    try {
                        JSONArray array = new JSONObject(result).getJSONArray("cookies");
                        List<Cookie> cookies = new ArrayList<>();
                        for (int i = 0; i < array.length(); i++) cookies.add(cookie(array.getJSONObject(i)));
                        CookieManager.getInstance().update(httpUrl, cookies);
                    } catch (JSONException e) {
                        android.util.Log.e("WebView", "Cannot read cookies", e);
                    }
                })
                .exceptionally(error -> null);
    }

    private static Cookie cookie(JSONObject json) throws JSONException {
        String domain = json.getString("domain");
        Cookie.Builder cookie = new Cookie.Builder()
                .name(json.getString("name"))
                .value(json.getString("value"))
                .path(json.getString("path"));
        if (domain.startsWith(".")) cookie.domain(domain.substring(1));
        else cookie.hostOnlyDomain(domain);
        if (!json.optBoolean("session")) cookie.expiresAt((long) (json.getDouble("expires") * 1000));
        if (json.optBoolean("secure")) cookie.secure();
        if (json.optBoolean("httpOnly")) cookie.httpOnly();
        return cookie.build();
    }

    /** Runs the task on the main thread, where clients expect to be called, and waits for its result. */
    private static <T> T onMainThread(Callable<T> task, T fallback) {
        FutureTask<T> future = new FutureTask<>(task);
        try {
            if (SwingUtilities.isEventDispatchThread()) {
                future.run();
                return future.get();
            }
            SwingUtilities.invokeLater(future);
            return future.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            android.util.Log.e("WebView", "Client callback failed", e);
            return fallback;
        }
    }

    /** JCEF cancels the popups of off-screen browsers without asking, but DevTools still reports them. */
    private void onDevToolsEvent(String event, String parameters) {
        if (!event.equals("Page.windowOpen")) return;
        String target;
        boolean userGesture;
        try {
            JSONObject popup = new JSONObject(parameters);
            target = popup.getString("url");
            userGesture = popup.getBoolean("userGesture");
        } catch (JSONException e) {
            return;
        }
        post(() -> {
            if (!settings.supportMultipleWindows()) {
                loadUrl(target);
                return;
            }
            WebViewTransport transport = new WebViewTransport();
            Message message = Message.obtain(new Handler(Looper.getMainLooper(), result -> {
                if (transport.getWebView() != null) transport.getWebView().loadUrl(target);
                return true;
            }), 0, transport);
            webChromeClient.onCreateWindow(this, false, userGesture, message);
        });
    }

    private final class LoadHandler extends CefLoadHandlerAdapter {
        private final CompletableFuture<OffscreenBrowser> created;
        private boolean firstPage = true;

        LoadHandler(CompletableFuture<OffscreenBrowser> created) { this.created = created; }

        @Override
        public void onLoadingStateChange(CefBrowser browser, boolean isLoading, boolean back, boolean forward) {
            canGoBack = back && !firstPage;
            canGoForward = forward;
            WebView.this.post(() -> webChromeClient.onProgressChanged(WebView.this, isLoading ? 10 : 100));
        }

        @Override
        public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType transition) {
            if (load == null || !frame.isMain()) return;
            if (firstPage) devTools(browser, "Page.resetNavigationHistory", null);
            firstPage = false;
            String url = frame.getURL();
            WebView.this.url = url;
            WebView.this.post(() -> webViewClient.onPageStarted(WebView.this, url, null));
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int status) {
            created.complete((OffscreenBrowser) browser);
            if (load == null || !frame.isMain()) return;
            String url = frame.getURL();
            readCookies(browser, url)
                    .thenRun(() -> WebView.this.post(() -> webViewClient.onPageFinished(WebView.this, url)));
        }

        @Override
        public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode code, String text, String failedUrl) {
            if (code == ErrorCode.ERR_ABORTED) return;
            reportError(new Request(failedUrl, "GET", Map.of(), frame.isMain(), false), "net::" + code);
        }
    }

    private final class DisplayHandler extends CefDisplayHandlerAdapter {
        @Override
        public void onAddressChange(CefBrowser browser, CefFrame frame, String url) {
            if (load == null || !frame.isMain()) return;
            WebView.this.url = url;
            WebView.this.post(() -> webViewClient.doUpdateVisitedHistory(WebView.this, url, false));
        }

        @Override
        public void onTitleChange(CefBrowser browser, String title) {
            WebView.this.title = title;
            WebView.this.post(() -> webChromeClient.onReceivedTitle(WebView.this, title));
        }
    }

    private static final class DialogHandler extends CefJSDialogHandlerAdapter {
        @Override
        public boolean onJSDialog(CefBrowser browser, String origin, JSDialogType type, String message,
                String defaultPrompt, CefJSDialogCallback callback, BoolRef suppress) {
            suppress.set(true);
            return false;
        }
    }

    private final class RequestHandler extends CefRequestHandlerAdapter {
        @Override
        public boolean onBeforeBrowse(
                CefBrowser browser, CefFrame frame, CefRequest request, boolean userGesture, boolean isRedirect) {
            Load current = load;
            if (current == null || !frame.isMain()) return false;
            CefRequest.TransitionType transition = request.getTransitionType();
            boolean fromApp = !current.started && !isRedirect;
            current.started = true;
            if (fromApp || transition.isSet(CefRequest.TransitionFlags.TT_FORWARD_BACK_FLAG)
                    || transition.getSource() == CefRequest.TransitionType.TT_RELOAD.getValue()
                    || !"GET".equals(request.getMethod())) {
                return false;
            }
            WebResourceRequest webRequest = new Request(request, true, userGesture, isRedirect);
            return onMainThread(() -> webViewClient.shouldOverrideUrlLoading(WebView.this, webRequest), false);
        }

        @Override
        public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser, CefFrame frame,
                CefRequest request, boolean isNavigation, boolean isDownload, String initiator, BoolRef disableDefault) {
            return new ResourceHandler();
        }
    }

    /** Called on a browser thread. */
    private final class ResourceHandler extends CefResourceRequestHandlerAdapter {
        private final Set<String> cookieUrls = ConcurrentHashMap.newKeySet();

        @Override
        public CefCookieAccessFilter getCookieAccessFilter(CefBrowser browser, CefFrame frame, CefRequest request) {
            return new CefCookieAccessFilterAdapter() {
                @Override
                public boolean canSaveCookie(CefBrowser browser, CefFrame frame, CefRequest request,
                                             CefResponse response, CefCookie cookie) {
                    cookieUrls.add(request.getURL());
                    return true;
                }
            };
        }

        @Override
        public void onResourceLoadComplete(CefBrowser browser, CefFrame frame, CefRequest request,
                                           CefResponse response, CefURLRequest.Status status, long length) {
            cookieUrls.forEach(url -> readCookies(browser, url));
        }

        @Override
        public boolean onBeforeResourceLoad(CefBrowser browser, CefFrame frame, CefRequest request) {
            Load current = load;
            if (current != null && isMainFrame(request) && !current.requested) {
                current.requested = true;
                current.headers.forEach((name, value) -> {
                    if (name.equalsIgnoreCase("referer")) {
                        request.setReferrer(value, CefRequest.ReferrerPolicy.REFERRER_POLICY_NEVER_CLEAR_REFERRER);
                    } else {
                        request.setHeaderByName(name, value, true);
                    }
                });
            }
            return false;
        }

        @Override
        public CefResourceHandler getResourceHandler(CefBrowser browser, CefFrame frame, CefRequest request) {
            if (request.getURL().equals(bridge.url)) {
                String body = body(request);
                return new ResponseHandler(() -> bridge.call(body));
            }
            Load current = load;
            boolean mainFrame = isMainFrame(request);
            if (mainFrame && current != null && current.data != null && request.getURL().equals(url)) {
                return new ResponseHandler(() -> {
                    try {
                        current.data.getData().reset();
                    } catch (java.io.IOException ignored) {
                    }
                    return current.data;
                });
            }
            WebResourceResponse response = webViewClient
                    .shouldInterceptRequest(WebView.this, new Request(request, mainFrame, false, false));
            return response == null ? null : new ResponseHandler(() -> response);
        }

        @Override
        public boolean onResourceResponse(
                CefBrowser browser, CefFrame frame, CefRequest request, CefResponse response) {
            if (response.getStatus() >= 400) {
                WebResourceRequest webRequest = new Request(request, isMainFrame(request), false, false);
                Map<String, String> headers = new HashMap<>();
                response.getHeaderMap(headers);
                WebResourceResponse webResponse = new WebResourceResponse(
                        response.getMimeType(), null, response.getStatus(), response.getStatusText(), headers, null);
                WebView.this.post(
                        () -> webViewClient.onReceivedHttpError(WebView.this, webRequest, webResponse));
            }
            return false;
        }

        private boolean isMainFrame(CefRequest request) {
            return request.getResourceType() == CefRequest.ResourceType.RT_MAIN_FRAME;
        }

        private String body(CefRequest request) {
            if (request.getPostData() == null) return "";
            Vector<CefPostDataElement> elements = new Vector<>();
            request.getPostData().getElements(elements);
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
            for (CefPostDataElement element : elements) {
                byte[] bytes = new byte[element.getBytesCount()];
                element.getBytes(bytes.length, bytes);
                body.writeBytes(bytes);
            }
            return body.toString(StandardCharsets.UTF_8);
        }
    }

    private record Request(Uri getUrl, String getMethod, Map<String, String> getRequestHeaders,
                           boolean isForMainFrame, boolean hasGesture, boolean isRedirect)
            implements WebResourceRequest {
        Request(String url, String method, Map<String, String> headers, boolean mainFrame, boolean redirect) {
            this(Uri.parse(url), method, headers, mainFrame, false, redirect);
        }

        Request(CefRequest request, boolean mainFrame, boolean gesture, boolean redirect) {
            this(Uri.parse(request.getURL()), request.getMethod(), headers(request), mainFrame, gesture, redirect);
        }

        private static Map<String, String> headers(CefRequest request) {
            Map<String, String> headers = new HashMap<>();
            request.getHeaderMap(headers);
            if (!request.getReferrerURL().isEmpty()) headers.putIfAbsent("Referer", request.getReferrerURL());
            return headers;
        }
    }

    // --- display and input ---

    private double scale() { return getResources().getDisplayMetrics().density; }

    private final class PageSurface implements OffscreenBrowser.Surface {
        @Override
        public Rectangle bounds() {
            if (getWidth() == 0 || getHeight() == 0) return DEFAULT_BOUNDS;
            return new Rectangle((int) Math.ceil(getWidth() / scale()), (int) Math.ceil(getHeight() / scale()));
        }

        @Override
        public double scale() { return WebView.this.scale(); }

        @Override
        public void paint(boolean popup, ByteBuffer bgra, int width, int height) {
            if (getWidth() == 0) return;
            byte[] pixels = new byte[width * height * 4];
            bgra.get(pixels);
            Image image = Image.Companion.makeRaster(
                    new ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL), pixels, width * 4);
            SwingUtilities.invokeLater(() -> {
                Image previous = popup ? popupFrame : frame;
                if (popup) popupFrame = image;
                else frame = image;
                if (previous != null) previous.close();
                invalidate();
            });
        }

        @Override
        public void popup(Rectangle bounds) {
            popupBounds = bounds;
            SwingUtilities.invokeLater(WebView.this::invalidate);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(getDefaultSize(0, widthMeasureSpec), getDefaultSize(0, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        runIfCreated(OffscreenBrowser::resize);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (frame == null) return;
        canvas.skiaCanvas().drawImage(frame, 0, 0);
        Rectangle popup = popupBounds;
        if (popup == null || popupFrame == null) return;
        float x = (float) (popup.x * scale());
        float y = (float) (popup.y * scale());
        canvas.skiaCanvas().drawImage(popupFrame, x, y);
    }

    /** Desktop only: passes on a mouse event with a position in CSS pixels. */
    public void dispatchMouseEvent(MouseEvent event) {
        if (event.getID() == MouseEvent.MOUSE_PRESSED) {
            runIfCreated(browser -> browser.setFocus(true));
        }
        runIfCreated(browser -> browser.mouse(event));
    }

    /** Desktop only. */
    public void dispatchKeyEvent(KeyEvent event) {
        runIfCreated(browser -> browser.key(event));
    }
}
