package desktop.ocr

import java.util.concurrent.atomic.AtomicBoolean

/**
 * JNI bridge to `chimahon_screenai_jni`, which loads `chromescreenai.{dll,so}`
 * from `<filesDir>/screenai_models`.
 */
object ScreenAiNative {
    private val loaded = AtomicBoolean(false)
    private val loadFailed = AtomicBoolean(false)

    fun ensureLoaded(): Boolean {
        if (loaded.get()) return true
        if (loadFailed.get()) return false
        synchronized(this) {
            if (loaded.get()) return true
            if (loadFailed.get()) return false
            return try {
                System.loadLibrary("chimahon_screenai_jni")
                loaded.set(true)
                true
            } catch (t: Throwable) {
                loadFailed.set(true)
                System.err.println("[desktop-ocr] Failed to load chimahon_screenai_jni: $t")
                false
            }
        }
    }

    @JvmStatic
    external fun nativeInit(resourcesDir: String): Boolean

    @JvmStatic
    external fun nativeMaxDimension(): Int

    @JvmStatic
    external fun nativePerformOCR(rgba: ByteArray, width: Int, height: Int, light: Boolean): ByteArray?

    @JvmStatic
    external fun nativeShutdown()
}
