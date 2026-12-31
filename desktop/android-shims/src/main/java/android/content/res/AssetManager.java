package android.content.res;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Desktop Android runtime leaf: real asset resolution.
 * Lookup order:
 * 1. `chimahon.resDir` system property -> `<resDir>/assets/<name>`
 *    (release bundle: res/assets/, e.g. client_secrets.json if packaged)
 * 2. User override `<root>/assets/<name>` where root is `chimahon.root`
 *    or `~/Chimahon` via Environment (lets a user drop secrets/assets
 *    next to their library without repackaging).
 * Missing assets still fail with IOException (callers such as
 * GoogleClientSecrets.load must surface a clear error, not empty bytes).
 */
public class AssetManager {
    public static final int ACCESS_UNKNOWN = 0;
    public static final int ACCESS_RANDOM = 1;
    public static final int ACCESS_STREAMING = 2;
    public static final int ACCESS_BUFFER = 3;

    private static File resDir() {
        String override = System.getProperty("chimahon.resDir");
        return override != null && !override.isBlank() ? new File(override) : null;
    }

    private static File userAssetsDir() {
        try {
            return new File(android.os.Environment.getExternalStorageDirectory(), "assets");
        } catch (Throwable t) {
            return null;
        }
    }

    private static File resolve(String fileName) {
        if (fileName == null) return null;
        String rel = fileName.replace('\\', '/');
        File res = resDir();
        if (res != null) {
            File f = new File(new File(res, "assets"), rel);
            if (f.isFile()) return f;
        }
        File user = userAssetsDir();
        if (user != null) {
            File f = new File(user, rel);
            if (f.isFile()) return f;
        }
        if (res == null) {
            String installDir = System.getProperty("chimahon.installDir");
            if (installDir != null && !installDir.isBlank()) {
                File f = new File(new File(new File(installDir), "res/assets"), rel);
                if (f.isFile()) return f;
            }
        }
        // Dev & packaged fallback roots.
        String[] devRoots = {
            "res/assets",
            "app/src/main/assets",
            "chimahon/src/main/assets",
            "../../app/src/main/assets",
            "../../chimahon/src/main/assets",
            "desktop/build/chimahon-desktop/res/assets",
            "../build/chimahon-desktop/res/assets",
        };
        for (String root : devRoots) {
            File f = new File(root, rel);
            if (f.isFile()) return f;
        }
        return null;
    }

    public InputStream open(String fileName) throws IOException {
        File f = resolve(fileName);
        if (f == null) throw new IOException("Asset not found: " + fileName);
        return new FileInputStream(f);
    }

    public InputStream open(String fileName, int accessMode) throws IOException {
        return open(fileName);
    }

    public String[] list(String path) throws IOException {
        File res = resDir();
        if (res == null) return new String[0];
        File dir = path == null || path.isEmpty()
            ? new File(res, "assets")
            : new File(new File(res, "assets"), path);
        String[] names = dir.list();
        return names != null ? names : new String[0];
    }

    public void close() { }

    public static final class AssetInputStream extends InputStream {
        private final InputStream delegate;
        public AssetInputStream(InputStream delegate) { this.delegate = delegate; }
        @Override public int read() throws IOException { return delegate.read(); }
        @Override public int read(byte[] b, int off, int len) throws IOException { return delegate.read(b, off, len); }
        @Override public void close() throws IOException { delegate.close(); }
    }
}
