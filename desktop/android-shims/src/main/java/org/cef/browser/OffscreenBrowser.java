package org.cef.browser;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.cef.CefClient;
import org.cef.callback.CefDragData;
import org.cef.handler.CefRenderHandler;
import org.cef.handler.CefScreenInfo;

/**
 * Off-screen browser that hands its frames to a {@link Surface}. JCEF's own one
 * draws into an OpenGL canvas. It lives in this package because the base class
 * is package-private.
 */
public final class OffscreenBrowser extends CefBrowser_N implements CefRenderHandler {
    public interface Surface {
        /** Size in CSS pixels. */
        Rectangle bounds();

        double scale();

        void paint(boolean popup, ByteBuffer bgra, int width, int height);

        /** @param bounds of the popup, e.g. a select list, or null when it is closed */
        void popup(Rectangle bounds);
    }

    private final Surface surface;
    private boolean focused;

    public OffscreenBrowser(CefClient client, Surface surface) {
        super(client, "about:blank", null, null, null, null);
        this.surface = surface;
    }

    @Override
    public void createImmediately() {
        createBrowser(getClient(), 0, getUrl(), true, false, null, getRequestContext());
    }

    /** CefClient requests the focus again whenever it is told that the browser got it. */
    @Override
    public void setFocus(boolean enable) {
        if (focused == enable) return;
        focused = enable;
        super.setFocus(enable);
    }

    public void resize() {
        Rectangle bounds = surface.bounds();
        wasResized(bounds.width, bounds.height);
    }

    public void mouse(MouseEvent event) {
        if (!(event instanceof MouseWheelEvent)) {
            sendMouseEvent(event);
            return;
        }
        // Chromium expects 120 for a wheel step of 3 lines and scrolls up for positive values, unlike AWT.
        MouseWheelEvent wheel = (MouseWheelEvent) event;
        int delta = (int) Math.round(wheel.getPreciseWheelRotation() * wheel.getScrollAmount() * -40);
        sendMouseWheelEvent(new MouseWheelEvent(wheel.getComponent(), wheel.getID(), wheel.getWhen(),
                wheel.getModifiersEx(), wheel.getX(), wheel.getY(), 0, false,
                MouseWheelEvent.WHEEL_BLOCK_SCROLL, 1, delta));
    }

    public void key(KeyEvent event) {
        // Enter is a line feed in AWT and a carriage return in Chromium, which submits forms with it.
        if (event.getID() == KeyEvent.KEY_TYPED && event.getKeyChar() == '\n') event.setKeyChar('\r');
        sendKeyEvent(event);
    }

    @Override
    public CefRenderHandler getRenderHandler() { return this; }

    @Override
    public Rectangle getViewRect(CefBrowser browser) { return surface.bounds(); }

    @Override
    public boolean getScreenInfo(CefBrowser browser, CefScreenInfo info) {
        Rectangle bounds = surface.bounds();
        info.Set(surface.scale(), 32, 8, false, bounds, bounds);
        return true;
    }

    @Override
    public Point getScreenPoint(CefBrowser browser, Point point) { return point; }

    @Override
    public void onPopupShow(CefBrowser browser, boolean show) {
        if (!show) surface.popup(null);
    }

    @Override
    public void onPopupSize(CefBrowser browser, Rectangle bounds) { surface.popup(bounds); }

    @Override
    public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirty, ByteBuffer buffer, int width, int height) {
        surface.paint(popup, buffer, width, height);
    }

    @Override
    public void addOnPaintListener(Consumer<CefPaintEvent> listener) { }

    @Override
    public void setOnPaintListener(Consumer<CefPaintEvent> listener) { }

    @Override
    public void removeOnPaintListener(Consumer<CefPaintEvent> listener) { }

    @Override
    public boolean onCursorChange(CefBrowser browser, int cursor) { return true; }

    @Override
    public boolean startDragging(CefBrowser browser, CefDragData data, int mask, int x, int y) { return false; }

    @Override
    public void updateDragCursor(CefBrowser browser, int operation) { }

    @Override
    public Component getUIComponent() { return null; }

    @Override
    public CompletableFuture<BufferedImage> createScreenshot(boolean nativeResolution) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException());
    }

    @Override
    protected CefBrowser_N createDevToolsBrowser(
            CefClient client, String url, CefRequestContext context, CefBrowser_N parent, Point inspectAt) {
        throw new UnsupportedOperationException();
    }
}
