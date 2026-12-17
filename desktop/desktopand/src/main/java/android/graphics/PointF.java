package android.graphics;

/** Desktop shim for android.graphics.PointF (SSIV surface). */
public class PointF {
    public float x;
    public float y;

    public PointF() {
    }

    public PointF(float x, float y) {
        this.x = x;
        this.y = y;
    }

    public PointF(PointF p) {
        x = p.x;
        y = p.y;
    }

    public void set(float x, float y) {
        this.x = x;
        this.y = y;
    }

    public void set(PointF p) {
        x = p.x;
        y = p.y;
    }

    public void offset(float dx, float dy) {
        x += dx;
        y += dy;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof PointF)) return false;
        PointF p = (PointF) o;
        return Float.compare(x, p.x) == 0 && Float.compare(y, p.y) == 0;
    }

    @Override public int hashCode() {
        return Float.floatToIntBits(x) * 1000003 ^ Float.floatToIntBits(y);
    }

    @Override public String toString() {
        return "PointF(" + x + ", " + y + ")";
    }
}
