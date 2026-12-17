package android.os;

import java.io.Closeable;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Desktop Android runtime leaf: file-backed ParcelFileDescriptor. */
public class ParcelFileDescriptor implements Closeable {
    public static final int MODE_WORLD_READABLE = 0x00000001;
    public static final int MODE_WORLD_WRITEABLE = 0x00000002;
    public static final int MODE_READ_ONLY = 0x10000000;
    public static final int MODE_WRITE_ONLY = 0x20000000;
    public static final int MODE_READ_WRITE = 0x30000000;
    public static final int MODE_CREATE = 0x08000000;
    public static final int MODE_TRUNCATE = 0x04000000;
    public static final int MODE_APPEND = 0x02000000;

    private final File file;
    private final RandomAccessFile raf;
    private final int fd;

    private ParcelFileDescriptor(File file, RandomAccessFile raf, int fd) {
        this.file = file;
        this.raf = raf;
        this.fd = fd;
    }

    public static ParcelFileDescriptor open(File file, int mode) throws FileNotFoundException {
        if (file == null) throw new FileNotFoundException("null file");
        String rw = ((mode & MODE_WRITE_ONLY) != 0 || (mode & MODE_READ_WRITE) == MODE_READ_WRITE) ? "rw" : "r";
        RandomAccessFile raf = new RandomAccessFile(file, rw);
        return new ParcelFileDescriptor(file, raf, -1);
    }

    public static ParcelFileDescriptor adoptFd(int fd) {
        return new ParcelFileDescriptor(null, null, fd);
    }

    public FileDescriptor getFileDescriptor() {
        if (raf != null) {
            try { return raf.getFD(); } catch (IOException ignored) { }
        }
        return new FileDescriptor();
    }

    public File getFile() { return file; }

    public int getFd() { return fd; }

    public int detachFd() { return fd; }

    public long getStatSize() {
        if (file != null && file.exists()) return file.length();
        if (raf != null) {
            try { return raf.length(); } catch (IOException ignored) { }
        }
        return -1L;
    }

    @Override
    public void close() throws IOException {
        if (raf != null) raf.close();
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }

    public static class AutoCloseInputStream extends FileInputStream {
        private final ParcelFileDescriptor pfd;

        public AutoCloseInputStream(ParcelFileDescriptor pfd) throws IOException {
            super(pfd.getFileDescriptor());
            this.pfd = pfd;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                if (pfd != null) pfd.close();
            }
        }
    }

    public static class AutoCloseOutputStream extends FileOutputStream {
        private final ParcelFileDescriptor pfd;

        public AutoCloseOutputStream(ParcelFileDescriptor pfd) throws IOException {
            super(pfd.getFileDescriptor());
            this.pfd = pfd;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                if (pfd != null) pfd.close();
            }
        }
    }
}
