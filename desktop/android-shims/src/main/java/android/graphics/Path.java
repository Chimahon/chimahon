package android.graphics;

/** Desktop Android runtime leaf: Skia-backed Path via PathBuilder. */
public class Path {
    private final org.jetbrains.skia.PathBuilder builder = new org.jetbrains.skia.PathBuilder();
    private boolean empty = true;

    public Path() { }

    public void reset() { builder.reset(); empty = true; }
    public void rewind() { builder.reset(); empty = true; }
    public void moveTo(float x, float y) { builder.moveTo(x, y); empty = false; }
    public void lineTo(float x, float y) { builder.lineTo(x, y); empty = false; }
    public void quadTo(float x1, float y1, float x2, float y2) { builder.quadTo(x1, y1, x2, y2); empty = false; }
    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        builder.cubicTo(x1, y1, x2, y2, x3, y3);
        empty = false;
    }
    public void arcTo(RectF oval, float startAngle, float sweepAngle) {
        arcTo(oval, startAngle, sweepAngle, false);
    }
    public void arcTo(RectF oval, float startAngle, float sweepAngle, boolean forceMoveTo) {
        if (oval != null) {
            builder.arcTo(org.jetbrains.skia.Rect.makeLTRB(oval.left, oval.top, oval.right, oval.bottom), startAngle, sweepAngle, forceMoveTo);
            empty = false;
        }
    }
    public void arcTo(float left, float top, float right, float bottom, float startAngle, float sweepAngle, boolean forceMoveTo) {
        builder.arcTo(org.jetbrains.skia.Rect.makeLTRB(left, top, right, bottom), startAngle, sweepAngle, forceMoveTo);
        empty = false;
    }
    public void close() { builder.closePath(); }
    public boolean isEmpty() { return empty; }

    org.jetbrains.skia.Path skiaPath() { return builder.snapshot(); }
}
