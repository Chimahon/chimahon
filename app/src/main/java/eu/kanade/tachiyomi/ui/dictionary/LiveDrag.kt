package eu.kanade.tachiyomi.ui.dictionary

import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.TouchInteractionController
import android.graphics.Path
import android.graphics.Region
import android.view.Display
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi
import chimahon.ocr.LiveBox
import chimahon.ocr.LiveTarget
import kotlin.math.hypot

/** Opt in only. No exploration flag while the popup is open or the session is idle. */
@RequiresApi(33)
internal class LiveDrag(private val service: LiveTouchService) : TouchInteractionController.Callback {
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val displayId = Display.DEFAULT_DISPLAY
    private var controller: TouchInteractionController? = null
    private var targets: List<LiveTarget> = emptyList()
    private var submit: LiveGesture? = null
    private var current: LiveTarget? = null
    private var x = 0f
    private var y = 0f

    fun start(screen: LiveBox, lines: List<LiveTarget>, callback: LiveGesture): Boolean {
        val info = service.serviceInfo ?: return false
        if (info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION == 0) return false
        return runCatching {
            val ctl = service.getTouchInteractionController(displayId) ?: return false
            controller = ctl
            targets = lines
            submit = callback
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            service.serviceInfo = info
            val pass = Region(screen.rect())
            for (target in lines) pass.op(target.hit.rect(), Region.Op.DIFFERENCE)
            service.setTouchExplorationPassthroughRegion(displayId, pass)
            service.setGestureDetectionPassthroughRegion(displayId, pass)
            ctl.registerCallback(service.mainExecutor, this)
            true
        }.getOrElse {
            pause()
            false
        }
    }

    fun pause() {
        val ctl = controller ?: return
        controller = null
        submit = null
        targets = emptyList()
        current = null
        runCatching { ctl.unregisterCallback(this) }
        runCatching { service.setTouchExplorationPassthroughRegion(displayId, Region()) }
        runCatching { service.setGestureDetectionPassthroughRegion(displayId, Region()) }
        service.serviceInfo?.let {
            it.flags = it.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE.inv()
            service.serviceInfo = it
        }
    }

    override fun onMotionEvent(event: MotionEvent) {
        val ctl = controller ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.rawX
                y = event.rawY
                current = targets.firstOrNull { it.hit.contains(x, y) }
                if (current != null) return
            }
            MotionEvent.ACTION_MOVE -> if (current == null || hypot(event.rawX - x, event.rawY - y) <= slop) return
            MotionEvent.ACTION_POINTER_DOWN -> Unit
            MotionEvent.ACTION_UP -> {
                val line = current ?: return
                current = null
                val elapsed = event.eventTime - event.downTime
                val path = if (elapsed < ViewConfiguration.getLongPressTimeout()) null else Path().apply { moveTo(x, y) }
                submit?.invoke(line.box.rect(), x, y, path, elapsed.coerceIn(1, 5000))
                return
            }
            else -> return
        }
        current = null
        // A state transition may already be queued by the system.
        runCatching { ctl.requestDelegating() }
    }

    override fun onStateChanged(state: Int) {
        if (state == TouchInteractionController.STATE_CLEAR) current = null
    }
}
