package android.graphics;

/** Desktop Android runtime leaf: BitmapShader used by IconCompat and Canvas Paint. */
public class BitmapShader extends Shader {
    private final Bitmap bitmap;
    private final TileMode tileX;
    private final TileMode tileY;

    public BitmapShader(Bitmap bitmap, TileMode tileX, TileMode tileY) {
        this.bitmap = bitmap;
        this.tileX = tileX;
        this.tileY = tileY;
    }

    public Bitmap getBitmap() { return bitmap; }
    public TileMode getTileX() { return tileX; }
    public TileMode getTileY() { return tileY; }
}
