package android.content;

/** Desktop Android runtime leaf: Intent surface used by app/library code. */
public class Intent implements android.os.Parcelable {
    public static class ShortcutIconResource {
        public String packageName;
        public String resourceName;

        public static ShortcutIconResource fromContext(Context context, int resourceId) {
            ShortcutIconResource icon = new ShortcutIconResource();
            icon.packageName = context != null ? context.getPackageName() : "";
            icon.resourceName = String.valueOf(resourceId);
            return icon;
        }
    }
    public static final String ACTION_PACKAGE_ADDED = "android.intent.action.PACKAGE_ADDED";
    public static final String ACTION_PACKAGE_REPLACED = "android.intent.action.PACKAGE_REPLACED";
    public static final String ACTION_PACKAGE_REMOVED = "android.intent.action.PACKAGE_REMOVED";
    public static final String ACTION_MAIN = "android.intent.action.MAIN";
    public static final String ACTION_VIEW = "android.intent.action.VIEW";
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String ACTION_SENDTO = "android.intent.action.SENDTO";
    public static final String ACTION_CHOOSER = "android.intent.action.CHOOSER";
    public static final String ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE";
    public static final String ACTION_DELETE = "android.intent.action.DELETE";
    public static final String ACTION_MEDIA_MOUNTED = "android.intent.action.MEDIA_MOUNTED";
    public static final String CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER";
    public static final String CATEGORY_OPENABLE = "android.intent.category.OPENABLE";
    public static final String CATEGORY_DEFAULT = "android.intent.category.DEFAULT";
    public static final String EXTRA_REPLACING = "android.intent.extra.REPLACING";
    public static final String EXTRA_STREAM = "android.intent.extra.STREAM";
    public static final String EXTRA_TITLE = "android.intent.extra.TITLE";
    public static final String EXTRA_SUBJECT = "android.intent.extra.SUBJECT";
    public static final String EXTRA_TEXT = "android.intent.extra.TEXT";
    public static final String EXTRA_INTENT = "android.intent.extra.INTENT";
    public static final String EXTRA_PACKAGE_NAME = "android.intent.extra.PACKAGE_NAME";
    public static final String EXTRA_MIME_TYPES = "android.intent.extra.MIME_TYPES";
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;
    public static final int FLAG_ACTIVITY_CLEAR_TOP = 0x04000000;
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 0x00000001;
    public static final int FLAG_GRANT_WRITE_URI_PERMISSION = 0x00000002;
    public static final int FLAG_GRANT_PERSISTABLE_URI_PERMISSION = 0x00000040;
    public static final int FLAG_GRANT_PREFIX_URI_PERMISSION = 0x00000080;
    public static final int FLAG_ACTIVITY_SINGLE_TOP = 0x20000000;
    public static final int FLAG_ACTIVITY_CLEAR_TASK = 0x00008000;
    public static final String ACTION_OPEN_DOCUMENT = "android.intent.action.OPEN_DOCUMENT";
    public static final String ACTION_OPEN_DOCUMENT_TREE = "android.intent.action.OPEN_DOCUMENT_TREE";
    public static final String ACTION_CREATE_DOCUMENT = "android.intent.action.CREATE_DOCUMENT";
    public static final String ACTION_GET_CONTENT = "android.intent.action.GET_CONTENT";
    public static final String ACTION_PROCESS_TEXT = "android.intent.action.PROCESS_TEXT";
    public static final String ACTION_SEARCH = "android.intent.action.SEARCH";
    public static final String ACTION_CLOSE_SYSTEM_DIALOGS = "android.intent.action.CLOSE_SYSTEM_DIALOGS";
    public static final String ACTION_UNINSTALL_PACKAGE = "android.intent.action.UNINSTALL_PACKAGE";
    public static final String ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED";
    public static final String EXTRA_PROCESS_TEXT = "android.intent.extra.PROCESS_TEXT";
    public static final String EXTRA_PROCESS_TEXT_READONLY = "android.intent.extra.PROCESS_TEXT_READONLY";
    public static final String EXTRA_RETURN_RESULT = "android.intent.extra.RETURN_RESULT";

    private String action;
    private android.net.Uri data;
    private String type;
    private int flags;
    private String packageName;
    private ComponentName component;
    private ClipData clipData;
    private final java.util.Map<String, Object> extras = new java.util.HashMap<>();
    private final java.util.Set<String> categories = new java.util.HashSet<>();

    public static Intent createChooser(Intent target, CharSequence title) {
        Intent chooser = new Intent(ACTION_CHOOSER);
        chooser.extras.put(EXTRA_INTENT, target);
        if (title != null) chooser.extras.put(EXTRA_TITLE, title.toString());
        return chooser;
    }

