package android.content;

/** Desktop Android runtime leaf. */
public class ComponentName {
    private final String pkg;
    private final String cls;

    public ComponentName(String pkg, String cls) {
        this.pkg = pkg;
        this.cls = cls;
    }

    public ComponentName(Context context, Class<?> cls) {
        this(context.getPackageName(), cls.getName());
    }

    public String getPackageName() { return pkg; }
    public String getClassName() { return cls; }
    public String flattenToString() { return pkg + "/" + cls; }
    public String flattenToShortString() { return flattenToString(); }

    public static ComponentName unflattenFromString(String str) {
        if (str == null) return null;
        int sep = str.indexOf('/');
        if (sep < 0 || sep + 1 >= str.length()) return null;
        String p = str.substring(0, sep);
        String c = str.substring(sep + 1);
        if (c.startsWith(".")) c = p + c;
        return new ComponentName(p, c);
    }
}
