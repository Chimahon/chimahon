package android.widget;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Desktop Android runtime leaf: minimal text view (used by reader loading/error containers). */
public class TextView extends View {
    public enum BufferType {
        NORMAL,
        SPANNABLE,
        EDITABLE
    }

    private CharSequence text = "";
    private int textColor = isNightMode() ? 0xFFFFFFFF : 0xFF000000;
    private float textSize = 16f;
    private int gravity;
    private final Paint paint = new Paint();

    public TextView(Context context) {
        super(context);
    }

    public TextView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TextView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs);
    }

    public TextView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs);
    }

    private boolean isNightMode() {
        int uiMode = getContext().getResources().getConfiguration().uiMode;
        return (uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    public void setText(CharSequence text) {
        CharSequence before = getText();
        this.text = text != null ? text : "";
        java.util.List<android.text.TextWatcher> watchers = new java.util.ArrayList<>(textWatchers);
        for (android.text.TextWatcher watcher : watchers) {
            watcher.beforeTextChanged(before, 0, before.length(), this.text.length());
        }
        onTextReplaced(this.text);
        for (android.text.TextWatcher watcher : watchers) {
            watcher.onTextChanged(getText(), 0, before.length(), this.text.length());
        }
        if (!watchers.isEmpty()) {
            CharSequence current = getText();
            android.text.Editable editable = current instanceof android.text.Editable
                ? (android.text.Editable) current
                : new android.text.Editable.SimpleEditable(current);
            for (android.text.TextWatcher watcher : watchers) watcher.afterTextChanged(editable);
        }
        requestLayout();
        invalidate();
    }

    /** Lets EditText swap its Editable between the before/after watcher callbacks. */
    void onTextReplaced(CharSequence text) { }

    public void setText(CharSequence text, BufferType type) {
        setText(text);
    }

    public void append(CharSequence text) {
        if (text != null) {
            setText((this.text != null ? this.text.toString() : "") + text);
        }
    }

    public void append(CharSequence text, int start, int end) {
        if (text != null) {
            append(text.subSequence(start, end));
        }
    }

    public CharSequence getText() {
        return text;
    }

    public void setText(int resid) {
        setText(android.content.res.Resources.lookup(resid));
    }

    public void setTextColor(int color) {
        this.textColor = color;
    }

    public int getCurrentTextColor() {
        return textColor;
    }

    public void setTextSize(float size) {
        this.textSize = size;
    }

    public void setTextSize(int unit, float size) {
        this.textSize = size;
    }

    public void setGravity(int gravity) {
        this.gravity = gravity;
    }

    public int getGravity() {
        return gravity;
    }

    public void setTypeface(Object typeface) { }

    public void setTypeface(Object typeface, int style) { }

    public void setSingleLine() { }

    public void setSingleLine(boolean singleLine) { }

    public void setMaxLines(int maxLines) { }

    public void setMinLines(int minLines) { }

    public void setEllipsize(Object where) { }

    public void setLineSpacing(float add, float mult) { }
    public void setCompoundDrawablePadding(int pad) { }
    public void setCompoundDrawables(
            android.graphics.drawable.Drawable left,
            android.graphics.drawable.Drawable top,
            android.graphics.drawable.Drawable right,
            android.graphics.drawable.Drawable bottom) { }
    public void setTextIsSelectable(boolean selectable) { }

    private int highlightColor;
    private android.graphics.drawable.Drawable textSelectHandle;
    private android.graphics.drawable.Drawable textSelectHandleLeft;
    private android.graphics.drawable.Drawable textSelectHandleRight;

    public int getHighlightColor() { return highlightColor; }
    public void setHighlightColor(int color) { this.highlightColor = color; }
    public boolean hasSelection() { return false; }
    public int getSelectionStart() { return -1; }
    public int getSelectionEnd() { return -1; }
    public android.graphics.drawable.Drawable getTextSelectHandle() { return textSelectHandle; }
    public void setTextSelectHandle(android.graphics.drawable.Drawable d) { this.textSelectHandle = d; }
    public void setTextSelectHandle(int resId) { }
    public android.graphics.drawable.Drawable getTextSelectHandleLeft() { return textSelectHandleLeft; }
    public void setTextSelectHandleLeft(android.graphics.drawable.Drawable d) { this.textSelectHandleLeft = d; }
    public void setTextSelectHandleLeft(int resId) { }
    public android.graphics.drawable.Drawable getTextSelectHandleRight() { return textSelectHandleRight; }
    public void setTextSelectHandleRight(android.graphics.drawable.Drawable d) { this.textSelectHandleRight = d; }
    public void setTextSelectHandleRight(int resId) { }

    private final java.util.List<android.text.TextWatcher> textWatchers = new java.util.ArrayList<>();
    private CharSequence hint;
    private CharSequence error;
    private int inputType;
    private int imeOptions;

    public void addTextChangedListener(android.text.TextWatcher watcher) { textWatchers.add(watcher); }
    public void removeTextChangedListener(android.text.TextWatcher watcher) { textWatchers.remove(watcher); }
    public void setHint(CharSequence hint) { this.hint = hint; }
    public CharSequence getHint() { return hint; }
    public void setError(CharSequence error) { this.error = error; }
    public CharSequence getError() { return error; }
    public void setInputType(int type) { this.inputType = type; }
    public int getInputType() { return inputType; }
    public void setImeOptions(int imeOptions) { this.imeOptions = imeOptions; }
    public int getImeOptions() { return imeOptions; }
    public void setHorizontallyScrolling(boolean whether) { }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        String s = text != null ? text.toString() : "";
        paint.setTextSize(textSize);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        int width = (int) Math.ceil(paint.measureText(s)) + getPaddingLeft() + getPaddingRight();
        int height = (int) Math.ceil(metrics.descent - metrics.ascent) + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (text == null || text.length() == 0) return;
        paint.setColor(textColor);
        paint.setTextSize(textSize);
        canvas.drawText(text.toString(), getPaddingLeft(), getPaddingTop() - paint.getFontMetrics().ascent, paint);
    }
}
