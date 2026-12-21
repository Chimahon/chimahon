package eu.kanade.tachiyomi.ui.dictionary

import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import chimahon.ocr.DragPoint
import chimahon.ocr.LiveBox
import chimahon.ocr.LiveTarget
import chimahon.ocr.liveTargets
import chimahon.ocr.replayDuration
import java.lang.reflect.Proxy
import kotlin.math.hypot
import kotlin.math.roundToInt

internal typealias LiveGesture = (Rect, Float, Float, Path?, Long) -> Unit

internal fun LiveBox.rect() = Rect(left, top, right, bottom)
internal fun Rect.box() = LiveBox(left, top, right, bottom)

/** Reuse one region window, or a bounded pool when internal insets are unavailable. */
internal class LiveTargets(private val service: LiveTouchService, private val directDrag: Boolean) {
    private val wm = service.getSystemService(WindowManager::class.java)!!
    private val config = ViewConfiguration.get(service)
    private val pool = mutableListOf<View>()
    private val full by lazy { View(service) }
    private var regionAllowed = true
    private var regionListener: RegionListener? = null
    private var direct: LiveDrag? = null
    private var generation = 0
    private var tracker: VelocityTracker? = null
    private var active: LiveTarget? = null
    private val samples = ArrayList<DragPoint>()
    private var moved = false

    fun clear() {
        generation++
        endTracking()
        if (Build.VERSION.SDK_INT >= 33) direct?.pause()
        pool.forEach { it.visibility = View.GONE }
        if (full.parent != null) full.visibility = View.GONE
    }

    fun close() {
        clear()
        regionListener?.detach()
        (pool + full).forEach { runCatching { wm.removeViewImmediate(it) } }
        pool.clear()
    }

    fun install(lines: List<Rect>, width: Int, height: Int, onGesture: LiveGesture) {
        clear()
        if (lines.isEmpty()) return
        val epoch = generation
        val display = LiveBox(0, 0, width, height)
        fun installIn(safe: LiveBox) {
            if (generation != epoch) return
            val slop = (service.resources.displayMetrics.density * 4).roundToInt()
            val targets = liveTargets(lines.map { it.box() }, safe, slop)
            if (targets.isEmpty()) return
            if (Build.VERSION.SDK_INT >= 33 && directDrag) {
                val controller = direct ?: LiveDrag(service).also { direct = it }
                if (controller.start(display, targets, onGesture)) return
            }
            var fallbackInstalled = false
            fun fallback() {
                if (generation != epoch || fallbackInstalled) return
                fallbackInstalled = true
                regionAllowed = false
                regionListener?.detach()
                regionListener = null
                if (full.parent != null) wm.removeViewImmediate(full)
                for ((i, target) in targets.take(64).withIndex()) {
                    val view = pool.getOrNull(i) ?: View(service).also { pool += it }
                    view.setOnTouchListener { _, e -> track(e, target, width, height, onGesture) }
                    show(view, target.hit, false, epoch) { view.visibility = View.GONE }
                }
            }
            if (!regionAllowed) {
                fallback()
                return
            }
            // Never enable the whole screen while probing reflection. Android
            // can reject a hidden interface even if its class was resolved.
            val region = Region()
            targets.forEach { region.op(it.hit.rect(), Region.Op.UNION) }
            full.setOnTouchListener { _, e ->
                val target = targets.firstOrNull { it.hit.contains(e.rawX, e.rawY) }
                if (e.actionMasked == MotionEvent.ACTION_DOWN && target == null) {
                    // OEM ignored the verified region. Forward this stream and retire the window.
                    regionAllowed = false
                }
                track(e, target, width, height, onGesture)
            }
            show(full, display, true, epoch) { fallback() }
            val listener = regionListener ?: RegionListener.tryAttach(full)?.also { regionListener = it }
            if (listener == null) return fallback()
            listener.update(region, {
                if (epoch == generation && regionAllowed && full.isAttachedToWindow) {
                    val params = full.layoutParams as LayoutParams
                    if (params.flags and LayoutParams.FLAG_NOT_TOUCHABLE != 0) {
                        params.flags = params.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                        wm.updateViewLayout(full, params)
                    }
                }
            }) { fallback() }
            full.requestLayout()
            full.postDelayed({
                if (generation == epoch && regionAllowed && !listener.verified) fallback()
            }, 120)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                WindowInsets.Type.systemGestures() or WindowInsets.Type.mandatorySystemGestures()
            val insets = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(mask)
            installIn(LiveBox(insets.left, insets.top, width - insets.right, height - insets.bottom))
        } else {
            // Read legacy stable/gesture insets from an attached, untouchable window.
            val probe = pool.firstOrNull() ?: View(service).also { pool += it }
            show(probe, display, true, epoch) { probe.visibility = View.GONE }
            probe.setOnApplyWindowInsetsListener { _, insets ->
                probe.setOnApplyWindowInsetsListener(null)
                probe.post {
                    if (epoch == generation) {
                        probe.visibility = View.GONE
                        installIn(legacySafe(insets, width, height))
                    }
                }
                insets
            }
            probe.requestApplyInsets()
        }
    }

