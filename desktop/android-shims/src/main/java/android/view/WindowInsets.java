package android.view;

/** Desktop Android runtime leaf: window insets carrier. */
public final class WindowInsets {
    public static final class Type {
        public static int statusBars() { return 1 << 0; }
        public static int navigationBars() { return 1 << 1; }
        public static int captionBar() { return 1 << 2; }
        public static int ime() { return 1 << 3; }
        public static int systemGestures() { return 1 << 4; }
        public static int mandatorySystemGestures() { return 1 << 5; }
        public static int tappableElement() { return 1 << 6; }
        public static int displayCutout() { return 1 << 7; }
        public static int systemBars() { return statusBars() | navigationBars() | captionBar(); }
    }

    public DisplayCutout getDisplayCutout() { return null; }
    public int getSystemWindowInsetTop() { return 0; }
    public int getSystemWindowInsetBottom() { return 0; }
    public int getSystemWindowInsetLeft() { return 0; }
    public int getSystemWindowInsetRight() { return 0; }
}
