package tachiyomi.decoder;

import android.graphics.Bitmap;
import android.graphics.Rect;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

/**
 * Desktop implementation of tachiyomi.decoder.ImageDecoder (yomihon
 * image-decoder), backed by Skia (the engine Android itself uses —
 * native WebP/JPEG/PNG decode) with an ImageIO region-decode fallback.
 * The decoded Skia image is cached per instance, so tile/region requests
 * only draw subsets instead of re-decoding.
 */
public final class ImageDecoder {
    public static final Companion Companion = new Companion();

    private byte[] bytes;
    private final int width;
    private final int height;
    private final org.jetbrains.skia.Image skiaImage;
    private boolean recycled;

    private ImageDecoder(byte[] bytes, int width, int height, org.jetbrains.skia.Image skiaImage) {
        this.bytes = bytes;
        this.width = width;
        this.height = height;
        this.skiaImage = skiaImage;
    }

    private ImageDecoder(byte[] bytes, int width, int height) {
        this(bytes, width, height, null);
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getOriginalWidth() { return width; }
    public int getOriginalHeight() { return height; }
    public int getCropX() { return 0; }
    public int getCropY() { return 0; }
    public boolean isRecycled() { return recycled; }

    public Bitmap decode() {
        return decode(null, 1);
    }

    public Bitmap decode(Rect rect) {
        return decode(rect, 1);
    }

    public Bitmap decode(Rect rect, int sampleSize) {
        if (skiaImage != null) {
            Bitmap decoded = decodeWithSkia(rect, sampleSize);
            if (decoded != null) return decoded;
        }
        return decodeWithImageIo(rect, sampleSize);
    }

    private Bitmap decodeWithSkia(Rect rect, int sampleSize) {
        org.jetbrains.skia.Image img = this.skiaImage;
        if (img == null || recycled) return null;
        org.jetbrains.skia.Bitmap target = null;
        org.jetbrains.skia.Surface surface = null;
        try {
            int rx = rect != null ? rect.left : 0;
            int ry = rect != null ? rect.top : 0;
            int rw = rect != null ? rect.width() : width;
            int rh = rect != null ? rect.height() : height;
            int sample = Math.max(1, sampleSize);
            int tw = Math.max(1, (rw + sample - 1) / sample);
            int th = Math.max(1, (rh + sample - 1) / sample);
            target = new org.jetbrains.skia.Bitmap();
            target.allocN32Pixels(tw, th, false);
            if (sample == 1 && rx >= 0 && ry >= 0 && rw > 0 && rh > 0) {
                if (img.readPixels(target, rx, ry)) {
                    Bitmap bmp = Bitmap.fromSkiaBitmapOwned(target);
                    target = null;
                    return bmp;
                }
            }
            surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(target.peekPixels());
            surface.getCanvas().drawImageRect(
                    img,
                    org.jetbrains.skia.Rect.makeLTRB(rx, ry, rx + rw, ry + rh),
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
        }
    }

    private Bitmap decodeWithImageIo(Rect rect, int sampleSize) {
        try {
            if (bytes == null) throw new IOException("No encoded bytes");
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(detectFormatName(bytes));
            if (!readers.hasNext()) throw new IOException("No ImageReader for format");
            ImageReader reader = readers.next();
            try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                reader.setInput(iis);
                ImageReadParam param = reader.getDefaultReadParam();
                if (rect != null) {
                    param.setSourceRegion(new java.awt.Rectangle(rect.left, rect.top, rect.width(), rect.height()));
                }
                int s = Math.max(1, sampleSize);
                if (s > 1) param.setSourceSubsampling(s, s, 0, 0);
                BufferedImage img = reader.read(0, param);
                return new Bitmap(img, Bitmap.Config.ARGB_8888);
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new RuntimeException("ImageDecoder.decode failed", e);
        }
    }

    public static Bitmap decode$default(ImageDecoder self, Rect rect, int sampleSize, int mask, Object marker) {
        if ((mask & 1) != 0) rect = new Rect(0, 0, self.width, self.height);
        if ((mask & 2) != 0) sampleSize = 1;
        return self.decode(rect, sampleSize);
    }

    public void recycle() {
        recycled = true;
        bytes = null;
        if (skiaImage != null) {
            try { skiaImage.close(); } catch (Throwable ignored) { }
        }
    }

    private static String detectFormatName(byte[] b) {
        ImageType t = sniff(b);
        if (t == null) return "JPEG";
        switch (t.getFormat()) {
            case Jpeg: return "JPEG";
            case Png: return "PNG";
            case Gif: return "GIF";
            case Webp: return "WEBP";
            default: return "JPEG";
        }
    }

    static ImageType sniff(byte[] b) {
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'I' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return new ImageType(Format.Webp, false);
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return new ImageType(Format.Png, false);
        }
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
            return new ImageType(Format.Gif, false);
        }
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            String brand = new String(b, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
            if (brand.contains("avif")) return new ImageType(Format.Avif, false);
            return new ImageType(Format.Heif, false);
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return new ImageType(Format.Jpeg, false);
        }
        return null;
    }

    public static final class Companion {
        public ImageDecoder newInstance(InputStream inputStream) {
            return newInstance(inputStream, false, null);
        }

        public ImageDecoder newInstance(InputStream inputStream, boolean cropBorders) {
            return newInstance(inputStream, cropBorders, null);
        }

        public ImageDecoder newInstance(InputStream inputStream, boolean cropBorders, byte[] displayProfile) {
            try {
                byte[] bytes = inputStream.readAllBytes();
                org.jetbrains.skia.Image skia = null;
                try {
                    skia = org.jetbrains.skia.Image.Companion.makeFromEncoded(bytes);
                } catch (Throwable ignored) {
                    skia = null;
                }
                if (skia != null) {
                    return new ImageDecoder(null, skia.getWidth(), skia.getHeight(), skia);
                }
                Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(
                        new ImageDecoder(bytes, 1, 1).detectFormatName(bytes));
                int w = 0, h = 0;
                if (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                        reader.setInput(iis, true, true);
                        w = reader.getWidth(0);
                        h = reader.getHeight(0);
                    } finally {
                        reader.dispose();
                    }
                }
                return new ImageDecoder(bytes, w, h);
            } catch (IOException e) {
                throw new RuntimeException("ImageDecoder.newInstance failed", e);
            }
        }

        public static ImageDecoder newInstance$default(
                Companion self,
                InputStream inputStream,
                boolean cropBorders,
                byte[] displayProfile,
                int mask,
                Object marker) {
            if ((mask & 2) != 0) cropBorders = false;
            if ((mask & 4) != 0) displayProfile = null;
            return self.newInstance(inputStream, cropBorders, displayProfile);
        }

        public ImageType findType(byte[] bytes) {
            return sniff(bytes);
        }
    }
}
