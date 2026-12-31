package android.text;

import android.graphics.Canvas;

import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: simple single-column text layout. */
public abstract class Layout {

    public enum Alignment {
        ALIGN_NORMAL,
        ALIGN_CENTER,
        ALIGN_OPPOSITE
    }

    protected CharSequence text;
    protected TextPaint paint;
    protected int width;
    protected Alignment alignment = Alignment.ALIGN_NORMAL;

    public CharSequence getText() { return text; }
    public TextPaint getPaint() { return paint; }
    public int getWidth() { return width; }
    public Alignment getAlignment() { return alignment; }
    public abstract int getHeight();
    public abstract int getLineCount();
    public abstract int getLineStart(int line);
    public abstract int getLineEnd(int line);
    public abstract int getLineTop(int line);
    public abstract int getLineBottom(int line);
    public abstract int getLineBaseline(int line);
    public abstract float getLineLeft(int line);
    public abstract float getLineRight(int line);
    public abstract int getLineForVertical(int vertical);
    public abstract float getPrimaryHorizontal(int offset);
    public abstract float getSecondaryHorizontal(int offset);
    public abstract int getLineForOffset(int offset);
    public abstract void draw(Canvas canvas);

    public int getLineHeight(int line) { return getLineBottom(line) - getLineTop(line); }

    public float getLineWidth(int line) { return getLineRight(line) - getLineLeft(line); }

    public int getOffsetForHorizontal(int line, float x) {
        int start = getLineStart(line);
        int end = getLineEnd(line);
        if (end <= start) return start;
        float left = getLineLeft(line);
        float right = getLineRight(line);
        float fraction = right > left ? (x - left) / (right - left) : 0f;
        int offset = start + Math.round(fraction * (end - start));
        return Math.max(start, Math.min(end, offset));
    }

    public int getOffsetToLeftOf(int offset) { return Math.max(0, offset - 1); }
    public int getOffsetToRightOf(int offset) {
        return Math.min(text != null ? text.length() : 0, offset + 1);
    }

    public int getParagraphDirection(int line) { return 1; }
    public boolean isRtlCharAt(int offset) { return false; }
    public float getSpacingAdd() { return 0f; }
    public float getSpacingMultiplier() { return 1f; }

    public static float getDesiredWidth(CharSequence source, TextPaint paint) {
        if (source == null || paint == null) return 0f;
        return paint.measureText(source.toString());
    }

    public static float getDesiredWidth(CharSequence source, int start, int end, TextPaint paint) {
        if (source == null || paint == null) return 0f;
        return paint.measureText(source.subSequence(start, end).toString());
    }
}
