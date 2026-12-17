package android.graphics;

/** Desktop Android runtime leaf: color helpers. */
public class Color {
    public static final int BLACK = 0xFF000000;
    public static final int DKGRAY = 0xFF444444;
    public static final int GRAY = 0xFF888888;
    public static final int LTGRAY = 0xFFCCCCCC;
    public static final int WHITE = 0xFFFFFFFF;
    public static final int RED = 0xFFFF0000;
    public static final int GREEN = 0xFF00FF00;
    public static final int BLUE = 0xFF0000FF;
    public static final int YELLOW = 0xFFFFFF00;
    public static final int CYAN = 0xFF00FFFF;
    public static final int MAGENTA = 0xFFFF00FF;
    public static final int TRANSPARENT = 0;

    private final int argb;

    private Color(int argb) {
        this.argb = argb;
    }

    public static Color valueOf(int color) {
        return new Color(color);
    }

    public int toArgb() {
        return argb;
    }

    public static int argb(int a, int r, int g, int b) {
        return (a << 24) | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff);
    }

    public static int rgb(int r, int g, int b) {
        return argb(255, r, g, b);
    }

    public static int alpha(int color) { return (color >>> 24) & 0xFF; }
    public static int red(int color) { return (color >>> 16) & 0xFF; }
    public static int green(int color) { return (color >>> 8) & 0xFF; }
    public static int blue(int color) { return color & 0xFF; }
    public static int parseColor(String colorString) {
        if (colorString == null) return 0;
        String s = colorString.startsWith("#") ? colorString.substring(1) : colorString;
        long v = Long.parseLong(s, 16);
        if (s.length() == 6) v |= 0xFF000000L;
        return (int) v;
    }
}
