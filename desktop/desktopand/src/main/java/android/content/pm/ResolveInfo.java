package android.content.pm;

/** Desktop Android runtime leaf: resolved activity info. */
public class ResolveInfo {
    public ActivityInfo activityInfo = new ActivityInfo();
    public String resolvePackageName;
    public int priority;
    public int match;
}
