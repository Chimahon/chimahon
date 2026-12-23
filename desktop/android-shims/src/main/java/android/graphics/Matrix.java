package android.graphics;

import java.awt.geom.AffineTransform;

/** Desktop shim for android.graphics.Matrix, backed by AffineTransform. */
public class Matrix {
    private final AffineTransform at = new AffineTransform();

    public Matrix() {
    }

    public void reset() {
        at.setToIdentity();
    }

    public void set(Matrix src) {
        at.setTransform(src.at);
    }

    // Android post* semantics: M' = Op * M (op applied AFTER existing to points).
    // AWT AffineTransform.scale/translate/rotate concatenate the other way
    // (T' = T * Op), so post* must use preConcatenate here.
    public boolean postTranslate(float dx, float dy) {
        at.preConcatenate(AffineTransform.getTranslateInstance(dx, dy));
        return true;
    }

    public boolean preTranslate(float dx, float dy) {
        at.translate(dx, dy);
        return true;
    }

    public boolean postScale(float sx, float sy) {
        at.preConcatenate(AffineTransform.getScaleInstance(sx, sy));
        return true;
    }

    public boolean preScale(float sx, float sy) {
        at.scale(sx, sy);
        return true;
    }

    public boolean postRotate(float degrees) {
        at.preConcatenate(AffineTransform.getRotateInstance(Math.toRadians(degrees)));
        return true;
    }

    public boolean postRotate(float degrees, float px, float py) {
        at.preConcatenate(AffineTransform.getRotateInstance(Math.toRadians(degrees), px, py));
        return true;
    }

    public boolean setRotate(float degrees) {
        reset();
        return postRotate(degrees);
    }

    public boolean setScale(float sx, float sy) {
        reset();
        return postScale(sx, sy);
    }

    public void setScale(float sx, float sy, float px, float py) {
        reset();
        at.translate(px, py);
        at.scale(sx, sy);
        at.translate(-px, -py);
    }

    public boolean setTranslate(float dx, float dy) {
        reset();
        return postTranslate(dx, dy);
    }

    public boolean concat(Matrix other) {
        at.concatenate(other.at);
        return true;
    }

    public boolean preConcat(Matrix other) {
        at.preConcatenate(other.at);
        return true;
    }

    public void mapPoints(float[] pts) {
        at.transform(pts, 0, pts, 0, pts.length / 2);
    }

    public void mapPoints(float[] dst, int dstIndex, float[] src, int srcIndex, int pointCount) {
        at.transform(src, srcIndex, dst, dstIndex, pointCount);
    }

    public boolean mapRect(RectF rect) {
        float[] pts = {rect.left, rect.top, rect.right, rect.bottom,
                rect.right, rect.top, rect.left, rect.bottom};
        at.transform(pts, 0, pts, 0, 4);
        float minX = Math.min(Math.min(pts[0], pts[2]), Math.min(pts[4], pts[6]));
        float maxX = Math.max(Math.max(pts[0], pts[2]), Math.max(pts[4], pts[6]));
        float minY = Math.min(Math.min(pts[1], pts[3]), Math.min(pts[5], pts[7]));
        float maxY = Math.max(Math.max(pts[1], pts[3]), Math.max(pts[5], pts[7]));
        rect.set(minX, minY, maxX, maxY);
        return true;
    }

    public boolean mapRect(RectF rect, RectF src) {
        rect.set(src);
        return mapRect(rect);
    }

    /** Affine fit matching Android's setPolyToPoly for the 3-point case SSIV uses. */
    public boolean setPolyToPoly(float[] src, int srcIndex, float[] dst, int dstIndex, int pointCount) {
        if (pointCount < 3) return false;
        double x0 = src[srcIndex], y0 = src[srcIndex + 1];
        double x1 = src[srcIndex + 2], y1 = src[srcIndex + 3];
        double x2 = src[srcIndex + 4], y2 = src[srcIndex + 5];
        double u0 = dst[dstIndex], v0 = dst[dstIndex + 1];
        double u1 = dst[dstIndex + 2], v1 = dst[dstIndex + 3];
        double u2 = dst[dstIndex + 4], v2 = dst[dstIndex + 5];
        double det = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
        if (Math.abs(det) < 1e-12) return false;
        double a = ((u1 - u0) * (y2 - y0) - (u2 - u0) * (y1 - y0)) / det;
        double b = ((x1 - x0) * (u2 - u0) - (x2 - x0) * (u1 - u0)) / det;
        double c = ((v1 - v0) * (y2 - y0) - (v2 - v0) * (y1 - y0)) / det;
        double d = ((x1 - x0) * (v2 - v0) - (x2 - x0) * (v1 - v0)) / det;
        double e = u0 - a * x0 - b * y0;
        double f = v0 - c * x0 - d * y0;
        // AffineTransform.setTransform takes (m00, m10, m01, m11, m02, m12) = (a, c, b, d, e, f).
        at.setTransform(a, c, b, d, e, f);
        return true;
    }

    AffineTransform asAffine() {
        return new AffineTransform(at);
    }

    @Override public String toString() {
        return "Matrix(" + at + ")";
    }
}
