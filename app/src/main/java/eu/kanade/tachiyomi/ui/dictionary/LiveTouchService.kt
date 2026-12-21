package eu.kanade.tachiyomi.ui.dictionary

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Does not request node access or key events. Idle outside a live session. */
class LiveTouchService : AccessibilityService() {
    internal companion object {
        var connected: LiveTouchService? = null
            private set
    }

    internal var session: LiveReadingSession? = null
        set(value) {
            field = value
            val info = serviceInfo ?: return
            if (value == null) {
                info.flags = info.flags and android.accessibilityservice.AccessibilityServiceInfo
                    .FLAG_REQUEST_TOUCH_EXPLORATION_MODE.inv()
                externalWindow = -1
                externalPackage = null
            }
            info.eventTypes = if (value == null) {
                0
            } else {
                AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            }
            serviceInfo = info
        }

    override fun onServiceConnected() {
        session = null
        connected = this
    }

    internal var externalWindow = -1
        private set
    internal var externalPackage: String? = null
        private set

    override fun onDestroy() {
        if (connected === this) connected = null
        session?.stop()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
        if (pkg == packageName || session == null) return
        externalWindow = event.windowId
        externalPackage = pkg
        session?.screenChanged()
    }

    override fun onInterrupt() {
        session?.stop()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        session?.stop()
        return super.onUnbind(intent)
    }

    internal suspend fun replay(path: Path, duration: Long) {
        val result = CompletableDeferred<Unit>()
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription) {
                result.complete(Unit)
            }

            override fun onCancelled(gestureDescription: GestureDescription) {
                result.complete(Unit)
            }
        }
        if (dispatchGesture(gesture, callback, null)) withTimeoutOrNull(duration + 1500) { result.await() }
    }
}
