package android.graphics;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import javax.imageio.ImageIO;

/**
 * Desktop Android runtime leaf: Skia-backed bitmap (the same engine Android
 * uses). Pixels live in a Skia bitmap; no hand-rolled pixel caches — Skia
 * owns storage, scaling, filtering and encoding.
 */
public class Bitmap {

    public enum Config {
        ALPHA_8,
        RGB_565,
        ARGB_4444,
        ARGB_8888,
        RGBA_F16,
        HARDWARE
    }

    public enum CompressFormat {
        JPEG,
        PNG,
        WEBP,
        WEBP_LOSSY,
        WEBP_LOSSLESS
    }

    private final org.jetbrains.skia.Bitmap skBitmap;
    private final int width;
    private final int height;
    private final Config config;
    private final boolean mutable;
    private boolean recycled;
    private transient org.jetbrains.skia.Image cachedSkiaImage;

    private Bitmap(org.jetbrains.skia.Bitmap skBitmap, Config config) {
        this.skBitmap = skBitmap;
        this.width = skBitmap.getImageInfo().getWidth();
        this.height = skBitmap.getImageInfo().getHeight();
        this.config = config != null ? config : Config.ARGB_8888;
        this.mutable = !skBitmap.isImmutable();
    }

    private Bitmap(int width, int height, Config config) {
        this.skBitmap = new org.jetbrains.skia.Bitmap();
        this.skBitmap.allocN32Pixels(width, height, false);
        this.skBitmap.erase(0);
        this.width = width;
        this.height = height;
        this.config = config != null ? config : Config.ARGB_8888;
        this.mutable = true;
    }

    public Bitmap(BufferedImage image, Config config) {
        this(image.getWidth(), image.getHeight(), config);
        int[] pixels = new int[width * height];
        image.getRGB(0, 0, width, height, pixels, 0, width);
        writePixels(pixels);
    }

    private void writePixels(int[] argb) {
        invalidateCachedImage();
        byte[] bgra = packBgraPremul(argb, argb.length);
        org.jetbrains.skia.Image image = org.jetbrains.skia.Image.Companion.makeRaster(
                org.jetbrains.skia.ImageInfo.Companion.makeN32Premul(width, height), bgra, width * 4);
        org.jetbrains.skia.Surface surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(skBitmap.peekPixels());
        try {
            surface.getCanvas().drawImage(image, 0f, 0f);
        } finally {
            image.close();
            surface.close();
        }
    }

    synchronized void invalidateCachedImage() {
        if (cachedSkiaImage != null) {
            try { cachedSkiaImage.close(); } catch (Throwable ignored) { }
            cachedSkiaImage = null;
        }
    }

    /** Cached immutable Skia Image for fast repeated draws; owned by this Bitmap. */
    synchronized org.jetbrains.skia.Image retainedSkiaImage() {
        if (recycled) return null;
        if (cachedSkiaImage == null) {
            cachedSkiaImage = org.jetbrains.skia.Image.Companion.makeFromBitmap(skBitmap);
        }
        return cachedSkiaImage;
    }

    private int[] readPixelsArray() {
        byte[] bgra = skBitmap.peekPixels().getBuffer().getBytes();
        return unpackBgraPremul(bgra, width * height);
    }

    org.jetbrains.skia.Pixmap peekSkiaPixmap() {
        return skBitmap.peekPixels();
    }

    /** Owned clone of the backing Skia bitmap (for Coil BitmapImage bridging). */
    public org.jetbrains.skia.Bitmap skiaBitmapClone() {
        return skBitmap.makeClone();
    }

    /** Wraps a clone of the given Skia bitmap as an Android bitmap leaf. */
    public static Bitmap fromSkiaBitmap(org.jetbrains.skia.Bitmap skiaBitmap) {
        return new Bitmap(skiaBitmap.makeClone(), Config.ARGB_8888);
    }

