package android.graphics.drawable;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

/** Desktop Android runtime leaf: GradientDrawable. */
public class GradientDrawable extends Drawable {
    public static final int RECTANGLE = 0;
    public static final int OVAL = 1;
    public static final int LINE = 2;
    public static final int RING = 3;

    public enum Orientation {
        TOP_BOTTOM,
        TR_BL,
        RIGHT_LEFT,
        BR_TL,
        BOTTOM_TOP,
        BL_TR,
        LEFT_RIGHT,
        TL_BR
    }

    private int shape = RECTANGLE;
    private int color;
    private int[] colors;
    private Orientation orientation = Orientation.TOP_BOTTOM;

    public GradientDrawable() { }

    public GradientDrawable(Orientation orientation, int[] colors) {
        this.orientation = orientation != null ? orientation : Orientation.TOP_BOTTOM;
        this.colors = colors;
        if (colors != null && colors.length > 0) this.color = colors[0];
    }

    public void setShape(int shape) { this.shape = shape; }
    public int getShape() { return shape; }
    public void setColor(int argb) { this.color = argb; }
    public void setColors(int[] colors) { this.colors = colors; }
    public void setCornerRadius(float radius) { }
    public void setStroke(int width, int color) { }

    @Override
    public void draw(Canvas canvas) {
        if (canvas == null || color == 0) return;
        Rect b = getBounds();
        if (b == null || b.isEmpty()) return;
        Paint p = new Paint();
        p.setColor(color);
        canvas.drawRect(b, p);
    }
}
