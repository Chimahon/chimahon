package android.os;

/** Minimal Trace for the desktop runtime. */
public final class Trace {
    private Trace() { }
    public static void beginSection(String name) { }
    public static void endSection() { }
    public static boolean isEnabled() { return false; }
    public static void beginAsyncSection(String name, int cookie) { }
    public static void endAsyncSection(String name, int cookie) { }
}
