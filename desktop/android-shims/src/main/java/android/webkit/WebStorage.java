package android.webkit;

/** Desktop Android runtime leaf: WebStorage singleton. */
public class WebStorage {
    private static final WebStorage INSTANCE = new WebStorage();

    public static WebStorage getInstance() { return INSTANCE; }

    public void deleteAllData() { }
    public void deleteOrigin(String origin) { }
}
