package android.widget;

import android.content.Context;
import android.text.Editable;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: EditText. */
public class EditText extends TextView {
    private Editable editable = new Editable.SimpleEditable("");

    public EditText(Context context) { super(context); }
    public EditText(Context context, AttributeSet attrs) { super(context, attrs); }
    public EditText(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    @Override
    public Editable getText() { return editable; }

    public Editable getEditableText() { return editable; }

    @Override
    void onTextReplaced(CharSequence text) {
        this.editable = new Editable.SimpleEditable(text);
    }

    @Override
    public void setText(CharSequence text, BufferType type) {
        setText(text);
    }

    public void setSelection(int index) { }
    public void selectAll() { }
    public android.graphics.drawable.Drawable getTextCursorDrawable() { return null; }
    public boolean isHovered() { return false; }
}
