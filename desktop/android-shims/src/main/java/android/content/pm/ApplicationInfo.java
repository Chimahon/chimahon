package android.content.pm;

/** Minimal ApplicationInfo. */
public class ApplicationInfo {
    public static final int FLAG_DEBUGGABLE = 1 << 1;

    public ApplicationInfo() { }
    public String packageName;
    public String name;
    public String dataDir;
    public String sourceDir;
    public String publicSourceDir;
    public int icon;
    public int uid = 1000;
    public int flags;
    public CharSequence loadLabel(PackageManager pm) {
        if (pm != null) {
            CharSequence l = pm.getApplicationLabel(this);
            if (l != null && l.length() > 0) return l;
        }
        return name != null ? name : (packageName != null ? packageName : "");
    }
    public android.graphics.drawable.Drawable loadIcon(android.content.pm.PackageManager pm) {
        if (pm != null && packageName != null) {
            try {
                android.content.res.Resources res = pm.getResourcesForApplication(this);
                if (res != null) {
                    android.graphics.drawable.Drawable d = res.getDrawableForDensity(icon != 0 ? icon : 1, 0, null);
                    if (d != null) return d;
                }
            } catch (Throwable ignored) { }
        }
        return new android.graphics.drawable.ColorDrawable(0);
    }
    public android.os.Bundle metaData;
    public boolean enabled = true;
}
