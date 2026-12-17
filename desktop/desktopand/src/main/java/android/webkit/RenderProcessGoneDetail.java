package android.webkit;

/** Desktop Android runtime leaf: WebView RenderProcessGoneDetail. */
public abstract class RenderProcessGoneDetail {
    public abstract boolean didCrash();
    public int rendererPriorityAtExit() { return 0; }
}