    /** Takes direct ownership of an already-allocated Skia bitmap without cloning. */
    public static Bitmap fromSkiaBitmapOwned(org.jetbrains.skia.Bitmap skiaBitmap) {
        skiaBitmap.setImmutable();
        return new Bitmap(skiaBitmap, Config.ARGB_8888);
    }

    /** Fresh Skia image view over this bitmap's pixels. Caller owns and must close it. */
    public org.jetbrains.skia.Image skiaImage() {
        return org.jetbrains.skia.Image.Companion.makeFromBitmap(skBitmap);
    }

    public static Bitmap createBitmap(int width, int height, Config config) {
        return new Bitmap(width, height, config);
    }

    public static Bitmap createBitmap(Bitmap src) {
        return new Bitmap(src.skBitmap.makeClone(), src.config);
    }

    public static Bitmap createBitmap(Bitmap src, int x, int y, int width, int height) {
        if (src == null || width <= 0 || height <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        Bitmap target = new Bitmap(width, height, src.config);
        org.jetbrains.skia.Image image = src.skiaImage();
        org.jetbrains.skia.Surface surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(target.skBitmap.peekPixels());
        try {
            surface.getCanvas().drawImageRect(
                    image,
                    org.jetbrains.skia.Rect.makeLTRB(x, y, x + width, y + height),
                    org.jetbrains.skia.Rect.makeLTRB(0, 0, width, height),
                    org.jetbrains.skia.SamplingMode.Companion.getDEFAULT(),
                    null, true);
        } finally {
            image.close();
            surface.close();
        }
        return target;
    }

    public static Bitmap createBitmap(Bitmap src, int x, int y, int width, int height, Matrix m, boolean filter) {
        Bitmap cropped = createBitmap(src, x, y, width, height);
        if (m == null) return cropped;
        java.awt.geom.AffineTransform af = m.asAffine();
        if (af.isIdentity()) return cropped;
        RectF bounds = new RectF(0, 0, width, height);
        m.mapRect(bounds);
        int outW = Math.max(1, Math.round(bounds.width()));
        int outH = Math.max(1, Math.round(bounds.height()));
        Bitmap target = new Bitmap(outW, outH, src.config);
        Canvas canvas = new Canvas(target);
        canvas.translate(-bounds.left, -bounds.top);
        Paint p = new Paint();
        p.setFilterBitmap(filter);
        canvas.drawBitmap(cropped, m, p);
        cropped.recycle();
        return target;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }

    public static Bitmap createBitmap(int[] colors, int width, int height, Config config) {
        Bitmap bitmap = new Bitmap(width, height, config);
        if (colors != null) {
            int[] copy = new int[width * height];
            System.arraycopy(colors, 0, copy, 0, Math.min(colors.length, copy.length));
            bitmap.writePixels(copy);
        }
        return bitmap;
    }

    public static Bitmap createScaledBitmap(Bitmap src, int dstWidth, int dstHeight, boolean filter) {
        org.jetbrains.skia.Bitmap target = new org.jetbrains.skia.Bitmap();
        target.allocN32Pixels(dstWidth, dstHeight, false);
        org.jetbrains.skia.Surface surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(target.peekPixels());
        org.jetbrains.skia.Image image = src.skiaImage();
        try {
            surface.getCanvas().drawImageRect(
                    image,
                    org.jetbrains.skia.Rect.makeLTRB(0, 0, src.width, src.height),
                    org.jetbrains.skia.Rect.makeLTRB(0, 0, dstWidth, dstHeight),
                    filter
                            ? org.jetbrains.skia.SamplingMode.Companion.getLINEAR()
                            : org.jetbrains.skia.SamplingMode.Companion.getDEFAULT(),
                    null, false);
        } finally {
            image.close();
            surface.close();
        }
        target.setImmutable();
        return new Bitmap(target, src.config);
    }

    public static Bitmap fromPixels(int width, int height, int[] pixels) {
        Bitmap bitmap = new Bitmap(width, height, Config.ARGB_8888);
        if (pixels != null) bitmap.writePixels(pixels);
        return bitmap;
    }

    /** ARGB ints -> premultiplied BGRA bytes (Skia N32Premul layout). */
    public static byte[] packBgraPremul(int[] argb, int count) {
        byte[] out = new byte[count * 4];
        for (int i = 0; i < count; i++) {
            int c = argb[i];
            int a = c >>> 24;
            int o = i * 4;
            out[o] = (byte) (((c & 0xFF) * a) / 255);
            out[o + 1] = (byte) ((((c >>> 8) & 0xFF) * a) / 255);
            out[o + 2] = (byte) ((((c >>> 16) & 0xFF) * a) / 255);
            out[o + 3] = (byte) a;
        }
        return out;
    }

    /** Premultiplied BGRA bytes -> ARGB ints (unpremultiplied). */
    public static int[] unpackBgraPremul(byte[] bgra, int count) {
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            int o = i * 4;
            int a = bgra[o + 3] & 0xFF;
            if (a == 0) {
                out[i] = 0;
            } else if (a == 255) {
                out[i] = (a << 24) | ((bgra[o + 2] & 0xFF) << 16) | ((bgra[o + 1] & 0xFF) << 8) | (bgra[o] & 0xFF);
            } else {
                int r = Math.min(255, ((bgra[o + 2] & 0xFF) * 255) / a);
                int g = Math.min(255, ((bgra[o + 1] & 0xFF) * 255) / a);
                int b = Math.min(255, ((bgra[o] & 0xFF) * 255) / a);
                out[i] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return out;
    }

    /** Decodes encoded image bytes with Skia; returns null when Skia cannot decode. */
    public static Bitmap decodeWithSkia(byte[] encoded, int sampleSize) {
        org.jetbrains.skia.Image image = null;
        try {
            image = org.jetbrains.skia.Image.Companion.makeFromEncoded(encoded);
            if (image == null) return null;
            int iw = image.getWidth();
            int ih = image.getHeight();
            int sample = Math.max(1, sampleSize);
            int tw = sample == 1 ? iw : Math.max(1, (iw + sample - 1) / sample);
            int th = sample == 1 ? ih : Math.max(1, (ih + sample - 1) / sample);
            org.jetbrains.skia.Bitmap target = new org.jetbrains.skia.Bitmap();
            target.allocN32Pixels(tw, th, false);
            if (sample == 1) {
                if (!image.readPixels(target, 0, 0)) {
                    target.close();
                    return null;
                }
                target.setImmutable();
                return new Bitmap(target, Config.ARGB_8888);
            }
            org.jetbrains.skia.Surface surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(target.peekPixels());
            try {
                surface.getCanvas().drawImageRect(
                        image,
                        org.jetbrains.skia.Rect.makeLTRB(0, 0, iw, ih),
                        org.jetbrains.skia.Rect.makeLTRB(0, 0, tw, th),
                        org.jetbrains.skia.SamplingMode.Companion.getLINEAR(),
                        null, true);
            } finally {
                surface.close();
            }
            target.setImmutable();
            return new Bitmap(target, Config.ARGB_8888);
        } catch (Throwable t) {
            return null;
        } finally {
            if (image != null) { try { image.close(); } catch (Throwable ignored) { } }
        }
    }

    /** AWT view of this bitmap (legacy/codec interop paths). */
    public BufferedImage image() {
        BufferedImage img = new BufferedImage(Math.max(1, width), Math.max(1, height), BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, width, height, readPixelsArray(), 0, width);
        return img;
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public Config getConfig() { return config; }
    public int getByteCount() { return width * height * 4; }
    public int getAllocationByteCount() { return getByteCount(); }
    public int getRowBytes() { return width * 4; }
    public boolean isMutable() { return mutable; }
    public boolean hasAlpha() { return config != Config.RGB_565; }
    public void setHasAlpha(boolean hasAlpha) { }
    public boolean isRecycled() { return recycled; }
    public boolean isRecyclable() { return true; }

    public void recycle() {
        if (!recycled) {
            recycled = true;
            invalidateCachedImage();
            try { skBitmap.close(); } catch (Throwable ignored) { }
        }
    }

    public void eraseColor(int color) {
        invalidateCachedImage();
        skBitmap.erase(color);
    }

    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0;
        return skBitmap.peekPixels().getColor(x, y);
    }

    public void setPixel(int x, int y, int color) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        invalidateCachedImage();
        org.jetbrains.skia.Surface surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(skBitmap.peekPixels());
        try {
            org.jetbrains.skia.Paint paint = new org.jetbrains.skia.Paint();
            paint.setColor(color);
            surface.getCanvas().drawRect(org.jetbrains.skia.Rect.makeLTRB(x, y, x + 1, y + 1), paint);
            paint.close();
        } finally {
            surface.close();
        }
    }

    public void getPixels(int[] out, int offset, int stride, int x, int y, int w, int h) {
        if (out == null) return;
        int[] all = readPixelsArray();
        for (int row = 0; row < h; row++) {
            int sy = y + row;
            if (sy < 0 || sy >= height) continue;
            for (int col = 0; col < w; col++) {
                int sx = x + col;
                int dst = offset + row * stride + col;
                if (sx >= 0 && sx < width && dst >= 0 && dst < out.length) {
                    out[dst] = all[sy * width + sx];
                }
            }
        }
    }

    public void setPixels(int[] in, int offset, int stride, int x, int y, int w, int h) {
        if (in == null) return;
        int[] all = readPixelsArray();
        for (int row = 0; row < h; row++) {
            int dy = y + row;
            if (dy < 0 || dy >= height) continue;
            for (int col = 0; col < w; col++) {
                int dx = x + col;
                int src = offset + row * stride + col;
                if (dx >= 0 && dx < width && src >= 0 && src < in.length) {
                    all[dy * width + dx] = in[src];
                }
            }
        }
        writePixels(all);
    }

    public void copyPixelsToBuffer(java.nio.ByteBuffer dst) {
        int[] all = readPixelsArray();
        for (int p : all) {
            // Android ARGB_8888 buffer byte order is R, G, B, A.
            dst.put((byte) (p >>> 16));
            dst.put((byte) (p >>> 8));
            dst.put((byte) p);
            dst.put((byte) (p >>> 24));
        }
    }

    public void copyPixelsFromBuffer(java.nio.Buffer src) {
        if (src instanceof java.nio.ByteBuffer bb) {
            copyPixelsFromBuffer(bb);
        }
    }

    public void copyPixelsFromBuffer(java.nio.ByteBuffer src) {
        int[] all = new int[width * height];
        for (int i = 0; i < all.length; i++) {
            // Android ARGB_8888 buffer byte order is R, G, B, A.
            int r = src.get() & 0xff;
            int g = src.get() & 0xff;
            int b = src.get() & 0xff;
            int a = src.get() & 0xff;
            all[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        writePixels(all);
    }

    public Bitmap copy(Config config, boolean isMutable) {
        org.jetbrains.skia.Bitmap clone = skBitmap.makeClone();
        if (!isMutable) clone.setImmutable();
        return new Bitmap(clone, config != null ? config : this.config);
    }

    public boolean compress(CompressFormat format, int quality, OutputStream stream) {
        try {
            String fmt = format == CompressFormat.JPEG ? "jpg"
                    : (format == CompressFormat.WEBP || format == CompressFormat.WEBP_LOSSY || format == CompressFormat.WEBP_LOSSLESS) ? "webp"
                    : "png";
            BufferedImage img = image();
            if (!ImageIO.write(img, fmt, stream)) {
                ImageIO.write(img, "png", stream);
            }
            stream.flush();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
