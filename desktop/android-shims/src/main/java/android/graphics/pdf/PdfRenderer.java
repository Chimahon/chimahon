package android.graphics.pdf;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import java.io.IOException;

/** Desktop Android runtime leaf: PdfRenderer placeholder. */
public final class PdfRenderer implements AutoCloseable {
    private final ParcelFileDescriptor input;
    private boolean closed;

    public PdfRenderer(ParcelFileDescriptor input) throws IOException {
        if (input == null) throw new IOException("null input");
        this.input = input;
    }

    public int getPageCount() { return 0; }

    public Page openPage(int index) {
        return new Page(index);
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            try { input.close(); } catch (IOException ignored) { }
        }
    }

    public final class Page implements AutoCloseable {
        public static final int RENDER_MODE_FOR_DISPLAY = 1;
        public static final int RENDER_MODE_FOR_PRINT = 2;

        private final int index;

        Page(int index) { this.index = index; }

        public int getIndex() { return index; }
        public int getWidth() { return 1; }
        public int getHeight() { return 1; }
        public void render(Bitmap destination, Rect destClip, Matrix transform, int renderMode) { }

        @Override
        public void close() { }
    }
}
