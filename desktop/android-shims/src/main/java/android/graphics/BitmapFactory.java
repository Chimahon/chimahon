package android.graphics;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import javax.imageio.ImageIO;

/**
 * Desktop Android runtime leaf: Skia-backed decode (same engine Android
 * uses — native WebP/JPEG/PNG), ImageIO fallback for formats Skia rejects.
 */
public class BitmapFactory {

    public static class Options {
        public int outWidth = -1;
        public int outHeight = -1;
        public String outMimeType;
        public boolean inJustDecodeBounds;
        public int inSampleSize = 1;
        public Bitmap.Config inPreferredConfig;
        public boolean inMutable;
    }

    public static Bitmap decodeStream(InputStream is) {
        return decodeStream(is, null, null);
    }

    public static Bitmap decodeStream(InputStream is, Rect pad, Options opts) {
        if (is == null) return null;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return decodeByteArray(bos.toByteArray(), 0, bos.size(), opts);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        return decodeByteArray(data, offset, length, null);
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length, Options opts) {
        if (data == null || length <= 0) return null;
        byte[] slice = offset == 0 && length == data.length
                ? data
                : java.util.Arrays.copyOfRange(data, offset, offset + length);
        Bitmap decoded = decodeWithSkia(slice, opts);
        if (decoded != null) return decoded;
        return decodeWithImageIo(slice, opts);
    }

    public static Bitmap decodeResource(android.content.res.Resources res, int id) {
        if (res == null) return null;
        try {
            java.io.InputStream is = res.openRawResource(id);
            if (is == null) return null;
            try { return decodeStream(is); } finally { is.close(); }
        } catch (Throwable t) {
            return null;
        }
    }

    public static Bitmap decodeFile(String pathName) {
        return decodeFile(pathName, null);
    }

    public static Bitmap decodeFile(String pathName, Options opts) {
        if (pathName == null) return null;
        File f = new File(pathName);
        if (!f.isFile()) return null;
        try {
            return decodeByteArray(Files.readAllBytes(f.toPath()), 0, (int) f.length(), opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeWithSkia(byte[] bytes, Options opts) {
        org.jetbrains.skia.Image image = null;
        org.jetbrains.skia.Bitmap target = null;
        org.jetbrains.skia.Surface surface = null;
        try {
            image = org.jetbrains.skia.Image.Companion.makeFromEncoded(bytes);
            if (image == null) return null;
            int iw = image.getWidth();
            int ih = image.getHeight();
            if (opts != null) {
                opts.outWidth = iw;
                opts.outHeight = ih;
            }
            if (opts != null && opts.inJustDecodeBounds) return null;
            int sample = opts != null ? Math.max(1, opts.inSampleSize) : 1;
            int tw = Math.max(1, (iw + sample - 1) / sample);
            int th = Math.max(1, (ih + sample - 1) / sample);
            target = new org.jetbrains.skia.Bitmap();
            target.allocN32Pixels(tw, th, false);
            if (sample == 1) {
                if (image.readPixels(target, 0, 0)) {
                    Bitmap bmp = Bitmap.fromSkiaBitmapOwned(target);
                    target = null;
                    return bmp;
                }
            }
            surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(target.peekPixels());
            surface.getCanvas().drawImageRect(
                    image,
                    org.jetbrains.skia.Rect.makeLTRB(0, 0, iw, ih),
                    org.jetbrains.skia.Rect.makeLTRB(0, 0, tw, th),
                    org.jetbrains.skia.SamplingMode.Companion.getLINEAR(),
                    null, true);
            surface.close();
            surface = null;
            Bitmap bmp = Bitmap.fromSkiaBitmapOwned(target);
            target = null;
            return bmp;
        } catch (Throwable t) {
            return null;
        } finally {
            if (surface != null) { try { surface.close(); } catch (Throwable ignored) { } }
            if (target != null) { try { target.close(); } catch (Throwable ignored) { } }
            if (image != null) { try { image.close(); } catch (Throwable ignored) { } }
        }
    }

    private static Bitmap decodeWithImageIo(byte[] bytes, Options opts) {
        try {
            java.awt.image.BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (img == null) return null;
            int w = img.getWidth();
            int h = img.getHeight();
            if (opts != null) {
                opts.outWidth = w;
                opts.outHeight = h;
            }
            if (opts != null && opts.inJustDecodeBounds) return null;
            Bitmap bitmap = new Bitmap(img, Bitmap.Config.ARGB_8888);
            int sample = opts != null ? Math.max(1, opts.inSampleSize) : 1;
            if (sample > 1) {
                int tw = Math.max(1, w / sample);
                int th = Math.max(1, h / sample);
                return Bitmap.createScaledBitmap(bitmap, tw, th, true);
            }
            return bitmap;
        } catch (Throwable t) {
            return null;
        }
    }
}
