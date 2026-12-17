package android.view;

/** Desktop Android runtime leaf: SurfaceHolder interface. */
public interface SurfaceHolder {
    interface Callback {
        void surfaceCreated(SurfaceHolder holder);
        void surfaceChanged(SurfaceHolder holder, int format, int width, int height);
        void surfaceDestroyed(SurfaceHolder holder);
    }

    void addCallback(Callback callback);
    void removeCallback(Callback callback);
    Surface getSurface();
    boolean isCreating();
    void setKeepScreenOn(boolean screenOn);
}
