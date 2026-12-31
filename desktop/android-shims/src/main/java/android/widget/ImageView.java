package android.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;

/** Desktop Android runtime leaf: image view surface used by PhotoView/AppCompat leaves. */
public class ImageView extends View {

    public enum ScaleType {
        MATRIX,
        FIT_XY,
        FIT_START,
        FIT_CENTER,
        FIT_END,
        CENTER,
        CENTER_CROP,
        CENTER_INSIDE
    }

    private ScaleType scaleType = ScaleType.CENTER_INSIDE;
    private Drawable drawable;
    private Bitmap bitmap;

    public ImageView(Context context) {
        super(context);
    }

    public ImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs);
    }

    public void setScaleType(ScaleType scaleType) {
        this.scaleType = scaleType;
    }

    public ScaleType getScaleType() {
        return scaleType;
    }

    public void setImageDrawable(Drawable drawable) {
        this.drawable = drawable;
    }

    public Drawable getDrawable() {
        return drawable;
    }

    public void setImageBitmap(Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    public void setImageResource(int resId) {
    }

    private android.content.res.ColorStateList imageTintList;
    private android.graphics.ColorFilter colorFilter;
    private boolean adjustViewBounds;

    public void setImageTintList(android.content.res.ColorStateList tint) {
        this.imageTintList = tint;
    }

    public android.content.res.ColorStateList getImageTintList() {
        return imageTintList;
    }

    public void setColorFilter(android.graphics.ColorFilter cf) {
        this.colorFilter = cf;
    }

    public android.graphics.ColorFilter getColorFilter() {
        return colorFilter;
    }

    public void clearColorFilter() {
        this.colorFilter = null;
    }

    public boolean getAdjustViewBounds() { return adjustViewBounds; }
    public void setAdjustViewBounds(boolean adjustViewBounds) { this.adjustViewBounds = adjustViewBounds; }
}
