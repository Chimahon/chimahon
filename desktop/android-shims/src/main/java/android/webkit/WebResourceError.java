package android.webkit;

/** Desktop Android runtime leaf: WebView WebResourceError. */
public abstract class WebResourceError {
    public abstract int getErrorCode();
    public abstract CharSequence getDescription();
}
