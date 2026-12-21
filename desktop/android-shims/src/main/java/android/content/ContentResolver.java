package android.content;

import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLConnection;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Desktop Android runtime leaf: file-backed ContentResolver with URI permission tracking. */
public class ContentResolver {
    private final Set<String> persistedUris = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public InputStream openInputStream(Uri uri) throws FileNotFoundException {
        if (uri == null || uri.getPath() == null) throw new FileNotFoundException("null uri");
        return new FileInputStream(new File(uri.getPath()));
    }

    public OutputStream openOutputStream(Uri uri) throws FileNotFoundException {
        return openOutputStream(uri, "w");
    }

    public OutputStream openOutputStream(Uri uri, String mode) throws FileNotFoundException {
        if (uri == null || uri.getPath() == null) throw new FileNotFoundException("null uri");
        boolean append = mode != null && mode.contains("a");
        File file = new File(uri.getPath());
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        return new FileOutputStream(file, append);
    }

    public ParcelFileDescriptor openFileDescriptor(Uri uri, String mode) throws FileNotFoundException {
        if (uri == null || uri.getPath() == null) throw new FileNotFoundException("null uri");
        int flags = (mode != null && mode.contains("w"))
                ? ParcelFileDescriptor.MODE_READ_WRITE
                : ParcelFileDescriptor.MODE_READ_ONLY;
        return ParcelFileDescriptor.open(new File(uri.getPath()), flags);
    }

    public AssetFileDescriptor openAssetFileDescriptor(Uri uri, String mode) throws FileNotFoundException {
        return null;
    }

    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    public Uri insert(Uri url, ContentValues values) {
        // Desktop MediaStore inserts map directly to files under the normal
        // user picture/documents tree (Environment root), so shared callers
        // such as ImageSaver work without scoped storage.
        if (url == null || values == null) return null;
        if (!"content".equals(url.getScheme()) || !"media".equals(url.getAuthority())) return null;
        String displayName = values.getAsString("_display_name");
        if (displayName == null || displayName.trim().isEmpty()) return null;
        String mimeType = values.getAsString("mime_type");
        String extension = mimeType != null ? MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) : null;
        if (displayName.lastIndexOf('.') <= 0 && extension != null && !extension.isEmpty()) {
            displayName = displayName + "." + extension;
        }
        File dir = android.os.Environment.getExternalStorageDirectory();
        String relativePath = values.getAsString("relative_path");
        if (relativePath != null && !relativePath.isEmpty()) {
            dir = new File(dir, relativePath);
        }
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return null;
        File file = uniqueMediaFile(dir, displayName);
        try {
            if (!file.exists() && !file.createNewFile()) return null;
        } catch (IOException e) {
            return null;
        }
        return Uri.fromFile(file);
    }

    private static File uniqueMediaFile(File dir, String displayName) {
        File file = new File(dir, displayName);
        if (!file.exists()) return file;
        int dot = displayName.lastIndexOf('.');
        String base = dot > 0 ? displayName.substring(0, dot) : displayName;
        String ext = dot > 0 ? displayName.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            File candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, base + " (" + System.currentTimeMillis() + ")" + ext);
    }

    public int update(Uri uri, ContentValues values, String where, String[] selectionArgs) {
        return 0;
    }

    public int delete(Uri url, String where, String[] selectionArgs) {
        if (url != null && "file".equals(url.getScheme()) && url.getPath() != null) {
            return new File(url.getPath()).delete() ? 1 : 0;
        }
        return 0;
    }

    public String getType(Uri url) {
        if (url == null) return null;
        String ext = MimeTypeMap.getFileExtensionFromUrl(url.toString());
        if (ext != null && !ext.isEmpty()) {
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime != null) return mime;
        }
        String path = url.getPath();
        return path != null ? URLConnection.guessContentTypeFromName(path) : null;
    }

    public void takePersistableUriPermission(Uri uri, int modeFlags) {
        if (uri != null) persistedUris.add(uri.toString());
    }

    public void releasePersistableUriPermission(Uri uri, int modeFlags) {
        if (uri != null) persistedUris.remove(uri.toString());
    }
}
