package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

/** Desktop Android runtime leaf: ProgressBar (supertype of LinearProgressIndicator / RatingBar). */
public class ProgressBar extends View {
    private boolean indeterminate;
    private int progress;
    private int max = 100;

    public ProgressBar(Context context) { super(context); }
    public ProgressBar(Context context, AttributeSet attrs) { super(context, attrs); }
    public ProgressBar(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public boolean isIndeterminate() { return indeterminate; }
    public void setIndeterminate(boolean indeterminate) { this.indeterminate = indeterminate; }
    public int getProgress() { return progress; }
    public void setProgress(int progress) { this.progress = progress; }
    public void setProgress(int progress, boolean animate) { this.progress = progress; }
    public int getMax() { return max; }
    public void setMax(int max) { this.max = max; }
}