    public Intent() { }
    public Intent(String action) { this.action = action; }
    public Intent(String action, android.net.Uri uri) {
        this.action = action;
        this.data = uri;
    }
    public Intent(Context ctx, Class<?> cls) {
        if (ctx != null && cls != null) {
            this.component = new ComponentName(ctx.getPackageName(), cls.getName());
        }
    }
    public Intent(Intent other) {
        if (other != null) {
            this.action = other.action;
            this.data = other.data;
            this.type = other.type;
            this.flags = other.flags;
            this.extras.putAll(other.extras);
        }
    }

    public String getAction() { return action; }
    public Intent setAction(String action) { this.action = action; return this; }
    public android.net.Uri getData() { return data; }
    public String getDataString() { return data != null ? data.toString() : null; }
    public String getScheme() { return data != null ? data.getScheme() : null; }
    public Intent setData(android.net.Uri data) { this.data = data; return this; }
    public Intent setDataAndType(android.net.Uri data, String type) { this.data = data; this.type = type; return this; }
    public Intent setDataAndTypeAndNormalize(android.net.Uri data, String type) { return setDataAndType(data, type); }
    public String getType() { return type; }
    public Intent setType(String type) { this.type = type; return this; }
    public ClipData getClipData() { return clipData; }
    public void setClipData(ClipData clip) { this.clipData = clip; }
    public Intent putExtra(String name, java.io.Serializable value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, String value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, CharSequence value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, int value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, boolean value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, long value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, float value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, double value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, byte[] value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, String[] value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, android.os.Bundle value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, android.os.Parcelable value) { extras.put(name, value); return this; }
    public Intent putExtra(String name, android.os.Parcelable[] value) { extras.put(name, value); return this; }
    public Intent putExtras(android.os.Bundle bundle) {
        if (bundle != null) {
            for (String k : bundle.keySet()) extras.put(k, bundle.get(k));
        }
        return this;
    }
    public android.os.Bundle getExtras() {
        if (extras.isEmpty()) return null;
        android.os.Bundle b = new android.os.Bundle();
        for (java.util.Map.Entry<String, Object> e : extras.entrySet()) {
            b.putObject(e.getKey(), e.getValue());
        }
        return b;
    }
    public long getLongExtra(String name, long def) {
        Object v = extras.get(name);
        return v instanceof Number ? ((Number) v).longValue() : def;
    }
    public java.io.Serializable getSerializableExtra(String name) {
        Object v = extras.get(name);
        return v instanceof java.io.Serializable ? (java.io.Serializable) v : null;
    }
    @SuppressWarnings("unchecked")
    public <T extends java.io.Serializable> T getSerializableExtra(String name, Class<T> clazz) {
        Object v = extras.get(name);
        return (clazz != null && clazz.isInstance(v)) ? (T) v : null;
    }
    @SuppressWarnings("unchecked")
    public <T extends android.os.Parcelable> T getParcelableExtra(String name) {
        Object v = extras.get(name);
        return v instanceof android.os.Parcelable ? (T) v : null;
    }
    @SuppressWarnings("unchecked")
    public <T> T getParcelableExtra(String name, Class<T> clazz) {
        Object v = extras.get(name);
        return (clazz != null && clazz.isInstance(v)) ? (T) v : null;
    }
    public CharSequence getCharSequenceExtra(String name) {
        Object v = extras.get(name);
        return v instanceof CharSequence ? (CharSequence) v : null;
    }
    public String getStringExtra(String name) {
        Object v = extras.get(name);
        return v instanceof String ? (String) v : null;
    }
    public int getIntExtra(String name, int def) {
        Object v = extras.get(name);
        return v instanceof Integer ? (Integer) v : def;
    }
    public boolean getBooleanExtra(String name, boolean def) {
        Object v = extras.get(name);
        return v instanceof Boolean ? (Boolean) v : def;
    }
    public String[] getStringArrayExtra(String name) {
        Object v = extras.get(name);
        return v instanceof String[] ? (String[]) v : null;
    }
    public boolean hasExtra(String name) { return extras.containsKey(name); }
    public Intent setFlags(int flags) { this.flags = flags; return this; }
    public int getFlags() { return flags; }
    public Intent addFlags(int flags) { this.flags |= flags; return this; }
    public Intent setClass(Context packageContext, Class<?> cls) {
        if (packageContext != null && cls != null) {
            this.component = new ComponentName(packageContext.getPackageName(), cls.getName());
        }
        return this;
    }
    public Intent setClassName(String packageName, String className) {
        this.component = new ComponentName(packageName, className);
        return this;
    }
    public Intent setPackage(String packageName) { this.packageName = packageName; return this; }
    public String getPackage() { return packageName; }
    public Intent setTypeAndNormalize(String type) { this.type = type; return this; }
    public Intent addCategory(String category) { if (category != null) categories.add(category); return this; }
    public java.util.Set<String> getCategories() { return categories; }
    public android.content.ComponentName getComponent() { return component; }
    public Intent setComponent(android.content.ComponentName component) { this.component = component; return this; }
    public android.content.ComponentName resolveActivity(android.content.pm.PackageManager pm) { return component; }

    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(android.os.Parcel dest, int flags) { }
}
