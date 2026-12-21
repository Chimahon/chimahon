package android.graphics;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

/**
 * Desktop shim for android.graphics.Canvas, backed by Skia (the same engine
 * Android uses). The host path wraps AWT graphics in a raster Skia surface
 * flushed back by {@link #flushToGraphics(Graphics2D)}; the bitmap path draws
 * directly into the bitmap's Skia pixels via a raster-direct surface.
 */
public class Canvas {
    private org.jetbrains.skia.Canvas sk;
    private org.jetbrains.skia.Surface surface;
    private org.jetbrains.skia.Pixmap ownedPixmap;
    private final Rectangle clip;
    private int width;
    private int height;
    private int skDepth;
    private boolean closed;

    public Canvas(Graphics2D graphics) {
        this(graphics, 0, 0);
    }

    public Canvas(Graphics2D graphics, int hintWidth, int hintHeight) {
        Rectangle bounds = graphics.getClipBounds();
        Rectangle device = graphics.getDeviceConfiguration().getBounds();
        boolean deviceSane = device != null && device.width > 0 && device.width <= 16384
                && device.height > 0 && device.height <= 16384;
        if (hintWidth > 0 && hintHeight > 0) {
            bounds = new Rectangle(0, 0, hintWidth, hintHeight);
        } else if (bounds == null || bounds.width <= 0 || bounds.height <= 0 || bounds.width > 16384 || bounds.height > 16384) {
            bounds = deviceSane ? device : new Rectangle(0, 0, 1024, 1024);
        } else if (deviceSane) {
            bounds = bounds.intersection(device);
        }
        if (bounds.width <= 0 || bounds.height <= 0) {
            bounds = new Rectangle(0, 0, 1, 1);
        }
        this.clip = bounds;
        this.width = bounds.width;
        this.height = bounds.height;
        this.ownedPixmap = null;
        this.surface = org.jetbrains.skia.Surface.Companion.makeRasterN32Premul(bounds.width, bounds.height);
        this.sk = surface.getCanvas();
        applyAffine(graphics.getTransform());
    }

    public Canvas(Bitmap bitmap) {
        this.clip = null;
        setBitmap(bitmap);
    }

    public void setBitmap(Bitmap bitmap) {
        if (this.surface != null) {
            try { this.surface.close(); } catch (Throwable ignored) { }
        }
        if (bitmap == null) {
            this.width = 0;
            this.height = 0;
            this.ownedPixmap = null;
            this.surface = null;
            this.sk = null;
            return;
        }
        this.width = bitmap.getWidth();
        this.height = bitmap.getHeight();
        this.ownedPixmap = bitmap.peekSkiaPixmap();
        this.surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(ownedPixmap);
        this.sk = surface.getCanvas();
    }

    /** Canvas over an existing host Skia surface (Compose rendering path; no AWT blit). */
    public Canvas(org.jetbrains.skia.Surface surface, int width, int height) {
        this.clip = null;
        this.width = width;
        this.height = height;
        this.ownedPixmap = null;
        this.surface = surface;
        this.sk = surface.getCanvas();
    }

    /** Direct zero-copy Canvas wrapping Compose's GPU/native Skia Canvas. */
    public Canvas(org.jetbrains.skia.Canvas skiaCanvas, int width, int height) {
        this.clip = null;
        this.width = width;
        this.height = height;
        this.ownedPixmap = null;
        this.surface = null;
        this.sk = skiaCanvas;
    }

    /** Underlying Skia canvas (used by the AndroidCanvas facade shim). */
    public org.jetbrains.skia.Canvas skiaCanvas() {
        return sk;
    }

    /** Applies an AWT affine to the Skia canvas (translate/rotate/scale decomposition; shear is approximated). */
    private void applyAffine(AffineTransform m) {
        if (m == null) return;
        double a = m.getScaleX();
        double b = m.getShearY();
        double c = m.getShearX();
        double d = m.getScaleY();
        double e = m.getTranslateX();
        double f = m.getTranslateY();
        if (b == 0 && c == 0) {
            if (e != 0 || f != 0) sk.translate((float) e, (float) f);
            if (a != 1 || d != 1) sk.scale((float) a, (float) d);
            return;
        }
        double sx = Math.hypot(a, b);
        double sy = Math.hypot(c, d);
        if (a * d - b * c < 0) sy = -sy;
        double angle = Math.toDegrees(Math.atan2(b, a));
        if (e != 0 || f != 0) sk.translate((float) e, (float) f);
        if (angle != 0) sk.rotate((float) angle);
        if (sx != 1 || sy != 1) sk.scale((float) sx, (float) sy);
    }

