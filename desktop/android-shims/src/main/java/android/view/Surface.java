package android.view;

/** Desktop Android runtime leaf: Surface holding a native window handle (HWND / X11 ID). */
public class Surface {
    // Read directly by aniyomi-mpv-lib's render.cpp (GetFieldID "nativeHandle" "J").
    public long nativeHandle;

    public void setNativeHandle(long handle) {
        this.nativeHandle = handle;
    }

    public long getNativeHandle() {
        return nativeHandle;
    }

    public boolean isValid() {
        return nativeHandle != 0L;
    }

    public void release() {
        nativeHandle = 0L;
    }
}
