package javax.microedition.khronos.egl;

/** Desktop Android runtime leaf: EGL10 surface for GLUtil texture-limit probe. */
public interface EGL10 extends EGL {
    Object EGL_DEFAULT_DISPLAY = new Object();
    int EGL_MAX_PBUFFER_WIDTH = 0x302C;
    int EGL_MAX_PBUFFER_HEIGHT = 0x302A;

    EGLDisplay eglGetDisplay(Object nativeDisplay);
    boolean eglInitialize(EGLDisplay display, int[] majorMinor);
    boolean eglGetConfigs(EGLDisplay display, EGLConfig[] configs, int configSize, int[] numConfig);
    boolean eglGetConfigAttrib(EGLDisplay display, EGLConfig config, int attribute, int[] value);
    boolean eglTerminate(EGLDisplay display);
}
