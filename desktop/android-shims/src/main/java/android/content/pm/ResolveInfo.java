package android.content.pm;

/** Desktop Android runtime leaf: resolved activity info. */
public class ResolveInfo {
    public ActivityInfo activityInfo = new ActivityInfo();
    public String resolvePackageName;
    public int priority;
    public int match;

    public CharSequence loadLabel(PackageManager pm) {
        return activityInfo != null && activityInfo.name != null ? activityInfo.name : "";
    }

    public android.graphics.drawable.Drawable loadIcon(PackageManager pm) {
        return null;
    }
}
