package android.util;

/** Desktop Android log -> stderr. */
public final class Log {
    public static final int VERBOSE = 2;
    public static final int DEBUG = 3;
    public static final int INFO = 4;
    public static final int WARN = 5;
    public static final int ERROR = 6;
    public static final int ASSERT = 7;

    private Log() { }

    public static int v(String tag, String msg) { return println("V", tag, msg); }
    public static int v(String tag, String msg, Throwable t) { return println("V", tag, msg + " " + t); }
    public static int d(String tag, String msg) { return println("D", tag, msg); }
    public static int d(String tag, String msg, Throwable t) { return println("D", tag, msg + " " + t); }
    public static int i(String tag, String msg) { return println("I", tag, msg); }
    public static int i(String tag, String msg, Throwable t) { return println("I", tag, msg + " " + t); }
    public static int w(String tag, String msg) { return println("W", tag, msg); }
    public static int w(String tag, String msg, Throwable t) { return printlnThrowable("W", tag, msg, t); }
    public static int w(String tag, Throwable t) { return println("W", tag, String.valueOf(t)); }
    public static int e(String tag, String msg) { return println("E", tag, msg); }
    public static int e(String tag, String msg, Throwable t) { return printlnThrowable("E", tag, msg, t); }
    public static int wtf(String tag, String msg) { return println("E", tag, msg); }
    public static int wtf(String tag, String msg, Throwable t) { return println("E", tag, msg + " " + t); }
    public static int wtf(String tag, Throwable t) { return println("E", tag, String.valueOf(t)); }
    public static int println(int priority, String tag, String msg) {
        String level;
        switch (priority) {
            case 2: level = "V"; break;
            case 3: level = "D"; break;
            case 4: level = "I"; break;
            case 5: level = "W"; break;
            case 6: level = "E"; break;
            case 7: level = "A"; break;
            default: level = "P"; break;
        }
        return println(level, tag, msg);
    }
    public static boolean isLoggable(String tag, int level) { return level >= INFO; }
    public static String getStackTraceString(Throwable t) {
        if (t == null) return "";
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }

    private static int printlnThrowable(String level, String tag, String msg, Throwable t) {
        System.err.println(level + "/" + tag + ": " + msg);
        if (t != null) t.printStackTrace(System.err);
        return 0;
    }

    private static int println(String level, String tag, String msg) {
        System.err.println(level + "/" + tag + ": " + msg);
        return 0;
    }
}
