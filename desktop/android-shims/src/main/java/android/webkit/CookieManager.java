package android.webkit;

import desktopand.webkit.Chromium;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import okhttp3.Cookie;
import okhttp3.HttpUrl;

/**
 * Desktop Android runtime leaf: the cookies shared by the HTTP client and the
 * embedded browser. They are kept in a file, and changes are passed on to the
 * browser with the next call to a {@link WebView}, which reports the cookies of its pages.
 */
public final class CookieManager {

    private static final CookieManager INSTANCE = new CookieManager();
    private static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "CookieManager");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, Cookie> cookies = new LinkedHashMap<>();
    /** Cookies the browser has not received yet, including expired ones that delete its own. */
    private final Map<String, Cookie> changes = new LinkedHashMap<>();
    private Path file;
    private boolean savePending;
    private volatile boolean acceptCookies = true;
    private volatile boolean acceptThirdParty = true;

    private CookieManager() { }

    public static CookieManager getInstance() {
        return INSTANCE;
    }

    /** Desktop only: loads the stored cookies and keeps later changes in {@code file}. */
    public synchronized void attach(File file) {
        if (file.toPath().equals(this.file)) return;
        this.file = file.toPath();
        if (!file.isFile()) return;
        try {
            for (String line : Files.readAllLines(this.file)) {
                String[] cookie = line.split("\t", 2);
                if (cookie.length == 2) setCookie(cookie[0], cookie[1]);
            }
        } catch (IOException e) {
            android.util.Log.e("CookieManager", "Cannot read " + file, e);
        }
    }

    public void setAcceptCookie(boolean accept) { acceptCookies = accept; }

    public boolean acceptCookie() { return acceptCookies; }

    public void setAcceptThirdPartyCookies(WebView webview, boolean accept) { acceptThirdParty = accept; }

    public boolean acceptThirdPartyCookies(WebView webview) { return acceptThirdParty; }

    public void setCookie(String url, String value) {
        setCookie(url, value, null);
    }

    public void setCookie(String url, String value, ValueCallback<Boolean> callback) {
        HttpUrl httpUrl = url == null || value == null || !acceptCookies ? null : HttpUrl.parse(url);
        Cookie cookie = httpUrl == null ? null : Cookie.parse(httpUrl, value);
        if (cookie != null) {
            synchronized (this) {
                store(cookie);
                changes.put(key(cookie), cookie);
            }
        }
        if (callback != null) callback.onReceiveValue(cookie != null);
    }

    public synchronized String getCookie(String url) {
        HttpUrl httpUrl = url == null || !acceptCookies ? null : HttpUrl.parse(url);
        if (httpUrl == null) return null;
        cookies.values().removeIf(CookieManager::expired);
        String header = cookies.values().stream()
                .filter(cookie -> cookie.matches(httpUrl))
                .map(cookie -> cookie.name() + "=" + cookie.value())
                .collect(Collectors.joining("; "));
        return header.isEmpty() ? null : header;
    }

    public void removeAllCookies(ValueCallback<Boolean> callback) {
        boolean removed;
        synchronized (this) {
            removed = !cookies.isEmpty();
            cookies.clear();
            changes.clear();
            save();
        }
        Chromium.removeCookies();
        if (callback != null) callback.onReceiveValue(removed);
    }

    public synchronized void removeSessionCookies(ValueCallback<Boolean> callback) {
        boolean removed = cookies.values().removeIf(cookie -> !cookie.persistent());
        save();
        if (callback != null) callback.onReceiveValue(removed);
    }

    public void removeExpiredCookie() { }

    public synchronized boolean hasCookies() { return !cookies.isEmpty(); }

    /** Desktop only: the cookies to pass on to the browser. */
    synchronized List<Cookie> takeChanges() {
        List<Cookie> taken = List.copyOf(changes.values());
        changes.clear();
        return taken;
    }

    /** Desktop only: replaces the cookies for {@code url} with those of the browser. */
    synchronized void update(HttpUrl url, List<Cookie> current) {
        cookies.values().removeIf(cookie -> cookie.matches(url) && !changes.containsKey(key(cookie)));
        current.stream().filter(cookie -> !changes.containsKey(key(cookie))).forEach(this::store);
        save();
    }

    private void store(Cookie cookie) {
        cookies.put(key(cookie), cookie);
        save();
    }

    private static String key(Cookie cookie) {
        return cookie.name() + "\t" + cookie.domain() + "\t" + cookie.path() + "\t" + cookie.hostOnly();
    }

    private static boolean expired(Cookie cookie) { return cookie.expiresAt() <= System.currentTimeMillis(); }

    /** An address the cookie belongs to. */
    static String url(Cookie cookie) {
        return (cookie.secure() ? "https://" : "http://") + cookie.domain() + cookie.path();
    }

    private void save() {
        if (file == null || savePending) return;
        savePending = true;
        WRITER.schedule(this::flush, 1, TimeUnit.SECONDS);
    }

    public synchronized void flush() {
        savePending = false;
        if (file == null) return;
        cookies.values().removeIf(CookieManager::expired);
        try {
            Files.write(file, cookies.values().stream()
                    .map(cookie -> url(cookie) + "\t" + cookie)
                    .collect(Collectors.toList()));
        } catch (IOException e) {
            android.util.Log.e("CookieManager", "Cannot write " + file, e);
        }
    }
}
