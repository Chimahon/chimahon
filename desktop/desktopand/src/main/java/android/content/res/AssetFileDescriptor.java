package android.content.res;

/** Desktop Android runtime leaf: open resource files from the classpath. */
public class AssetFileDescriptor implements java.io.Closeable {
    private final java.io.FileInputStream stream;
    private final long startOffset;
    private final long length;

    public AssetFileDescriptor(java.io.FileInputStream stream, long startOffset, long length) {
        this.stream = stream;
        this.startOffset = startOffset;
        this.length = length;
    }

    public java.io.FileInputStream createInputStream() { return stream; }
    public long getStartOffset() { return startOffset; }
    public long getLength() { return length; }
    public void close() throws java.io.IOException { if (stream != null) stream.close(); }
}
