package android.widget;

import android.content.Context;
import android.text.Editable;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: EditText. */
public class EditText extends TextView {
    private Editable editable = new Editable.SimpleEditable("");
    private CharSequence hint;
    private CharSequence error;
    private int inputType;
    private int imeOptions;

    public EditText(Context context) { super(context); }
    public EditText(Context context, AttributeSet attrs) { super(context, attrs); }
    public EditText(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    @Override
    public Editable getText() { return editable; }

    public Editable getEditableText() { return editable; }

    @Override
    public void setText(CharSequence text) {
        this.editable = new Editable.SimpleEditable(text);
        super.setText(text);
    }

    @Override
    public void setText(CharSequence text, BufferType type) {
        setText(text);
    }

    public void setHint(CharSequence hint) { this.hint = hint; }
    public CharSequence getHint() { return hint; }
    public void setError(CharSequence error) { this.error = error; }
    public CharSequence getError() { return error; }
    public void setInputType(int type) { this.inputType = type; }
    public int getInputType() { return inputType; }
    public void setImeOptions(int imeOptions) { this.imeOptions = imeOptions; }
    public int getImeOptions() { return imeOptions; }
    public void setSelection(int index) { }
    public void selectAll() { }
    public android.graphics.drawable.Drawable getTextCursorDrawable() { return null; }
    public boolean isHovered() { return false; }
}
