package android.webkit;

/** Desktop Android runtime leaf: callback used by CookieManager APIs. */
public interface ValueCallback<T> {
    void onReceiveValue(T value);
}
