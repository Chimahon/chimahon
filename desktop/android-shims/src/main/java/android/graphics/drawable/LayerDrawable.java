package android.graphics.drawable;

/** Minimal desktop shim for android.graphics.drawable.LayerDrawable. */
public class LayerDrawable extends Drawable {
    private final Drawable[] layers;

    public LayerDrawable(Drawable[] layers) {
        this.layers = layers != null ? layers : new Drawable[0];
    }

    public int getNumberOfLayers() {
        return layers.length;
    }

    public Drawable getDrawable(int index) {
        return (index >= 0 && index < layers.length) ? layers[index] : null;
    }

    public void setLayerInset(int index, int l, int t, int r, int b) { }
}
