package desktopand;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Resolves Android R.string and R.drawable/mipmap ids for the desktop runtime.
 * Checks `chimahon.resDir` / `CHIMAHON_RES_DIR` and sibling `mihon/` module res trees.
 */
public final class ResourceTable {
    private static final Map<Integer, String> BY_ID = new HashMap<>();
    private static final Map<Integer, String> DRAWABLE_NAMES = new HashMap<>();
    private static final List<File> RES_ROOTS = new ArrayList<>();
    private static final Map<String, Bitmap> BITMAP_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> PACKAGE_ICONS = new ConcurrentHashMap<>();
    private static volatile boolean drawableIdsLoaded;
    private static int nextId = 1;

    static {
        File resDir = findExplicitResDir();
        File mihonRoot = resDir == null ? findSiblingMihon() : null;
        if (resDir != null) RES_ROOTS.add(resDir);
        if (mihonRoot != null) collectMihonResRoots(mihonRoot, RES_ROOTS, 0);

        File siblingMihon = mihonRoot != null ? mihonRoot : findSiblingMihon();
        File appStrings = resDir != null ? new File(resDir, "values/strings.xml") : null;
        load("eu.kanade.tachiyomi.R$string", appStrings, siblingMihon, "app/src/main/res/values/strings.xml");
        load("tachiyomi.i18n.sy.R$string", null, siblingMihon, "i18n-sy/src/commonMain/moko-resources/base/strings.xml");
        load("tachiyomi.i18n.ank.R$string", null, siblingMihon, "i18n-ank/src/commonMain/moko-resources/base/strings.xml");
        load("tachiyomi.i18n.kmk.R$string", null, siblingMihon, "i18n-kmk/src/commonMain/moko-resources/base/strings.xml");
        load("tachiyomi.i18n.R$string", null, siblingMihon, "i18n/src/commonMain/moko-resources/base/strings.xml");
    }

    private ResourceTable() { }

