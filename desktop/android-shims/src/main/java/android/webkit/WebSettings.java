package android.webkit;

import android.content.Context;
import desktopand.webkit.Chromium;

/** Desktop Android runtime leaf: WebSettings state holder. */
public class WebSettings {
    public static final int LOAD_DEFAULT = -1;
    public static final int LOAD_NORMAL = 0;
    public static final int LOAD_CACHE_ELSE_NETWORK = 1;
    public static final int LOAD_NO_CACHE = 2;
    public static final int LOAD_CACHE_ONLY = 3;
    public static final int MIXED_CONTENT_ALWAYS_ALLOW = 0;
    public static final int MIXED_CONTENT_NEVER_ALLOW = 1;
    public static final int MIXED_CONTENT_COMPATIBILITY_MODE = 2;

    private String userAgent = Chromium.userAgent();
    private boolean javaScriptEnabled;
    private boolean domStorageEnabled;
    private boolean databaseEnabled;
    private boolean useWideViewPort;
    private boolean loadWithOverviewMode;
    private boolean supportZoom = true;
    private boolean builtInZoomControls;
    private boolean displayZoomControls = true;
    private boolean loadsImagesAutomatically = true;
    private boolean blockNetworkImage;
    private boolean allowFileAccess = true;
    private boolean allowContentAccess = true;
    private boolean allowFileAccessFromFileURLs;
    private boolean allowUniversalAccessFromFileURLs;
    private boolean mediaPlaybackRequiresUserGesture = true;
    private boolean safeBrowsingEnabled = true;
    private boolean supportMultipleWindows;
    private int cacheMode = LOAD_DEFAULT;
    private int mixedContentMode = MIXED_CONTENT_NEVER_ALLOW;

    public static String getDefaultUserAgent(Context context) {
        return Chromium.userAgent();
    }

    public String getUserAgentString() { return userAgent; }
    public void setUserAgentString(String ua) {
        userAgent = ua == null || ua.isEmpty() ? Chromium.userAgent() : ua;
    }
    public void setJavaScriptEnabled(boolean flag) { this.javaScriptEnabled = flag; }
    public boolean getJavaScriptEnabled() { return javaScriptEnabled; }
    public void setDomStorageEnabled(boolean flag) { this.domStorageEnabled = flag; }
    public boolean getDomStorageEnabled() { return domStorageEnabled; }
    public void setDatabaseEnabled(boolean flag) { this.databaseEnabled = flag; }
    public boolean getDatabaseEnabled() { return databaseEnabled; }
    public void setUseWideViewPort(boolean use) { this.useWideViewPort = use; }
    public boolean getUseWideViewPort() { return useWideViewPort; }
    public void setLoadWithOverviewMode(boolean overview) { this.loadWithOverviewMode = overview; }
    public boolean getLoadWithOverviewMode() { return loadWithOverviewMode; }
    public void setSupportZoom(boolean support) { this.supportZoom = support; }
    public void setBuiltInZoomControls(boolean enabled) { this.builtInZoomControls = enabled; }
    public boolean getBuiltInZoomControls() { return builtInZoomControls; }
    public void setDisplayZoomControls(boolean enabled) { this.displayZoomControls = enabled; }
    public boolean getDisplayZoomControls() { return displayZoomControls; }
    public void setLoadsImagesAutomatically(boolean flag) { this.loadsImagesAutomatically = flag; }
    public boolean getLoadsImagesAutomatically() { return loadsImagesAutomatically; }
    public void setBlockNetworkImage(boolean flag) { this.blockNetworkImage = flag; }
    public boolean getBlockNetworkImage() { return blockNetworkImage; }
    public void setAllowFileAccess(boolean allow) { this.allowFileAccess = allow; }
    public boolean getAllowFileAccess() { return allowFileAccess; }
    public void setAllowContentAccess(boolean allow) { this.allowContentAccess = allow; }
    public boolean getAllowContentAccess() { return allowContentAccess; }
    public void setAllowFileAccessFromFileURLs(boolean flag) { this.allowFileAccessFromFileURLs = flag; }
    public boolean getAllowFileAccessFromFileURLs() { return allowFileAccessFromFileURLs; }
    public void setAllowUniversalAccessFromFileURLs(boolean flag) { this.allowUniversalAccessFromFileURLs = flag; }
    public boolean getAllowUniversalAccessFromFileURLs() { return allowUniversalAccessFromFileURLs; }
    public void setMediaPlaybackRequiresUserGesture(boolean require) { this.mediaPlaybackRequiresUserGesture = require; }
    public boolean getMediaPlaybackRequiresUserGesture() { return mediaPlaybackRequiresUserGesture; }
    public void setSafeBrowsingEnabled(boolean enabled) { this.safeBrowsingEnabled = enabled; }
    public boolean getSafeBrowsingEnabled() { return safeBrowsingEnabled; }
    public void setSupportMultipleWindows(boolean support) { this.supportMultipleWindows = support; }
    public boolean supportMultipleWindows() { return supportMultipleWindows; }
    public void setCacheMode(int mode) { this.cacheMode = mode; }
    public int getCacheMode() { return cacheMode; }
    public void setMixedContentMode(int mode) { this.mixedContentMode = mode; }
    public int getMixedContentMode() { return mixedContentMode; }
}
