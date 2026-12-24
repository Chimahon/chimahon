package android.content.res;

/** Desktop shim for android.content.res.TypedArray: all defaults (SSIV ctor attrs). */
public class TypedArray {
    public boolean getBoolean(int index, boolean defValue) { return defValue; }
    public int getColor(int index, int defValue) { return defValue; }
    public int getInt(int index, int defValue) { return defValue; }
    public int getInteger(int index, int defValue) { return defValue; }
    public float getFloat(int index, float defValue) { return defValue; }
    public float getDimension(int index, float defValue) { return defValue; }
    public int getDimensionPixelSize(int index, int defValue) { return defValue; }
    public int getDimensionPixelOffset(int index, int defValue) { return defValue; }
    public android.graphics.drawable.Drawable getDrawable(int index) { return null; }
    public ColorStateList getColorStateList(int index) { return null; }
    public int getResourceId(int index, int defValue) { return defValue; }
    public String getString(int index) { return null; }
    public CharSequence getText(int index) { return null; }
    public CharSequence[] getTextArray(int index) { return null; }
    public boolean hasValue(int index) { return false; }
    public int getIndexCount() { return 0; }
    public int getIndex(int at) { return -1; }
    public void recycle() {
    }
}
