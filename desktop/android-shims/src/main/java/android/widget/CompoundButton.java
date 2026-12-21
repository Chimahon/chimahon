package android.widget;

import android.content.Context;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: CompoundButton. */
public abstract class CompoundButton extends Button implements Checkable {
    public interface OnCheckedChangeListener {
        void onCheckedChanged(CompoundButton buttonView, boolean isChecked);
    }

    private boolean checked;
    private OnCheckedChangeListener onCheckedChangeListener;

    public CompoundButton(Context context) { super(context); }
    public CompoundButton(Context context, AttributeSet attrs) { super(context, attrs); }
    public CompoundButton(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    @Override public boolean isChecked() { return checked; }
    @Override public void setChecked(boolean checked) {
        if (this.checked != checked) {
            this.checked = checked;
            if (onCheckedChangeListener != null) {
                onCheckedChangeListener.onCheckedChanged(this, checked);
            }
        }
    }
    @Override public void toggle() { setChecked(!checked); }

    public void setOnCheckedChangeListener(OnCheckedChangeListener listener) {
        this.onCheckedChangeListener = listener;
    }
}
