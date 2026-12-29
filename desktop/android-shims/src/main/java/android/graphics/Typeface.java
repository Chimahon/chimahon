package android.graphics;

import java.io.File;

/** Desktop Android runtime leaf: Typeface descriptor. */
public class Typeface {
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int BOLD_ITALIC = 3;

    public static final Typeface DEFAULT = new Typeface(NORMAL, null);
    public static final Typeface DEFAULT_BOLD = new Typeface(BOLD, null);
    public static final Typeface SANS_SERIF = new Typeface(NORMAL, null);
    public static final Typeface SERIF = new Typeface(NORMAL, null);
    public static final Typeface MONOSPACE = new Typeface(NORMAL, null);

    private final int style;
    private final File file;

    private Typeface(int style, File file) {
        this.style = style;
        this.file = file;
    }

    public static Typeface create(Typeface family, int style) {
        return new Typeface(style, family != null ? family.file : null);
    }

    public static Typeface create(Typeface family, int weight, boolean italic) {
        int style = (weight >= 600 ? BOLD : NORMAL) | (italic ? ITALIC : NORMAL);
        return new Typeface(style, family != null ? family.file : null);
    }

    public static Typeface create(String familyName, int style) {
        return new Typeface(style, null);
    }

    public static Typeface createFromFile(File file) {
        return new Typeface(NORMAL, file);
    }

    public static Typeface createFromFile(String path) {
        return new Typeface(NORMAL, path != null ? new File(path) : null);
    }

    public int getStyle() { return style; }
    public boolean isBold() { return (style & BOLD) != 0; }
    public boolean isItalic() { return (style & ITALIC) != 0; }
    public File getFile() { return file; }
}
