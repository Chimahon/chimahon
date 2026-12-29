package android.graphics.drawable;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/** Desktop Android runtime leaf: solid color drawable drawn into its bounds. */
public class ColorDrawable extends Drawable {
    private int color;

    public ColorDrawable() { }

    public ColorDrawable(int color) { this.color = color; }

    public void setColor(int color) { this.color = color; }
    public int getColor() { return color; }

    @Override
    public void draw(Canvas canvas) {
        android.graphics.Rect bounds = getBounds();
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        Paint paint = new Paint();
        paint.setColor(color);
        canvas.drawRect(new RectF(bounds), paint);
    }

    @Override
    public int getOpacity() {
        return -1;
    }
}
