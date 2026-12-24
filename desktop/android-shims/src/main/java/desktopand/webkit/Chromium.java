package desktopand.webkit;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.CefBuildInfo;
import me.friwi.jcefmaven.EnumProgress;
import org.cef.CefApp;
import org.cef.CefSettings;
import org.cef.network.CefCookieManager;

/**
 * The browser engine behind {@link android.webkit.WebView}. It is downloaded
 * and started when a page is loaded for the first time.
 */
public final class Chromium {
    private static final String VERSION = version();

    private static CompletableFuture<CefApp> app;
    private static volatile boolean running;

    private Chromium() { }

    /** @param progress receives the download progress in percent if this call starts the engine */
    public static synchronized CompletableFuture<CefApp> start(Context context, IntConsumer progress) {
        if (app == null || app.isCompletedExceptionally()) {
            app = CompletableFuture.supplyAsync(() -> create(context, progress));
        }
        return app;
    }

    private static CefApp create(Context context, IntConsumer progress) {
        try {
            CefAppBuilder builder = new CefAppBuilder();
            builder.setInstallDir(new File(context.getFilesDir(), "chromium/" + VERSION));
            builder.setProgressHandler((state, percent) -> {
                if (state == EnumProgress.DOWNLOADING && percent >= 0) progress.accept((int) percent);
            });
            // Keeps local addresses out of WebRTC instead of announcing aliases for them in the
            // network, which brings up the firewall prompt.
            builder.addJcefArgs("--webrtc-ip-handling-policy=default_public_interface_only",
                    "--disable-features=WebRtcHideLocalIpsWithMdns");
            CefSettings settings = builder.getCefSettings();
            settings.root_cache_path = new File(context.getFilesDir(), "webview").getAbsolutePath();
            settings.cache_path = settings.root_cache_path;
            settings.log_severity = CefSettings.LogSeverity.LOGSEVERITY_DISABLE;
            CefApp app = builder.build();
            // The engine itself is initialized with the first client.
            app.createClient();
            running = true;
            return app;
        } catch (Exception e) {
            Log.e("Chromium", "Could not start the browser engine", e);
            throw new CompletionException(e);
        }
    }

    public static void removeCookies() {
        if (running) CefCookieManager.getGlobalManager().deleteCookies("", "");
    }

    public static String userAgent() {
        String os = System.getProperty("os.name").toLowerCase();
        String platform = os.contains("win") ? "Windows NT 10.0; Win64; x64"
                : os.contains("mac") ? "Macintosh; Intel Mac OS X 10_15_7" : "X11; Linux x86_64";
        return "Mozilla/5.0 (" + platform + ") AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + VERSION.replaceFirst("\\..*", "") + ".0.0.0 Safari/537.36";
    }

    private static String version() {
        try {
            Matcher version = Pattern.compile("chromium-([\\d.]+)")
                    .matcher(CefBuildInfo.fromClasspath().getReleaseTag());
            return version.find() ? version.group(1) : "0";
        } catch (IOException e) {
            return "0";
        }
    }
}
