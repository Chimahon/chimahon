package android.webkit;

import desktopand.webkit.NativeWebViewBridge;
import java.net.HttpCookie;
import java.net.URI;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Desktop Android runtime leaf: an in-process cookie store with the
 * android.webkit.CookieManager surface Chimahon's AndroidCookieJar uses.
 * Cookies are keyed by domain/path like a browser cookie jar.
 *
 * Production replacement: a persistent desktop cookie store wired to the
 * desktop WebView/browser, or the app's own CookieJar implementation.
 */
public final class CookieManager {

    private static final CookieManager INSTANCE = new CookieManager();

    private final Map<String, List<HttpCookie>> cookies = new ConcurrentHashMap<>();
    private volatile boolean acceptCookies = true;

    private CookieManager() { }

    public static CookieManager getInstance() {
        return INSTANCE;
    }

    public void setAcceptCookie(boolean accept) {
        this.acceptCookies = accept;
    }

    public boolean acceptCookie() {
        return acceptCookies;
    }

    private volatile boolean acceptThirdParty = true;

    public void setAcceptThirdPartyCookies(WebView webview, boolean accept) {
        this.acceptThirdParty = accept;
    }

    public boolean acceptThirdPartyCookies(WebView webview) {
        return acceptThirdParty;
    }

    public void setCookie(String url, String value) {
        setCookie(url, value, null);
    }

    public void setCookie(String url, String value, ValueCallback<Boolean> callback) {
        boolean ok = putLocalCookie(url, value, true);
        if (callback != null) callback.onReceiveValue(ok);
    }

    /** Called by NativeWebViewBridge when importing cookies from WebView2 without looping back. */
    public void importFromNative(String url, String value) {
        putLocalCookie(url, value, false);
    }

    /** Called by NativeWebViewBridge once WebView2 runs, for the cookies set before that. */
    public void exportToNative() {
        for (List<HttpCookie> list : cookies.values()) {
            synchronized (list) {
                list.forEach(CookieManager::exportToNative);
            }
        }
    }

    private static void exportToNative(HttpCookie cookie) {
        NativeWebViewBridge.setCookie(
                cookie.getName(),
                cookie.getMaxAge() == 0 ? null : cookie.getValue(),
                cookie.getDomain(),
                cookie.getPath(),
                cookie.getSecure(),
                cookie.isHttpOnly());
    }

    private boolean putLocalCookie(String url, String value, boolean pushToNative) {
        boolean ok = false;
        try {
            if (acceptCookies && url != null && value != null) {
                URI uri = URI.create(url);
                List<HttpCookie> parsed = HttpCookie.parse(value);
                if (!parsed.isEmpty()) {
                    HttpCookie cookie = parsed.get(0);
                    if (cookie.getDomain() == null) cookie.setDomain(uri.getHost());
                    if (cookie.getPath() == null) {
                        String path = uri.getPath();
                        cookie.setPath(path == null || path.isEmpty() ? "/" : path);
                    }
                    String key = key(cookie);
                    List<HttpCookie> list = cookies.computeIfAbsent(key, k -> new ArrayList<>());
                    synchronized (list) {
                        list.removeIf(c -> c.getName().equals(cookie.getName())
                            && eq(c.getPath(), cookie.getPath()));
                        if (cookie.getMaxAge() != 0) list.add(cookie);
                    }
                    if (pushToNative && cookie.getDomain() != null) {
                        exportToNative(cookie);
                    }
                    ok = true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return ok;
    }

    public String getCookie(String url) {
        if (!acceptCookies || url == null) return null;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            String path = uri.getPath();
            if (path == null || path.isEmpty()) path = "/";
            List<String> pairs = new ArrayList<>();
            for (Map.Entry<String, List<HttpCookie>> entry : cookies.entrySet()) {
                List<HttpCookie> list = entry.getValue();
                synchronized (list) {
                    Iterator<HttpCookie> it = list.iterator();
                    while (it.hasNext()) {
                        HttpCookie cookie = it.next();
                        if (cookie.hasExpired()) {
                            it.remove();
                            continue;
                        }
                        if (domainMatches(host, cookie.getDomain()) && pathMatches(path, cookie.getPath())) {
                            pairs.add(cookie.getName() + "=" + cookie.getValue());
                        }
                    }
                }
            }
            return pairs.isEmpty() ? null : String.join("; ", pairs);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public void removeAllCookies(ValueCallback<Boolean> callback) {
        cookies.clear();
        NativeWebViewBridge.removeAllCookies();
        if (callback != null) callback.onReceiveValue(true);
    }

    public void removeSessionCookies(ValueCallback<Boolean> callback) {
        for (List<HttpCookie> list : cookies.values()) {
            synchronized (list) {
                list.removeIf(c -> c.getMaxAge() == -1);
            }
        }
        if (callback != null) callback.onReceiveValue(true);
    }

    public void flush() {
        // In-memory store has nothing to flush.
    }

    public boolean hasCookies() {
        for (List<HttpCookie> list : cookies.values()) {
            synchronized (list) {
                if (!list.isEmpty()) return true;
            }
        }
        return false;
    }

    private static String key(HttpCookie cookie) {
        return (cookie.getDomain() == null ? "" : cookie.getDomain().toLowerCase())
            + "|" + (cookie.getPath() == null ? "/" : cookie.getPath());
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static boolean domainMatches(String host, String domain) {
        if (host == null || domain == null) return false;
        String h = host.toLowerCase();
        String d = domain.toLowerCase();
        if (d.startsWith(".")) d = d.substring(1);
        return h.equals(d) || h.endsWith("." + d);
    }

    private static boolean pathMatches(String requestPath, String cookiePath) {
        if (cookiePath == null || cookiePath.isEmpty()) cookiePath = "/";
        return requestPath.equals(cookiePath)
            || (requestPath.startsWith(cookiePath)
                && (cookiePath.endsWith("/") || requestPath.charAt(cookiePath.length()) == '/'));
    }
}
