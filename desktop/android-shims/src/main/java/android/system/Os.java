package android.system;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Desktop Android runtime leaf: POSIX Os surface. */
public final class Os {
    public static StructStat fstat(FileDescriptor fd) throws ErrnoException {
        return new StructStat();
    }

    public static long lseek(FileDescriptor fd, long offset, int whence) throws ErrnoException {
        return offset;
    }

    public static long mmap(long address, long byteCount, int prot, int flags, FileDescriptor fd, long offset) throws ErrnoException {
        throw new ErrnoException("mmap", OsConstants.ENOSYS);
    }

    public static void munmap(long address, long byteCount) throws ErrnoException { }

    public static int read(FileDescriptor fd, ByteBuffer buffer) throws ErrnoException, IOException {
        return -1;
    }

    public static class ErrnoException extends Exception {
        public final int errno;

        public ErrnoException(String functionName, int errno) {
            super(functionName + " failed: errno=" + errno);
            this.errno = errno;
        }
    }
}
