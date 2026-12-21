package androidx.tracing;

/**
 * Desktop Android runtime leaf: no-op tracing sections.
 * Precompiled libraries (e.g. Haze's blur effect node) call
 * Trace.beginSection/endSection around measured work; PC has no systrace,
 * so sections are intentionally ignored.
 */
public final class Trace {

    private Trace() { }

    public static void beginSection(String sectionName) { }

    public static void endSection() { }

    public static boolean isEnabled() { return false; }

    public static void beginAsyncSection(String sectionName, int cookie) { }

    public static void beginAsyncSection(String sectionName, long cookie) { }

    public static void endAsyncSection(String sectionName, int cookie) { }

    public static void endAsyncSection(String sectionName, long cookie) { }

    public static void traceCounter(String counterName, int counterValue) { }

    public static void traceCounter(String counterName, long counterValue) { }

    public static void setCounter(String counterName, int counterValue) { }

    public static void setCounter(String counterName, long counterValue) { }
}
