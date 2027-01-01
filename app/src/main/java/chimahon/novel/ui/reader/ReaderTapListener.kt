package chimahon.novel.ui.reader

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View

/** Use Android's double-tap timing and distance. All other taps remain immediate. */
internal abstract class ReaderTapListener(private val view: View) : GestureDetector.SimpleOnGestureListener() {
    private var pending: (() -> Unit)? = null

    abstract fun wordAction(x: Float, y: Float): (() -> Unit)?
    abstract fun singleTap(x: Float, y: Float)

    override fun onDown(e: MotionEvent) = true

    override fun onSingleTapUp(e: MotionEvent): Boolean {
        pending = wordAction(e.x, e.y)
        if (pending == null) singleTap(e.x, e.y)
        view.performClick()
        return true
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        if (pending != null && view.isAttachedToWindow) singleTap(e.x, e.y)
        pending = null
        return true
    }

    override fun onDoubleTapEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            pending?.invoke()
            pending = null
        }
        return true
    }
}
