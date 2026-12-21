package android.webkit;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Desktop Android runtime leaf: MimeTypeMap with standard image/archive/text/audio/video mappings. */
public class MimeTypeMap {
    private static final MimeTypeMap INSTANCE = new MimeTypeMap();
    private static final Map<String, String> EXT_TO_MIME = new HashMap<>();
    private static final Map<String, String> MIME_TO_EXT = new HashMap<>();

    static {
        add("png", "image/png");
        add("jpg", "image/jpeg");
        add("jpeg", "image/jpeg");
        add("webp", "image/webp");
        add("gif", "image/gif");
        add("bmp", "image/bmp");
        add("avif", "image/avif");
        add("jxl", "image/jxl");
        add("svg", "image/svg+xml");
        add("pdf", "application/pdf");
        add("zip", "application/zip");
        add("cbz", "application/vnd.comicbook+zip");
        add("cbr", "application/vnd.comicbook-rar");
        add("epub", "application/epub+zip");
        add("json", "application/json");
        add("xml", "application/xml");
        add("txt", "text/plain");
        add("csv", "text/csv");
        add("html", "text/html");
        add("mp3", "audio/mpeg");
        add("ogg", "audio/ogg");
        add("opus", "audio/opus");
        add("wav", "audio/wav");
        add("mp4", "video/mp4");
        add("mkv", "video/x-matroska");
        add("webm", "video/webm");
        add("apk", "application/vnd.android.package-archive");
        add("jar", "application/java-archive");
    }

    private static void add(String ext, String mime) {
        EXT_TO_MIME.put(ext, mime);
        MIME_TO_EXT.putIfAbsent(mime, ext);
    }

    public static MimeTypeMap getSingleton() { return INSTANCE; }

    public boolean hasMimeType(String mimeType) {
        return mimeType != null && MIME_TO_EXT.containsKey(mimeType.toLowerCase(Locale.ROOT));
    }

    public boolean hasExtension(String extension) {
        return extension != null && EXT_TO_MIME.containsKey(extension.toLowerCase(Locale.ROOT));
    }

    public String getMimeTypeFromExtension(String extension) {
        if (extension == null) return null;
        return EXT_TO_MIME.get(extension.toLowerCase(Locale.ROOT));
    }

    public String getExtensionFromMimeType(String mimeType) {
        if (mimeType == null) return null;
        return MIME_TO_EXT.get(mimeType.toLowerCase(Locale.ROOT));
    }

    public static String getFileExtensionFromUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        int frag = url.lastIndexOf('#');
        if (frag > 0) url = url.substring(0, frag);
        int query = url.lastIndexOf('?');
        if (query > 0) url = url.substring(0, query);
        int slash = url.lastIndexOf('/');
        String name = slash >= 0 ? url.substring(slash + 1) : url;
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1 ? name.substring(dot + 1) : "";
    }
}
