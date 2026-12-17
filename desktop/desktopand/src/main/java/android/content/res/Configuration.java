package android.content.res;

/** Minimal Configuration. */
public class Configuration {
    public static final int ORIENTATION_UNDEFINED = 0;
    public static final int ORIENTATION_PORTRAIT = 1;
    public static final int ORIENTATION_LANDSCAPE = 2;
    public static final int UI_MODE_NIGHT_MASK = 0x30;
    public static final int UI_MODE_NIGHT_UNDEFINED = 0x00;
    public static final int UI_MODE_NIGHT_NO = 0x10;
    public static final int UI_MODE_NIGHT_YES = 0x20;

    public Configuration() { }

    public Configuration(Configuration other) {
        setTo(other);
    }
    public int orientation = 1;
    public int screenWidthDp = 1280;
    public int screenHeightDp = 800;
    public int smallestScreenWidthDp = 1280;
    public int densityDpi = 160;
    public int uiMode = 0;
    public java.util.Locale locale = java.util.Locale.ENGLISH;
    public int getLayoutDirection() { return 0; }
    public float fontScale = 1f;

    public void setTo(Configuration other) {
        if (other == null) return;
        orientation = other.orientation;
        screenWidthDp = other.screenWidthDp;
        screenHeightDp = other.screenHeightDp;
        smallestScreenWidthDp = other.smallestScreenWidthDp;
        densityDpi = other.densityDpi;
        uiMode = other.uiMode;
        locale = other.locale;
        fontScale = other.fontScale;
    }

    public void setToDefaults() {
        orientation = 1;
        screenWidthDp = 1280;
        screenHeightDp = 800;
        smallestScreenWidthDp = 1280;
        densityDpi = 160;
        uiMode = 0;
        locale = java.util.Locale.ENGLISH;
        fontScale = 1f;
    }

    public int updateFrom(Configuration delta) {
        if (delta == null) return 0;
        setTo(delta);
        return 0;
    }

    public boolean equals(Configuration other) {
        if (other == null) return false;
        return orientation == other.orientation
                && screenWidthDp == other.screenWidthDp
                && screenHeightDp == other.screenHeightDp
                && smallestScreenWidthDp == other.smallestScreenWidthDp
                && densityDpi == other.densityDpi
                && uiMode == other.uiMode
                && Float.compare(fontScale, other.fontScale) == 0
                && java.util.Objects.equals(locale, other.locale);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Configuration && equals((Configuration) other);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(orientation, screenWidthDp, screenHeightDp,
                smallestScreenWidthDp, densityDpi, uiMode, locale, fontScale);
    }

    @Override
    public String toString() {
        return "Configuration{orientation=" + orientation
                + ", screenWidthDp=" + screenWidthDp
                + ", screenHeightDp=" + screenHeightDp
                + ", densityDpi=" + densityDpi
                + ", locale=" + locale + '}';
    }
}
