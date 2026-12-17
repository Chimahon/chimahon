package android.content.res;

/** Desktop Android runtime leaf: empty asset manager. */
public class AssetManager {
    public static final int ACCESS_UNKNOWN = 0;
    public static final int ACCESS_RANDOM = 1;
    public static final int ACCESS_STREAMING = 2;
    public static final int ACCESS_BUFFER = 3;

    public java.io.InputStream open(String fileName) throws java.io.IOException {
        return new java.io.ByteArrayInputStream(new byte[0]);
    }

    public java.io.InputStream open(String fileName, int accessMode) throws java.io.IOException {
        return new java.io.ByteArrayInputStream(new byte[0]);
    }

    public String[] list(String path) throws java.io.IOException {
        return new String[0];
    }

    public void close() { }
}
