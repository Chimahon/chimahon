package android.content.res;

import android.util.DisplayMetrics;
import desktopand.ResourceTable;

/** Minimal Resources for the desktop runtime, string-table backed. */
public class Resources {
    /** One window, so every Context shares its configuration and metrics. */
    private static final Configuration configuration = new Configuration();
    private static final DisplayMetrics metrics = new DisplayMetrics();
    private static final Resources SYSTEM = new Resources();

    private final Configuration override;

    public Resources() { this(null); }
    /** Resources of a context with its own configuration, e.g. another night mode. */
    public Resources(Configuration override) { this.override = override; }

    public static Resources getSystem() { return SYSTEM; }
    public static String lookup(int id) { return ResourceTable.text(id); }
    public String getString(int id) {
        return ResourceTable.text(id);
    }

    public String getString(int id, Object... args) {
        String s = ResourceTable.text(id);
        if (s.isEmpty() || args == null || args.length == 0) return s;
        try { return String.format(s, args); } catch (Throwable t) { return s; }
    }

    public String[] getStringArray(int id) { return new String[0]; }
    public android.graphics.drawable.Drawable getDrawable(int id) {
        return getDrawableForDensity(id, 0, null);
    }
    public android.graphics.drawable.Drawable getDrawable(int id, Theme theme) {
        return getDrawableForDensity(id, 0, theme);
    }
    public android.graphics.drawable.Drawable getDrawableForDensity(int id, int density, Theme theme) {
        java.io.File file = ResourceTable.drawableFile(id);
        if (file != null) {
            android.graphics.drawable.Drawable d = ResourceTable.decodeDrawable(file);
            if (d != null) return d;
        }
        return new android.graphics.drawable.ColorDrawable(0);
    }
    public int getColor(int id) { return 0xFF000000; }
    public int getInteger(int id) { return 0; }
    public boolean getBoolean(int id) { return false; }
    public float getDimension(int id) { return 0f; }
    public int getDimensionPixelSize(int id) { return 0; }
    public int getDimensionPixelOffset(int id) { return 0; }
    public java.io.InputStream openRawResource(int id) {
        java.io.File file = ResourceTable.drawableFile(id);
        if (file != null && file.isFile()) {
            try { return new java.io.FileInputStream(file); } catch (Throwable ignored) { }
        }
        return new java.io.ByteArrayInputStream(new byte[0]);
    }
    public AssetFileDescriptor openRawResourceFd(int id) {
        return null;
    }
    public TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs) {
        return new TypedArray();
    }
    public TypedArray obtainStyledAttributes(int resId, int[] attrs) {
        return new TypedArray();
    }
    public TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes) {
        return new TypedArray();
    }
    public android.content.res.AssetManager getAssets() { return new android.content.res.AssetManager(); }
    public Configuration getConfiguration() { return override != null ? override : configuration; }
    public DisplayMetrics getDisplayMetrics() { return metrics; }
    public void updateConfiguration(Configuration config, DisplayMetrics metrics) { configuration.setTo(config); }
    public int getIdentifier(String name, String defType, String defPackage) { return 0; }
    public String getResourceName(int id) throws NotFoundException { return ""; }
    public String getResourceEntryName(int id) throws NotFoundException { return ""; }
    public String getResourceTypeName(int id) throws NotFoundException { return ""; }
    public String getQuantityString(int id, int quantity) { return ResourceTable.text(id); }
    public String getQuantityString(int id, int quantity, Object... args) { return getString(id, args); }

    public XmlResourceParser getXml(int id) {
        return new EmptyXmlResourceParser();
    }

    private static final class EmptyXmlResourceParser implements XmlResourceParser {
        @Override public void setFeature(String name, boolean state) { }
        @Override public boolean getFeature(String name) { return false; }
        @Override public void setProperty(String name, Object value) { }
        @Override public Object getProperty(String name) { return null; }
        @Override public void setInput(java.io.Reader in) { }
        @Override public void setInput(java.io.InputStream inputStream, String inputEncoding) { }
        @Override public String getInputEncoding() { return "UTF-8"; }
        @Override public void defineEntityReplacementText(String entityName, String replacementText) { }
        @Override public int getNamespaceCount(int depth) { return 0; }
        @Override public String getNamespacePrefix(int pos) { return null; }
        @Override public String getNamespaceUri(int pos) { return null; }
        @Override public String getNamespace(String prefix) { return null; }
        @Override public int getDepth() { return 0; }
        @Override public String getPositionDescription() { return ""; }
        @Override public int getLineNumber() { return 0; }
        @Override public int getColumnNumber() { return 0; }
        @Override public boolean isWhitespace() { return false; }
        @Override public String getText() { return null; }
        @Override public char[] getTextCharacters(int[] holderForStartAndLength) { return null; }
        @Override public String getNamespace() { return ""; }
        @Override public String getName() { return null; }
        @Override public String getPrefix() { return null; }
        @Override public boolean isEmptyElementTag() { return false; }
        @Override public int getAttributeCount() { return 0; }
        @Override public String getAttributeNamespace(int index) { return ""; }
        @Override public String getAttributeName(int index) { return null; }
        @Override public String getAttributePrefix(int index) { return null; }
        @Override public String getAttributeType(int index) { return "CDATA"; }
        @Override public boolean isAttributeDefault(int index) { return false; }
        @Override public String getAttributeValue(int index) { return null; }
        @Override public String getAttributeValue(String namespace, String name) { return null; }
        @Override public int getEventType() { return END_DOCUMENT; }
        @Override public int next() { return END_DOCUMENT; }
        @Override public int nextToken() { return END_DOCUMENT; }
        @Override public void require(int type, String namespace, String name) { }
        @Override public String nextText() { return ""; }
        @Override public int nextTag() { return END_DOCUMENT; }
        @Override public void close() { }
    }

    public static class NotFoundException extends RuntimeException { }

    private final Theme theme = new Theme();

    public Theme newTheme() {
        return new Theme();
    }

    public Theme getTheme() {
        return theme;
    }

    public static class Theme {
        public void applyStyle(int resId, boolean force) { }
        public void setTo(Theme other) { }
        public android.content.res.Resources getResources() { return null; }
        public boolean resolveAttribute(int resid, android.util.TypedValue outValue, boolean resolveRefs) {
            if (outValue != null) outValue.resourceId = resid;
            return false;
        }
        public TypedArray obtainStyledAttributes(int[] attrs) { return new TypedArray(); }
        public TypedArray obtainStyledAttributes(int resId, int[] attrs) { return new TypedArray(); }
        public TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes) {
            return new TypedArray();
        }
    }
}
