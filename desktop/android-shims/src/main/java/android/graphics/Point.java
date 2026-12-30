package android.graphics;

/** Desktop shim for android.graphics.Point (SSIV surface). */
public class Point {
    public int x;
    public int y;

    public Point() {
    }

    public Point(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public Point(Point p) {
        x = p.x;
        y = p.y;
    }

    public void set(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public void set(Point p) {
        x = p.x;
        y = p.y;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Point)) return false;
        Point p = (Point) o;
        return x == p.x && y == p.y;
    }

    @Override public int hashCode() {
        return x * 1000003 ^ y;
    }

    @Override public String toString() {
        return "Point(" + x + ", " + y + ")";
    }
}