    /** Blits the Skia surface back onto AWT graphics (host paint path). No-op for the bitmap backend. */
    public void flushToGraphics(Graphics2D target) {
        if (surface == null || closed) return;
        if (clip == null) {
            closeSurface();
            return;
        }
        AffineTransform oldTransform = target.getTransform();
        java.awt.Composite oldComposite = target.getComposite();
        try {
            target.setTransform(new AffineTransform());
            target.setComposite(java.awt.AlphaComposite.SrcOver);
            org.jetbrains.skia.Image snapshot = surface.makeImageSnapshot();
            try {
                org.jetbrains.skia.Bitmap targetBitmap = new org.jetbrains.skia.Bitmap();
                targetBitmap.allocN32Pixels(clip.width, clip.height, false);
                if (snapshot.readPixels(targetBitmap, 0, 0)) {
                    byte[] bgra = targetBitmap.peekPixels().getBuffer().getBytes();
                    int[] argb = Bitmap.unpackBgraPremul(bgra, clip.width * clip.height);
                    BufferedImage img = new BufferedImage(clip.width, clip.height, BufferedImage.TYPE_INT_ARGB);
                    img.setRGB(0, 0, clip.width, clip.height, argb, 0, clip.width);
                    target.drawImage(img, clip.x, clip.y, null);
                }
            } finally {
                snapshot.close();
            }
        } finally {
            target.setTransform(oldTransform);
            target.setComposite(oldComposite);
            closeSurface();
        }
    }

    private void closeSurface() {
        if (surface != null && !closed) {
            closed = true;
            try { surface.close(); } catch (Throwable ignored) { }
        }
    }

    private org.jetbrains.skia.Paint skPaint(Paint paint) {
        return paint != null ? paint.skiaPaint() : new org.jetbrains.skia.Paint();
    }

    private org.jetbrains.skia.SamplingMode sampling(Paint paint) {
        return paint != null ? paint.samplingMode() : org.jetbrains.skia.SamplingMode.Companion.getLINEAR();
    }

    public void drawBitmap(Bitmap bitmap, float x, float y, Paint paint) {
        if (bitmap == null || bitmap.isRecycled()) return;
        org.jetbrains.skia.Image img = bitmap.retainedSkiaImage();
        if (img == null) return;
        sk.drawImageRect(img,
                org.jetbrains.skia.Rect.makeLTRB(0, 0, bitmap.getWidth(), bitmap.getHeight()),
                org.jetbrains.skia.Rect.makeLTRB(x, y, x + bitmap.getWidth(), y + bitmap.getHeight()),
                sampling(paint), skPaint(paint), false);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, Rect dst, Paint paint) {
        if (bitmap == null || bitmap.isRecycled()) return;
        org.jetbrains.skia.Image img = bitmap.retainedSkiaImage();
        if (img == null) return;
        sk.drawImageRect(img,
                org.jetbrains.skia.Rect.makeLTRB(src.left, src.top, src.right, src.bottom),
                org.jetbrains.skia.Rect.makeLTRB(dst.left, dst.top, dst.right, dst.bottom),
                sampling(paint), skPaint(paint), false);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, RectF dst, Paint paint) {
        if (bitmap == null || bitmap.isRecycled()) return;
        org.jetbrains.skia.Image img = bitmap.retainedSkiaImage();
        if (img == null) return;
        sk.drawImageRect(img,
                org.jetbrains.skia.Rect.makeLTRB(src.left, src.top, src.right, src.bottom),
                org.jetbrains.skia.Rect.makeLTRB(dst.left, dst.top, dst.right, dst.bottom),
                sampling(paint), skPaint(paint), false);
    }

    public void drawBitmap(Bitmap bitmap, Matrix matrix, Paint paint) {
        if (bitmap == null || bitmap.isRecycled()) return;
        org.jetbrains.skia.Image img = bitmap.retainedSkiaImage();
        if (img == null) return;
        int token = save();
        applyAffine(matrix.asAffine());
        sk.drawImageRect(img,
                org.jetbrains.skia.Rect.makeLTRB(0, 0, bitmap.getWidth(), bitmap.getHeight()),
                org.jetbrains.skia.Rect.makeLTRB(0, 0, bitmap.getWidth(), bitmap.getHeight()),
                sampling(paint), skPaint(paint), false);
        restoreToCount(token);
    }

    public void drawRect(RectF rect, Paint paint) {
        sk.drawRect(org.jetbrains.skia.Rect.makeLTRB(rect.left, rect.top, rect.right, rect.bottom), skPaint(paint));
    }

