package android.os;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Desktop Android runtime leaf: FileUtils stream copy. */
public class FileUtils {
    public static long copy(InputStream in, OutputStream out) throws IOException {
        if (in == null || out == null) return 0L;
        byte[] buf = new byte[8192];
        long total = 0L;
        int read;
        while ((read = in.read(buf)) >= 0) {
            out.write(buf, 0, read);
            total += read;
        }
        return total;
    }
}
