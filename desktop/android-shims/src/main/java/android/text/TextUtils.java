package android.text;

/** Desktop Android runtime leaf. */
public final class TextUtils {
    private TextUtils() { }

    public static boolean isEmpty(CharSequence str) {
        return str == null || str.length() == 0;
    }

    public static boolean equals(CharSequence a, CharSequence b) {
        if (a == b) return true;
        if (a == null || b == null || a.length() != b.length()) return false;
        return a.toString().equals(b.toString());
    }

    public static String join(CharSequence delimiter, Iterable<?> tokens) {
        StringBuilder out = new StringBuilder();
        boolean first = true;
        for (Object token : tokens) {
            if (!first) out.append(delimiter);
            out.append(token);
            first = false;
        }
        return out.toString();
    }

    public static String join(CharSequence delimiter, Object[] tokens) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) out.append(delimiter);
            out.append(tokens[i]);
        }
        return out.toString();
    }
}
