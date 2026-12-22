package android.util;

/** Desktop Android runtime leaf: immutable float size. */
public final class SizeF {
    private final float width;
    private final float height;

    public SizeF(float width, float height) {
        this.width = width;
        this.height = height;
    }

    public float getWidth() { return width; }
    public float getHeight() { return height; }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SizeF)) return false;
        SizeF s = (SizeF) o;
        return Float.compare(width, s.width) == 0 && Float.compare(height, s.height) == 0;
    }

    @Override
    public int hashCode() {
        return 31 * Float.floatToIntBits(width) + Float.floatToIntBits(height);
    }

    @Override
    public String toString() {
        return width + "x" + height;
    }
}
