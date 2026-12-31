package android.graphics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Desktop Android runtime leaf: Skia-backed BitmapRegionDecoder. */
public final class BitmapRegionDecoder {
    private Bitmap full;
    private boolean recycled;

    private BitmapRegionDecoder(Bitmap full) {
        this.full = full;
    }

    public static BitmapRegionDecoder newInstance(InputStream is) throws IOException {
        return newInstance(is, false);
    }

    public static BitmapRegionDecoder newInstance(InputStream is, boolean isShareable) throws IOException {
        if (is == null) throw new IOException("null input stream");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) >= 0) out.write(buf, 0, n);
        Bitmap bmp = Bitmap.decodeWithSkia(out.toByteArray(), 1);
        if (bmp == null) throw new IOException("Failed to decode image for BitmapRegionDecoder");
        return new BitmapRegionDecoder(bmp);
    }

    public int getWidth() { return full != null ? full.getWidth() : 0; }
    public int getHeight() { return full != null ? full.getHeight() : 0; }

    public Bitmap decodeRegion(Rect rect, BitmapFactory.Options options) {
        if (recycled || full == null || rect == null) return null;
        int x = Math.max(0, rect.left);
        int y = Math.max(0, rect.top);
        int w = Math.min(rect.right, full.getWidth()) - x;
        int h = Math.min(rect.bottom, full.getHeight()) - y;
        if (w <= 0 || h <= 0) return null;
        Bitmap region = Bitmap.createBitmap(full, x, y, w, h);
        if (options != null && options.inSampleSize > 1) {
            int sw = Math.max(1, w / options.inSampleSize);
            int sh = Math.max(1, h / options.inSampleSize);
            Bitmap scaled = Bitmap.createScaledBitmap(region, sw, sh, true);
            region.recycle();
            return scaled;
        }
        return region;
    }

    public void recycle() {
        if (!recycled) {
            recycled = true;
            if (full != null) {
                full.recycle();
                full = null;
            }
        }
    }

    public boolean isRecycled() { return recycled; }
}
