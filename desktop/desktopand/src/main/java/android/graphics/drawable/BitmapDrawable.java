package android.graphics.drawable;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

/** Desktop Android runtime leaf: bitmap drawable drawn into its bounds. */
public class BitmapDrawable extends Drawable {
    private Bitmap bitmap;

    public BitmapDrawable() { }

    public BitmapDrawable(Bitmap bitmap) { this.bitmap = bitmap; }

    public BitmapDrawable(android.content.res.Resources res, Bitmap bitmap) { this.bitmap = bitmap; }

    public Bitmap getBitmap() { return bitmap; }
    public void setBitmap(Bitmap bitmap) { this.bitmap = bitmap; }

    @Override
    public void draw(Canvas canvas) {
        if (bitmap == null || bitmap.isRecycled()) return;
        Rect dst = getBounds();
        if (dst.width() <= 0 || dst.height() <= 0) return;
        Rect src = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
        canvas.drawBitmap(bitmap, src, dst, new Paint());
    }

    @Override
    public int getIntrinsicWidth() {
        return bitmap != null ? bitmap.getWidth() : -1;
    }

    @Override
    public int getIntrinsicHeight() {
        return bitmap != null ? bitmap.getHeight() : -1;
    }

    @Override
    public int getOpacity() {
        return -1;
    }
}
