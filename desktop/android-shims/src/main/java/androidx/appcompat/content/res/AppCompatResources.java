package androidx.appcompat.content.res;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

/**
 * Desktop runtime leaf for AppCompatResources: avoids Android XmlPullParser /
 * ResourceManagerInternal inflation on desktop.
 */
public final class AppCompatResources {
    private AppCompatResources() { }

    public static Drawable getDrawable(Context context, int resId) {
        return context != null ? context.getDrawable(resId) : new ColorDrawable(0);
    }

    public static android.content.res.ColorStateList getColorStateList(Context context, int resId) {
        return android.content.res.ColorStateList.valueOf(0xFF000000);
    }
}