    private static File findExplicitResDir() {
        String prop = System.getProperty("chimahon.resDir");
        if (prop != null && !prop.isBlank()) {
            File f = new File(prop);
            if (f.isDirectory()) return f;
        }
        String env = System.getenv("CHIMAHON_RES_DIR");
        if (env != null && !env.isBlank()) {
            File f = new File(env);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static File findSiblingMihon() {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while (dir != null) {
            if (new File(dir, "app/src/main/res").isDirectory()) {
                return dir;
            }
            File mihon = new File(dir, "mihon");
            if (new File(mihon, "app/src/main/res").isDirectory()) {
                return mihon;
            }
            dir = dir.getParentFile();
        }
        return null;
    }

    private static void load(String rClassName, File explicitFile, File mihonRoot, String relativePath) {
        Map<String, String> texts = new HashMap<>();
        File target = (explicitFile != null && explicitFile.isFile())
            ? explicitFile
            : (mihonRoot != null ? new File(mihonRoot, relativePath) : null);
        File valuesDir = target != null ? target.getParentFile() : (explicitFile != null ? explicitFile.getParentFile() : null);
        if (valuesDir != null && valuesDir.isDirectory()) {
            File[] xmls = valuesDir.listFiles((dir, name) -> name.startsWith("strings") && name.endsWith(".xml"));
            if (xmls != null) {
                java.util.Arrays.sort(xmls, Comparator.comparing(File::getName));
                for (File xml : xmls) {
                    try (InputStream in = new java.io.FileInputStream(xml)) {
                        texts.putAll(parseXml(in));
                    } catch (Throwable ignored) { }
                }
            }
        } else if (target != null && target.isFile()) {
            try (InputStream in = new java.io.FileInputStream(target)) {
                texts = parseXml(in);
            } catch (Throwable ignored) { }
        }
        try {
            Class<?> cls = Class.forName(rClassName);
            for (Field f : cls.getFields()) {
                if (f.getType() != int.class) continue;
                int id = nextId++;
                f.setInt(null, id);
                String text = texts.get(f.getName());
                BY_ID.put(id, text != null ? text : "");
            }
        } catch (Throwable ignored) {
            // class unavailable; ids resolve to empty text
        }
    }

    private static Map<String, String> parseXml(InputStream in) {
        Map<String, String> out = new HashMap<>();
        try {
            var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList list = doc.getElementsByTagName("string");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                out.put(e.getAttribute("name"), e.getTextContent());
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static void collectMihonResRoots(File dir, List<File> out, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 2) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        java.util.Arrays.sort(children, Comparator.comparing((File f) -> !f.getName().equals("app")).thenComparing(File::getName));
        for (File child : children) {
            if (!child.isDirectory()) continue;
            String n = child.getName();
            if (n.startsWith(".") || n.equals("build") || n.equals("gradle") || n.equals("src")) continue;
            File res = new File(child, "src/main/res");
            if (res.isDirectory()) out.add(res);
            collectMihonResRoots(child, out, depth + 1);
        }
    }

    private static synchronized void ensureDrawableIds() {
        if (drawableIdsLoaded) return;
        drawableIdsLoaded = true;
        Set<String> classNames = new LinkedHashSet<>();
        classNames.add("eu.kanade.tachiyomi.R$drawable");
        classNames.add("eu.kanade.tachiyomi.R$mipmap");
        classNames.add("tachiyomi.presentation.core.R$drawable");
        classNames.add("tachiyomi.presentation.widget.R$drawable");
        String cp = System.getProperty("java.class.path", "");
        for (String item : cp.split(File.pathSeparator)) {
            if (item.isBlank()) continue;
            File entry = new File(item);
            if (entry.isDirectory()) {
                for (String pkgRoot : new String[] { "eu/kanade", "tachiyomi" }) {
                    File sub = new File(entry, pkgRoot);
                    if (!sub.isDirectory()) continue;
                    try (var stream = Files.walk(sub.toPath())) {
                        stream.filter(Files::isRegularFile)
                            .forEach(p -> {
                                String rel = entry.toPath().relativize(p).toString().replace('\\', '/');
                                if (rel.endsWith("/R$drawable.class") || rel.endsWith("/R$mipmap.class")) {
                                    classNames.add(rel.substring(0, rel.length() - 6).replace('/', '.'));
                                }
                            });
                    } catch (Throwable ignored) { }
                }
            } else if (entry.isFile() && entry.getName().endsWith(".jar") && isAppModuleJar(entry.getName())) {
                try (JarFile jar = new JarFile(entry)) {
                    var entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry je = entries.nextElement();
                        String name = je.getName();
                        if ((name.startsWith("eu/kanade/") || name.startsWith("tachiyomi/"))
                            && (name.endsWith("/R$drawable.class") || name.endsWith("/R$mipmap.class"))) {
                            classNames.add(name.substring(0, name.length() - 6).replace('/', '.'));
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }
        for (String clsName : classNames) {
            try {
                Class<?> cls = Class.forName(clsName);
                for (Field f : cls.getFields()) {
                    if (f.getType() != int.class) continue;
                    int val = f.getInt(null);
                    if (val != 0) DRAWABLE_NAMES.putIfAbsent(val, f.getName());
                }
            } catch (Throwable ignored) { }
        }
    }

    private static boolean isAppModuleJar(String jarName) {
        return jarName.startsWith("domain") || jarName.startsWith("data")
            || jarName.startsWith("source-") || jarName.startsWith("core-")
            || jarName.startsWith("common") || jarName.startsWith("app")
            || jarName.startsWith("desktop");
    }

    public static File drawableFile(int id) {
        ensureDrawableIds();
        String name = DRAWABLE_NAMES.get(id);
        if (name == null || name.isBlank()) return null;
        String[] exts = { ".png", ".webp", ".jpg", ".jpeg", ".xml" };
        for (File root : RES_ROOTS) {
            if (!root.isDirectory()) continue;
            File[] dirs = root.listFiles();
            if (dirs == null) continue;
            java.util.Arrays.sort(dirs, Comparator.comparingInt(ResourceTable::resDirRank).thenComparing(File::getName));
            for (File dir : dirs) {
                if (!dir.isDirectory()) continue;
                String dn = dir.getName();
                if (!dn.startsWith("mipmap") && !dn.startsWith("drawable")) continue;
                if (dn.contains("night")) continue;
                for (String ext : exts) {
                    File f = new File(dir, name + ext);
                    if (f.isFile()) return f;
                }
            }
        }
        return null;
    }

    private static int resDirRank(File dir) {
        String n = dir.getName();
        int prefix = n.startsWith("mipmap") ? 0 : 10;
        if (n.contains("xxxhdpi")) return prefix;
        if (n.contains("xxhdpi")) return prefix + 1;
        if (n.contains("xhdpi")) return prefix + 2;
        if (n.contains("hdpi")) return prefix + 3;
        if (n.contains("mdpi")) return prefix + 4;
        if (n.equals("mipmap") || n.equals("drawable")) return prefix + 5;
        return prefix + 8;
    }

    public static Drawable decodeDrawable(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            String key = file.getCanonicalPath();
            Bitmap bmp = BITMAP_CACHE.get(key);
            if (bmp == null || bmp.isRecycled()) {
                if (key.toLowerCase(java.util.Locale.ROOT).endsWith(".xml")) {
                    bmp = decodeVectorXml(file, 96);
                } else {
                    bmp = BitmapFactory.decodeFile(key);
                }
                if (bmp != null) BITMAP_CACHE.put(key, bmp);
            }
            return bmp != null ? new BitmapDrawable(bmp) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeVectorXml(File file, int sizePx) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            org.w3c.dom.Document doc = f.newDocumentBuilder().parse(in);
            Element root = doc.getDocumentElement();
            if (root == null || !"vector".equals(root.getTagName())) return null;
            float vw = parseFloatAttr(root.getAttribute("android:viewportWidth"), 24f);
            float vh = parseFloatAttr(root.getAttribute("android:viewportHeight"), 24f);
            if (vw <= 0f || vh <= 0f) return null;

            org.jetbrains.skia.Bitmap skBitmap = new org.jetbrains.skia.Bitmap();
            skBitmap.allocN32Pixels(sizePx, sizePx, false);
            skBitmap.erase(0);
            org.jetbrains.skia.Surface surface = org.jetbrains.skia.Surface.Companion.makeRasterDirect(skBitmap.peekPixels());
            try {
                org.jetbrains.skia.Canvas canvas = surface.getCanvas();
                canvas.scale(sizePx / vw, sizePx / vh);
                NodeList paths = doc.getElementsByTagName("path");
                for (int i = 0; i < paths.getLength(); i++) {
                    Element pe = (Element) paths.item(i);
                    String d = pe.getAttribute("android:pathData");
                    if (d == null || d.isBlank()) continue;
                    String fill = pe.getAttribute("android:fillColor");
                    int argb = parseVectorColor(fill);
                    org.jetbrains.skia.Path skPath = org.jetbrains.skia.Path.Companion.makeFromSVGString(d);
                    org.jetbrains.skia.Paint paint = new org.jetbrains.skia.Paint();
                    paint.setColor(argb);
                    paint.setAntiAlias(true);
                    canvas.drawPath(skPath, paint);
                    skPath.close();
                    paint.close();
                }
            } finally {
                surface.close();
            }
            return Bitmap.fromSkiaBitmapOwned(skBitmap);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static float parseFloatAttr(String v, float fallback) {
        if (v == null || v.isBlank()) return fallback;
        try { return Float.parseFloat(v.trim()); } catch (Throwable ignored) { return fallback; }
    }

    private static int parseVectorColor(String hex) {
        if (hex == null || !hex.startsWith("#")) return 0xFF000000;
        try {
            String s = hex.substring(1).trim();
            if (s.length() == 6) return (int) (0xFF000000L | Long.parseLong(s, 16));
            if (s.length() == 8) return (int) Long.parseLong(s, 16);
        } catch (Throwable ignored) { }
        return 0xFF000000;
    }

    public static void registerPackageIcon(String pkgName, String iconPath) {
        if (pkgName != null && !pkgName.isBlank() && iconPath != null && !iconPath.isBlank()) {
            PACKAGE_ICONS.put(pkgName, iconPath);
        }
    }

    public static String getRegisteredPackageIcon(String pkgName) {
        return pkgName != null ? PACKAGE_ICONS.get(pkgName) : null;
    }

    public static String text(int id) {
        return BY_ID.getOrDefault(id, "");
    }

    /** Forces the id patch before R classes initialize. */
    public static void warm() { }

    public static int size() { return BY_ID.size(); }
}
