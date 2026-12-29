package android.content.res;

/** Desktop Android runtime leaf: ColorStateList value holder. */
public class ColorStateList {
    private final int defaultColor;

    public ColorStateList(int[][] states, int[] colors) {
        this.defaultColor = (colors != null && colors.length > 0) ? colors[colors.length - 1] : 0;
    }

    private ColorStateList(int color) {
        this.defaultColor = color;
    }

    public static ColorStateList valueOf(int color) {
        return new ColorStateList(color);
    }

    public int getDefaultColor() { return defaultColor; }
    public int getColorForState(int[] stateSet, int defaultColor) { return this.defaultColor; }
    public boolean isStateful() { return false; }

    public ColorStateList withAlpha(int alpha) {
        return new ColorStateList((defaultColor & 0x00FFFFFF) | ((alpha & 0xFF) << 24));
    }
}
