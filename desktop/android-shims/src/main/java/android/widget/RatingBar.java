package android.widget;

import android.content.Context;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: RatingBar (supertype of MaterialRatingBar). */
public class RatingBar extends ProgressBar {
    public interface OnRatingBarChangeListener {
        void onRatingChanged(RatingBar ratingBar, float rating, boolean fromUser);
    }

    private float rating;
    private float stepSize = 0.5f;
    private int numStars = 5;
    private boolean isIndicator;
    private OnRatingBarChangeListener listener;

    public RatingBar(Context context) { super(context); }
    public RatingBar(Context context, AttributeSet attrs) { super(context, attrs); }
    public RatingBar(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public float getRating() { return rating; }
    public void setRating(float rating) {
        this.rating = rating;
        if (listener != null) listener.onRatingChanged(this, rating, false);
    }
    public float getStepSize() { return stepSize; }
    public void setStepSize(float stepSize) { this.stepSize = stepSize; }
    public int getNumStars() { return numStars; }
    public void setNumStars(int numStars) { this.numStars = numStars; }
    public boolean isIndicator() { return isIndicator; }
    public void setIsIndicator(boolean isIndicator) { this.isIndicator = isIndicator; }
    public void setOnRatingBarChangeListener(OnRatingBarChangeListener listener) { this.listener = listener; }
}
