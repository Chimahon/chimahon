package javax.microedition.khronos.egl;

/** Desktop Android runtime leaf: EGLContext returning a desktop EGL10 reporting 16384px textures. */
public class EGLContext {
    private static final EGL10 DESKTOP_EGL = new EGL10() {
        @Override
        public EGLDisplay eglGetDisplay(Object nativeDisplay) {
            return new EGLDisplay();
        }

        @Override
        public boolean eglInitialize(EGLDisplay display, int[] majorMinor) {
            if (majorMinor != null && majorMinor.length >= 2) {
                majorMinor[0] = 1;
                majorMinor[1] = 4;
            }
            return true;
        }

        @Override
        public boolean eglGetConfigs(EGLDisplay display, EGLConfig[] configs, int configSize, int[] numConfig) {
            if (numConfig != null && numConfig.length > 0) numConfig[0] = 1;
            if (configs != null && configs.length > 0) configs[0] = new EGLConfig();
            return true;
        }

        @Override
        public boolean eglGetConfigAttrib(EGLDisplay display, EGLConfig config, int attribute, int[] value) {
            if (value != null && value.length > 0) {
                value[0] = (attribute == EGL_MAX_PBUFFER_WIDTH || attribute == EGL_MAX_PBUFFER_HEIGHT) ? 16384 : 0;
            }
            return true;
        }

        @Override
        public boolean eglTerminate(EGLDisplay display) {
            return true;
        }
    };

    public static EGL getEGL() {
        return DESKTOP_EGL;
    }
}
