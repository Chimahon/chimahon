package android.graphics.pdf;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Desktop Android runtime leaf: PdfRenderer backed by PDFBox. Always renders the whole page into the bitmap. */
public final class PdfRenderer implements AutoCloseable {
    private final ParcelFileDescriptor input;
    private final PDDocument document;
    private boolean closed;

    public PdfRenderer(ParcelFileDescriptor input) throws IOException {
        if (input == null) throw new IOException("null input");
        this.input = input;
        this.document = Loader.loadPDF(input.getFile());
    }

    public int getPageCount() { return document.getNumberOfPages(); }

    public Page openPage(int index) {
        return new Page(index);
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            try { document.close(); } catch (IOException ignored) { }
            try { input.close(); } catch (IOException ignored) { }
        }
    }

    public final class Page implements AutoCloseable {
        public static final int RENDER_MODE_FOR_DISPLAY = 1;
        public static final int RENDER_MODE_FOR_PRINT = 2;

        private final int index;
        private final PDRectangle box;
        private final boolean sideways;

        Page(int index) {
            this.index = index;
            PDPage page = document.getPage(index);
            box = page.getCropBox();
            sideways = page.getRotation() % 180 != 0;
        }

        public int getIndex() { return index; }
        public int getWidth() { return Math.round(sideways ? box.getHeight() : box.getWidth()); }
        public int getHeight() { return Math.round(sideways ? box.getWidth() : box.getHeight()); }

        public void render(Bitmap destination, Rect destClip, Matrix transform, int renderMode) {
            int width = destination.getWidth();
            int height = destination.getHeight();
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = image.createGraphics();
            try {
                graphics.setBackground(java.awt.Color.WHITE);
                new PDFRenderer(document).renderPageToGraphics(
                        index, graphics, (float) width / getWidth(), (float) height / getHeight());
            } catch (IOException e) {
                throw new IllegalStateException("Could not render PDF page", e);
            } finally {
                graphics.dispose();
            }
            destination.setPixels(image.getRGB(0, 0, width, height, null, 0, width), 0, width, 0, 0, width, height);
        }

        @Override
        public void close() { }
    }
}
