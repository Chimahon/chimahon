package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/** Desktop Android runtime leaf: AdapterView base class. */
public abstract class AdapterView<T extends SpinnerAdapter> extends ViewGroup {
    public interface OnItemSelectedListener {
        void onItemSelected(AdapterView<?> parent, View view, int position, long id);
        void onNothingSelected(AdapterView<?> parent);
    }

    private OnItemSelectedListener onItemSelectedListener;
    private int selectedPosition;

    public AdapterView(Context context) { super(context); }
    public AdapterView(Context context, AttributeSet attrs) { super(context, attrs); }
    public AdapterView(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public void setOnItemSelectedListener(OnItemSelectedListener listener) {
        this.onItemSelectedListener = listener;
    }

    public OnItemSelectedListener getOnItemSelectedListener() { return onItemSelectedListener; }
    public int getSelectedItemPosition() { return selectedPosition; }
    public void setSelection(int position) { this.selectedPosition = position; }
    public abstract T getAdapter();
    public abstract void setAdapter(T adapter);
}
