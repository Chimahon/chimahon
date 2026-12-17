package android.text;

import android.graphics.Paint;

/** Desktop Android runtime leaf: TextPaint (Paint plus text metadata). */
public class TextPaint extends Paint {
    public int bgColor;
    public int baselineShift;
    public int linkColor;
    public int[] drawableState;

    public TextPaint() {
        super();
    }

    public TextPaint(int flags) {
        super(flags);
    }

    public TextPaint(Paint p) {
        super();
    }

    public void set(TextPaint tp) {
        if (tp == null) return;
        setColor(tp.getColor());
        setAlpha(tp.getAlpha());
        setAntiAlias(tp.isAntiAlias());
        setTextSize(tp.getTextSize());
        setStyle(tp.getStyle());
        setStrokeWidth(tp.getStrokeWidth());
        setTextAlign(tp.getTextAlign());
        bgColor = tp.bgColor;
        baselineShift = tp.baselineShift;
        linkColor = tp.linkColor;
        drawableState = tp.drawableState;
    }

    public void set(TextPaint tp, boolean clear) {
        set(tp);
    }
}
