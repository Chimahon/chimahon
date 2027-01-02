package eu.kanade.tachiyomi.ui.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewPropertyAnimator
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.core.view.isVisible
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.DisabledNavigation
import tachiyomi.core.common.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.abs

class ReaderNavigationOverlayView(context: Context, attributeSet: AttributeSet) : View(context, attributeSet) {

    private var viewPropertyAnimator: ViewPropertyAnimator? = null

    private var navigation: ViewerNavigation? = null

    private val isEInkMode: Boolean
        get() = Injekt.get<UiPreferences>().eInkMode().get() ||
            Injekt.get<ReaderPreferences>().eInkMode().get()

    fun setNavigation(navigation: ViewerNavigation, showOnStart: Boolean) {
        val firstLaunch = this.navigation == null
        this.navigation = navigation
        invalidate()

        if (isVisible || (!showOnStart && firstLaunch) || navigation is DisabledNavigation) {
            return
        }

        if (isEInkMode) {
            viewPropertyAnimator?.cancel()
            viewPropertyAnimator = null
            alpha = 1f
            isVisible = true
            return
        }

        viewPropertyAnimator = animate()
            .alpha(1f)
            .setDuration(FADE_DURATION)
            .withStartAction {
                isVisible = true
            }
            .withEndAction {
                viewPropertyAnimator = null
            }
        viewPropertyAnimator?.start()
    }

    private val regionPaint = Paint()
    private val eInkBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 1.5f
    }

    private val textPaint = Paint().apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        textSize = 64f
    }

    private val textBorderPaint = Paint().apply {
        textAlign = Paint.Align.CENTER
        color = Color.BLACK
        textSize = 64f
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }

    override fun onDraw(canvas: Canvas) {
        if (navigation == null) return
        val eInk = isEInkMode
        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

        navigation?.getRegions()?.forEach { region ->
            val rect = region.rectF

            if (eInk) {
                val bg = if (isNight) Color.BLACK else Color.WHITE
                val fg = if (isNight) Color.WHITE else Color.BLACK
                regionPaint.color = bg
                eInkBorderPaint.color = fg
                val left = width * rect.left
                val top = height * rect.top
                val right = width * rect.right
                val bottom = height * rect.bottom
                canvas.drawRect(left, top, right, bottom, regionPaint)
                canvas.drawRect(left, top, right, bottom, eInkBorderPaint)
                textPaint.color = fg
                canvas.withTranslation(x = left, y = top) {
                    val x = width * (abs(rect.left - rect.right) / 2)
                    val y = height * (abs(rect.top - rect.bottom) / 2)
                    drawText(context.stringResource(region.type.nameRes), x, y, textPaint)
                }
            } else {
                // Scale rect from 1f,1f to screen width and height
                canvas.withScale(width.toFloat(), height.toFloat()) {
                    regionPaint.color = region.type.color
                    drawRect(rect, regionPaint)
                }

                // Don't want scale anymore because it messes with drawText
                // Translate origin to rect start (left, top)
                textPaint.color = Color.WHITE
                canvas.withTranslation(x = (width * rect.left), y = (height * rect.top)) {
                    // Calculate center of rect width on screen
                    val x = width * (abs(rect.left - rect.right) / 2)

                    // Calculate center of rect height on screen
                    val y = height * (abs(rect.top - rect.bottom) / 2)

                    drawText(context.stringResource(region.type.nameRes), x, y, textBorderPaint)
                    drawText(context.stringResource(region.type.nameRes), x, y, textPaint)
                }
            }
        }
    }

    override fun performClick(): Boolean {
        super.performClick()

        if (isEInkMode && isVisible) {
            viewPropertyAnimator?.cancel()
            viewPropertyAnimator = null
            isVisible = false
            return true
        }

        if (viewPropertyAnimator == null && isVisible) {
            viewPropertyAnimator = animate()
                .alpha(0f)
                .setDuration(FADE_DURATION)
                .withEndAction {
                    isVisible = false
                    viewPropertyAnimator = null
                }
            viewPropertyAnimator?.start()
        }

        return true
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        // Hide overlay if user start tapping or swiping
        performClick()
        return super.onTouchEvent(event)
    }
}

private const val FADE_DURATION = 1000L
