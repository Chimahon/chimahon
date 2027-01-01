package android.graphics;

/** Desktop shim for android.graphics.RectF (SSIV surface). */
public class RectF {
    public float left;
    public float top;
    public float right;
    public float bottom;

    public RectF() {
    }

    public RectF(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public RectF(RectF r) {
        if (r != null) set(r);
    }

    public RectF(Rect r) {
        if (r != null) set(r.left, r.top, r.right, r.bottom);
    }

    public void set(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public void set(RectF src) {
        left = src.left;
        top = src.top;
        right = src.right;
        bottom = src.bottom;
    }

    public void set(Rect src) {
        left = src.left;
        top = src.top;
        right = src.right;
        bottom = src.bottom;
    }

    public void setEmpty() {
        left = right = top = bottom = 0;
    }

    public boolean isEmpty() {
        return left >= right || top >= bottom;
    }

    public float width() { return right - left; }
    public float height() { return bottom - top; }

    public void offset(float dx, float dy) {
        left += dx;
        right += dx;
        top += dy;
        bottom += dy;
    }

    public boolean contains(float x, float y) {
        return left <= x && x < right && top <= y && y < bottom;
    }

    public float centerX() { return (left + right) * 0.5f; }
    public float centerY() { return (top + bottom) * 0.5f; }

    @Override public String toString() {
        return "RectF(" + left + ", " + top + ", " + right + ", " + bottom + ")";
    }

    public boolean intersect(float left, float top, float right, float bottom) {
        if (this.left < right && left < this.right && this.top < bottom && top < this.bottom) {
            if (this.left < left) this.left = left;
            if (this.top < top) this.top = top;
            if (this.right > right) this.right = right;
            if (this.bottom > bottom) this.bottom = bottom;
            return true;
        }
        return false;
    }

    public boolean intersect(RectF other) {
        return other != null && intersect(other.left, other.top, other.right, other.bottom);
    }

    public static boolean intersects(RectF a, RectF b) {
        return a != null && b != null
                && a.left < b.right && b.left < a.right
                && a.top < b.bottom && b.top < a.bottom;
    }

    public void union(float left, float top, float right, float bottom) {
        if (left >= right || top >= bottom) return;
        if (isEmpty()) {
            set(left, top, right, bottom);
        } else {
            this.left = Math.min(this.left, left);
            this.top = Math.min(this.top, top);
            this.right = Math.max(this.right, right);
            this.bottom = Math.max(this.bottom, bottom);
        }
    }

    public void union(RectF other) {
        if (other != null) union(other.left, other.top, other.right, other.bottom);
    }

    @Override public int hashCode() {
        int result = Float.floatToIntBits(left);
        result = 31 * result + Float.floatToIntBits(top);
        result = 31 * result + Float.floatToIntBits(right);
        result = 31 * result + Float.floatToIntBits(bottom);
        return result;
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RectF)) return false;
        RectF r = (RectF) o;
        return Float.compare(left, r.left) == 0 && Float.compare(top, r.top) == 0
                && Float.compare(right, r.right) == 0 && Float.compare(bottom, r.bottom) == 0;
    }
}
