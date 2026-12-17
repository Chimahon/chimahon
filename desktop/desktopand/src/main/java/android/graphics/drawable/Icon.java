package android.graphics.drawable;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.PorterDuff;
import android.net.Uri;

/** Desktop Android runtime leaf: Icon holder used by IconCompat and Notification.Builder. */
public class Icon {
    public static final int TYPE_BITMAP = 1;
    public static final int TYPE_RESOURCE = 2;
    public static final int TYPE_DATA = 3;
    public static final int TYPE_URI = 4;
    public static final int TYPE_ADAPTIVE_BITMAP = 5;
    public static final int TYPE_URI_ADAPTIVE_BITMAP = 6;

    private final int type;
    private Bitmap bitmap;
    private String resPackage;
    private int resId;
    private Uri uri;
    private ColorStateList tintList;
    private PorterDuff.Mode tintMode = PorterDuff.Mode.SRC_IN;

    private Icon(int type) {
        this.type = type;
    }

    public int getType() { return type; }
    public String getResPackage() { return resPackage; }
    public int getResId() { return resId; }
    public Uri getUri() { return uri; }
    public Bitmap getBitmap() { return bitmap; }

    public Icon setTint(int tint) {
        return setTintList(ColorStateList.valueOf(tint));
    }

    public Icon setTintList(ColorStateList tintList) {
        this.tintList = tintList;
        return this;
    }

    public Icon setTintMode(PorterDuff.Mode mode) {
        this.tintMode = mode;
        return this;
    }

    public Drawable loadDrawable(Context context) {
        if (bitmap != null) {
            return new BitmapDrawable(context != null ? context.getResources() : null, bitmap);
        }
        return null;
    }

    public static Icon createWithBitmap(Bitmap bits) {
        Icon icon = new Icon(TYPE_BITMAP);
        icon.bitmap = bits;
        return icon;
    }

    public static Icon createWithAdaptiveBitmap(Bitmap bits) {
        Icon icon = new Icon(TYPE_ADAPTIVE_BITMAP);
        icon.bitmap = bits;
        return icon;
    }

    public static Icon createWithResource(Context context, int resId) {
        Icon icon = new Icon(TYPE_RESOURCE);
        icon.resPackage = context != null ? context.getPackageName() : "";
        icon.resId = resId;
        return icon;
    }

    public static Icon createWithResource(String resPackage, int resId) {
        Icon icon = new Icon(TYPE_RESOURCE);
        icon.resPackage = resPackage;
        icon.resId = resId;
        return icon;
    }

    public static Icon createWithData(byte[] data, int offset, int length) {
        return new Icon(TYPE_DATA);
    }

    public static Icon createWithContentUri(String uri) {
        return createWithContentUri(uri != null ? Uri.parse(uri) : null);
    }

    public static Icon createWithContentUri(Uri uri) {
        Icon icon = new Icon(TYPE_URI);
        icon.uri = uri;
        return icon;
    }

    public static Icon createWithAdaptiveBitmapContentUri(String uri) {
        return createWithAdaptiveBitmapContentUri(uri != null ? Uri.parse(uri) : null);
    }

    public static Icon createWithAdaptiveBitmapContentUri(Uri uri) {
        Icon icon = new Icon(TYPE_URI_ADAPTIVE_BITMAP);
        icon.uri = uri;
        return icon;
    }
}