    @Suppress("DEPRECATION")
    private fun legacySafe(insets: WindowInsets, width: Int, height: Int): LiveBox {
        val cutout = if (Build.VERSION.SDK_INT >= 28) insets.displayCutout else null
        val gestures = if (Build.VERSION.SDK_INT >= 29) insets.systemGestureInsets else null
        return LiveBox(
            maxOf(insets.stableInsetLeft, cutout?.safeInsetLeft ?: 0, gestures?.left ?: 0),
            maxOf(insets.stableInsetTop, cutout?.safeInsetTop ?: 0, gestures?.top ?: 0),
            width - maxOf(insets.stableInsetRight, cutout?.safeInsetRight ?: 0, gestures?.right ?: 0),
            height - maxOf(insets.stableInsetBottom, cutout?.safeInsetBottom ?: 0, gestures?.bottom ?: 0),
        )
    }

    private fun show(view: View, bounds: LiveBox, probe: Boolean, epoch: Int, shifted: () -> Unit) {
        val params = LayoutParams(
            bounds.width, bounds.height, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                (if (probe) LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = bounds.left
            y = bounds.top
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
            }
        }
        view.visibility = View.VISIBLE
        if (view.parent == null) wm.addView(view, params) else wm.updateViewLayout(view, params)
        view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                view.viewTreeObserver.removeOnPreDrawListener(this)
                val origin = IntArray(2)
                view.getLocationOnScreen(origin)
                if (origin[0] != bounds.left || origin[1] != bounds.top ||
                    view.width != bounds.width || view.height != bounds.height
                ) {
                    view.post { if (epoch == generation) shifted() }
                }
                return true
            }
        })
    }

    private fun endTracking() {
        tracker?.recycle()
        tracker = null
        samples.clear()
        active = null
    }

    private fun track(event: MotionEvent, target: LiveTarget?, width: Int, height: Int, submit: LiveGesture): Boolean {
        val x = event.rawX.coerceIn(0f, width - 1f)
        val y = event.rawY.coerceIn(0f, height - 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                endTracking()
                moved = false
                active = target
                tracker = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> endTracking()
        }
        val velocity = tracker ?: return true
        velocity.addMovement(event)
        samples += DragPoint(x, y, event.eventTime)
        val first = samples.first()
        moved = moved || hypot(x - first.x, y - first.y) > config.scaledTouchSlop
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            velocity.computeCurrentVelocity(1000)
            val speed = hypot(velocity.xVelocity, velocity.yVelocity)
            val line = active?.box
            val duration = event.eventTime - first.time
            val drag = moved || duration >= ViewConfiguration.getLongPressTimeout()
            val path = if (!drag && line != null) null else Path().apply {
                moveTo(first.x, first.y)
                if (moved) for (point in samples) lineTo(point.x, point.y)
            }
            val time = if (moved) replayDuration(samples, speed, config.scaledMinimumFlingVelocity) else duration.coerceIn(1, 5000)
            endTracking()
            submit(line?.rect() ?: Rect(), first.x, first.y, path, time)
        }
        return true
    }
}

/** Optional framework hook. No hidden API exemptions, and no touch until the
 * actual traversal has accepted and returned the requested region. */
private class RegionListener(private val view: View) {
    private val observer get() = view.viewTreeObserver
    private val type = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
    private val info = Class.forName("android.view.ViewTreeObserver\$InternalInsetsInfo")
    private val set = info.getMethod("setTouchableInsets", Int::class.javaPrimitiveType)
    private val field = info.getField("touchableRegion")
    private val mode = info.getField("TOUCHABLE_INSETS_REGION").getInt(null)
    private val remove = ViewTreeObserver::class.java.getMethod("removeOnComputeInternalInsetsListener", type)
    private var region = Region()
    private var success: () -> Unit = {}
    private var failure: () -> Unit = {}
    var verified = false
        private set
    private val proxy = Proxy.newProxyInstance(view.context.classLoader, arrayOf(type)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args?.get(0)
            "toString" -> "LiveRegionListener"
            else -> {
                val result = runCatching {
                    val insets = args!![0]
                    set.invoke(insets, mode)
                    val value = field.get(insets) as Region
                    value.set(region)
                    check(value == region)
                }
                if (!verified) {
                    verified = result.isSuccess
                    val callback = if (verified) success else failure
                    view.post { callback() }
                } else if (result.isFailure) view.post { failure() }
                null
            }
        }
    }

    fun update(next: Region, ok: () -> Unit, fallback: () -> Unit) {
        verified = false
        region = next
        success = ok
        failure = fallback
    }

    fun detach() {
        runCatching { remove.invoke(observer, proxy) }
    }

    companion object {
        fun tryAttach(view: View) = runCatching {
            RegionListener(view).also {
                ViewTreeObserver::class.java.getMethod("addOnComputeInternalInsetsListener", it.type)
                    .invoke(it.observer, it.proxy)
            }
        }.getOrNull()
    }
}
