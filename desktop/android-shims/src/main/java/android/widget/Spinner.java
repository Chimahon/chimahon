package android.widget;

import android.content.Context;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: Spinner. */
public class Spinner extends AdapterView<SpinnerAdapter> {
    private SpinnerAdapter adapter;

    public Spinner(Context context) { super(context); }
    public Spinner(Context context, AttributeSet attrs) { super(context, attrs); }
    public Spinner(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    @Override
    public SpinnerAdapter getAdapter() { return adapter; }

    @Override
    public void setAdapter(SpinnerAdapter adapter) { this.adapter = adapter; }
}
