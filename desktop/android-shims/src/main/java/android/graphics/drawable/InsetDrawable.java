package android.graphics.drawable;

/** Desktop Android runtime leaf: inset drawable used by Material dialogs. */
public class InsetDrawable extends Drawable {
    private final Drawable drawable;
    private final int insetLeft;
    private final int insetTop;
    private final int insetRight;
    private final int insetBottom;

    public InsetDrawable(Drawable drawable, int insetLeft, int insetTop, int insetRight, int insetBottom) {
        this.drawable = drawable;
        this.insetLeft = insetLeft;
        this.insetTop = insetTop;
        this.insetRight = insetRight;
        this.insetBottom = insetBottom;
    }

    public InsetDrawable(Drawable drawable, int inset) {
        this(drawable, inset, inset, inset, inset);
    }

    public Drawable getDrawable() { return drawable; }

    @Override
    public int getIntrinsicWidth() {
        return drawable == null ? 0 : drawable.getIntrinsicWidth() + insetLeft + insetRight;
    }

    @Override
    public int getIntrinsicHeight() {
        return drawable == null ? 0 : drawable.getIntrinsicHeight() + insetTop + insetBottom;
    }

    @Override
    public void draw(android.graphics.Canvas canvas) {
        if (drawable != null) drawable.draw(canvas);
    }
}
