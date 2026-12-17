package android.graphics;

/** Desktop Android runtime leaf: integer rectangle. */
public class Rect {
    public int left;
    public int top;
    public int right;
    public int bottom;

    public Rect() {}
    public Rect(int left, int top, int right, int bottom) {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom;
    }
    public Rect(Rect r) {
        if (r != null) { left = r.left; top = r.top; right = r.right; bottom = r.bottom; }
    }
    public void set(int left, int top, int right, int bottom) {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom;
    }
    public void set(Rect r) {
        if (r != null) set(r.left, r.top, r.right, r.bottom);
    }
    public boolean isEmpty() { return left >= right || top >= bottom; }
    public void setEmpty() { left = 0; top = 0; right = 0; bottom = 0; }
    public int width() { return right - left; }
    public int height() { return bottom - top; }
    public int centerX() { return (left + right) >> 1; }
    public int centerY() { return (top + bottom) >> 1; }
    public float exactCenterX() { return (left + right) * 0.5f; }
    public float exactCenterY() { return (top + bottom) * 0.5f; }
    public boolean contains(int x, int y) { return x >= left && x < right && y >= top && y < bottom; }
    public boolean contains(Rect r) {
        return r != null && left <= r.left && top <= r.top && right >= r.right && bottom >= r.bottom;
    }
    public boolean intersect(Rect r) {
        return r != null && intersect(r.left, r.top, r.right, r.bottom);
    }

    public boolean intersect(int left, int top, int right, int bottom) {
        if (this.left < right && left < this.right && this.top < bottom && top < this.bottom) {
            if (this.left < left) this.left = left;
            if (this.top < top) this.top = top;
            if (this.right > right) this.right = right;
            if (this.bottom > bottom) this.bottom = bottom;
            return true;
        }
        return false;
    }

    public static boolean intersects(Rect a, Rect b) {
        return a != null && b != null
                && a.left < b.right && b.left < a.right
                && a.top < b.bottom && b.top < a.bottom;
    }

    public void union(Rect r) {
        if (r == null) return;
        if (isEmpty()) {
            set(r);
        } else if (!r.isEmpty()) {
            if (left > r.left) left = r.left;
            if (top > r.top) top = r.top;
            if (right < r.right) right = r.right;
            if (bottom < r.bottom) bottom = r.bottom;
        }
    }

    public void union(int x, int y) {
        if (x < left) left = x;
        if (x > right) right = x;
        if (y < top) top = y;
        if (y > bottom) bottom = y;
    }

    public void offset(int dx, int dy) { left += dx; top += dy; right += dx; bottom += dy; }
    public void inset(int dx, int dy) { left += dx; top += dy; right -= dx; bottom -= dy; }
    @Override public String toString() { return "Rect(" + left + ", " + top + ", " + right + ", " + bottom + ")"; }

    public String flattenToString() { return left + "," + top + "," + right + "," + bottom; }

    public static Rect unflattenFromString(String str) {
        if (str == null) return null;
        String[] parts = str.split(",");
        if (parts.length != 4) return null;
        try {
            return new Rect(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override public int hashCode() {
        return 31 * (31 * (31 * left + top) + right) + bottom;
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Rect)) return false;
        Rect r = (Rect) o;
        return left == r.left && top == r.top && right == r.right && bottom == r.bottom;
    }
}
