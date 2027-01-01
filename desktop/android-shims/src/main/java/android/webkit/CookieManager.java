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
 * Desktop shim for {@code android.webkit.CookieManager} backed by an in-process
 * domain/path store synchronized with {@link NativeWebViewBridge}.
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

    /**
     * Direct structured import from native WebView cookie snapshots without string round-tripping
     * through HttpCookie.parse (which splits on commas/semicolons and can reject special values).
     */
    public void importFromNative(
            String name,
            String value,
            String domain,
            String path,
            boolean secure,
            boolean httpOnly,
            long expiresEpochSeconds,
            boolean isSession) {
        if (!acceptCookies || name == null || name.isEmpty() || domain == null || domain.isEmpty()) {
            return;
        }
        try {
            HttpCookie cookie = new HttpCookie(name, value == null ? "" : value);
            cookie.setVersion(0);
            cookie.setDomain(domain);
            cookie.setPath(path == null || path.isEmpty() ? "/" : path);
            cookie.setSecure(secure);
            cookie.setHttpOnly(httpOnly);
            if (!isSession && expiresEpochSeconds > 0) {
                long maxAge = expiresEpochSeconds - (System.currentTimeMillis() / 1000L);
                cookie.setMaxAge(maxAge <= 0 ? 0L : maxAge);
            } else {
                cookie.setMaxAge(-1L);
            }
            storeCookie(cookie, false);
        } catch (RuntimeException ignored) {
        }
    }

    /** Called by NativeWebViewBridge once the native WebView initializes, for cookies set before that. */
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
                        cookie.setPath(defaultPath(uri.getPath()));
                    }
                    storeCookie(cookie, pushToNative);
                    ok = true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return ok;
    }

    private void storeCookie(HttpCookie cookie, boolean pushToNative) {
        String key = key(cookie);
        List<HttpCookie> list = cookies.computeIfAbsent(key, k -> new ArrayList<>());
        synchronized (list) {
            list.removeIf(c -> c.getName().equals(cookie.getName())
                && eq(c.getPath(), cookie.getPath()));
            if (!cookie.hasExpired()) list.add(cookie);
        }
        if (pushToNative && cookie.getDomain() != null) {
            exportToNative(cookie);
        }
    }

    private static String defaultPath(String requestPath) {
        if (requestPath == null || requestPath.isEmpty() || !requestPath.startsWith("/")) {
            return "/";
        }
        int lastSlash = requestPath.lastIndexOf('/');
        return lastSlash <= 0 ? "/" : requestPath.substring(0, lastSlash);
    }

    public String getCookie(String url) {
        if (!acceptCookies || url == null) return null;
        NativeWebViewBridge.syncIfPending(url);
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            String path = uri.getPath();
            if (path == null || path.isEmpty()) path = "/";
            List<HttpCookie> matched = new ArrayList<>();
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
                            matched.add(cookie);
                        }
                    }
                }
            }
            if (matched.isEmpty()) return null;
            matched.sort((a, b) -> {
                int pa = a.getPath() == null ? 0 : a.getPath().length();
                int pb = b.getPath() == null ? 0 : b.getPath().length();
                if (pa != pb) return Integer.compare(pb, pa);
                int da = normalizeDomain(a.getDomain()).length();
                int db = normalizeDomain(b.getDomain()).length();
                return Integer.compare(db, da);
            });
            List<String> pairs = new ArrayList<>(matched.size());
            for (HttpCookie cookie : matched) {
                pairs.add(cookie.getName() + "=" + cookie.getValue());
            }
            return String.join("; ", pairs);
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

    private static String normalizeDomain(String domain) {
        if (domain == null) return "";
        String d = domain.toLowerCase();
        return d.startsWith(".") ? d.substring(1) : d;
    }

    private static String key(HttpCookie cookie) {
        return normalizeDomain(cookie.getDomain())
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