    public void drawRect(Rect rect, Paint paint) {
        drawRect(new RectF(rect.left, rect.top, rect.right, rect.bottom), paint);
    }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        drawRect(new RectF(left, top, right, bottom), paint);
    }

    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        sk.drawCircle(cx, cy, radius, skPaint(paint));
    }

    public void drawPath(Path path, Paint paint) {
        if (path != null && sk != null) {
            sk.drawPath(path.skiaPath(), skPaint(paint));
        }
    }

    public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        if (rect != null && sk != null) {
            sk.drawRRect(org.jetbrains.skia.RRect.makeLTRB(rect.left, rect.top, rect.right, rect.bottom, rx, ry), skPaint(paint));
        }
    }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, Paint paint) {
        drawRoundRect(new RectF(left, top, right, bottom), rx, ry, paint);
    }

    public void drawText(String text, float x, float y, Paint paint) {
        if (text == null) return;
        float drawX = x;
        if (paint != null) {
            float textWidth = paint.skiaFont().measureTextWidth(text);
            if (paint.getTextAlign() == Paint.Align.CENTER) drawX = x - textWidth / 2f;
            else if (paint.getTextAlign() == Paint.Align.RIGHT) drawX = x - textWidth;
        }
        org.jetbrains.skia.Font font = paint != null ? paint.skiaFont() : defaultFont();
        org.jetbrains.skia.TextBlob blob = makeTextBlob(text, font);
        sk.drawTextBlob(blob, drawX, y, skPaint(paint));
    }

    private static org.jetbrains.skia.Font defaultFont() {
        org.jetbrains.skia.Font font = new org.jetbrains.skia.Font();
        font.setSize(12f);
        return font;
    }

    private static org.jetbrains.skia.TextBlob makeTextBlob(String text, org.jetbrains.skia.Font font) {
        short[] units = new short[text.length()];
        float[] xs = new float[text.length()];
        float x = 0f;
        for (int i = 0; i < text.length(); i++) {
            units[i] = (short) text.charAt(i);
            xs[i] = x;
            x += font.measureTextWidth(String.valueOf(text.charAt(i)));
        }
        return org.jetbrains.skia.TextBlob.Companion.makeFromPosH(units, xs, 0f, font);
    }

    public void drawLine(float x1, float y1, float x2, float y2, Paint paint) {
        sk.drawLine(x1, y1, x2, y2, skPaint(paint));
    }

    public void drawColor(int color) {
        sk.clear(color);
    }

    public int save() {
        skDepth++;
        sk.save();
        return skDepth;
    }

    public void restore() {
        if (skDepth > 0) {
            sk.restore();
            skDepth--;
        }
    }

    public void restoreToCount(int saveCount) {
        while (skDepth >= saveCount && skDepth > 0) restore();
    }

    public boolean clipRect(Rect rect) {
        sk.clipRect(org.jetbrains.skia.Rect.makeLTRB(rect.left, rect.top, rect.right, rect.bottom));
        return true;
    }

    public boolean clipRect(float left, float top, float right, float bottom) {
        sk.clipRect(org.jetbrains.skia.Rect.makeLTRB(left, top, right, bottom));
        return right > left && bottom > top;
    }

    public boolean clipRect(RectF rect) {
        sk.clipRect(org.jetbrains.skia.Rect.makeLTRB(rect.left, rect.top, rect.right, rect.bottom));
        return true;
    }

    public boolean clipRect(int left, int top, int right, int bottom) {
        sk.clipRect(org.jetbrains.skia.Rect.makeLTRB(left, top, right, bottom));
        return right > left && bottom > top;
    }

    public boolean getClipBounds(Rect bounds) {
        if (bounds != null) {
            bounds.set(0, 0, width, height);
        }
        return width > 0 && height > 0;
    }

    public void translate(float dx, float dy) {
        sk.translate(dx, dy);
    }

    public void scale(float sx, float sy) {
        sk.scale(sx, sy);
    }

    public void rotate(float degrees, float pivotX, float pivotY) {
        sk.translate(pivotX, pivotY);
        sk.rotate(degrees);
        sk.translate(-pivotX, -pivotY);
    }

    public void scale(float sx, float sy, float pivotX, float pivotY) {
        sk.translate(pivotX, pivotY);
        sk.scale(sx, sy);
        sk.translate(-pivotX, -pivotY);
    }

    public void rotate(float degrees) {
        sk.rotate(degrees);
    }

    public boolean concat(Matrix matrix) {
        applyAffine(matrix.asAffine());
        return true;
    }

    public int getWidth() {
        return width;
    }

    /**
     * Desktop Skia canvas is not an Android hardware-accelerated canvas.
     * Returning false steers Haze to its runCatching-guarded fallback
     * (no blur) instead of the RenderEffect path.
     */
    public boolean isHardwareAccelerated() {
        return false;
    }

    public int getHeight() {
        return height;
    }

    public int getMaximumBitmapWidth() { return 16384; }
    public int getMaximumBitmapHeight() { return 16384; }
}
