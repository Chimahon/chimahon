package chimahon.novel.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Size
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE
import kotlin.math.abs

/**
 * Image-only (FXL/manga) chapter page without the WebView.
 *
 * Reuses the same Coil -> bitmap -> SSIV pipeline as [NovelImageView] so
 * very large pages tile instead of blowing up the heap. No OCR overlay is
 * attached here: OCR lookup stays available from illustration taps inside
 * text chapters via [NovelImageViewer]. Any fling/tap-zone/drag at the
 * (single) page edge turns the chapter, matching the old WebView behaviour
 * where an image-only chapter paginates straight to the next chapter.
 */
@Composable
fun NativeImageChapterView(
    modifier: Modifier = Modifier,
    imageUrl: String?,
    backgroundColor: Int,
    verticalWriting: Boolean,
    swipeThresholdPx: Int = 96,
    tapZonePercent: Int = 20,
    isPopupActive: Boolean = false,
    onNextChapter: () -> Boolean,
    onPreviousChapter: () -> Boolean,
    onTap: () -> Unit = {},
    onTapTop: () -> Unit = {},
    onDismissPopupRequested: () -> Unit = {},
) {
    val context = LocalContext.current
    var loading by remember(imageUrl) { mutableStateOf(imageUrl != null) }
    var loadFailed by remember(imageUrl) { mutableStateOf(false) }
    val holder = remember { mutableListOf<ImageChapterView>() }

    DisposableEffect(imageUrl) {
        onDispose {
            holder.firstOrNull()?.clearImage()
            holder.clear()
        }
    }

    Box(modifier = modifier.background(Color(backgroundColor))) {
        if (imageUrl != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ImageChapterView(ctx).also { view ->
                        holder.clear()
                        holder += view
                        view.onTap = { x, y ->
                            if (isPopupActive) {
                                onDismissPopupRequested()
                            } else {
                                val w = view.width.toFloat().coerceAtLeast(1f)
                                val h = view.height.toFloat().coerceAtLeast(1f)
                                val zoneX = (w * tapZonePercent / 100f).coerceAtLeast(1f)
                                val zoneY = (64f * ctx.resources.displayMetrics.density).coerceAtLeast(1f)
                                when {
                                    y < zoneY || y > h - zoneY -> onTapTop()
                                    verticalWriting -> {
                                        if (x < zoneX) onNextChapter()
                                        else if (x > w - zoneX) onPreviousChapter()
                                        else onTap()
                                    }
                                    else -> {
                                        if (x > w - zoneX) onNextChapter()
                                        else if (x < zoneX) onPreviousChapter()
                                        else onTap()
                                    }
                                }
                            }
                        }
                        view.onSwipe = { forward -> if (forward) onNextChapter() else onPreviousChapter() }
                        view.flingThresholdPx = swipeThresholdPx
                        view.verticalWriting = verticalWriting
                        view.loadImage(ctx, imageUrl) { ok ->
                            loading = false
                            loadFailed = !ok
                        }
                    }
                },
                update = { view ->
                    view.verticalWriting = verticalWriting
                    view.flingThresholdPx = swipeThresholdPx
                    if (view.loadedUri != imageUrl) {
                        loading = true
                        loadFailed = false
                        view.loadImage(context, imageUrl) { ok ->
                            loading = false
                            loadFailed = !ok
                        }
                    }
                },
            )
        }
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else if (loadFailed) {
            androidx.compose.material3.Text(
                text = "Couldn't load image",
                color = Color(backgroundColor).let {
                    if ((it.red * 0.299 + it.green * 0.587 + it.blue * 0.114) > 0.5) Color.Black else Color.White
                },
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

private class ImageChapterView(context: Context) : FrameLayout(context) {
    private val ssiv = SubsamplingScaleImageView(context).apply {
        setMinimumScaleType(SCALE_TYPE_CENTER_INSIDE)
        setMinimumDpi(1)
        setDoubleTapZoomDuration(300)
        setPanLimit(SubsamplingScaleImageView.PAN_LIMIT_INSIDE)
        setZoomEnabled(true)
    }

    var onTap: ((Float, Float) -> Unit)? = null
    var onSwipe: ((Boolean) -> Unit)? = null
    var verticalWriting: Boolean = true
    var flingThresholdPx: Int = 96

    var loadedUri: String? = null
        private set
    private var loadedBitmap: Bitmap? = null
    private var downX = 0f
    private var downY = 0f
    private var handledFling = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            onTap?.invoke(event.x, event.y)
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            val start = e1 ?: return false
            val dx = e2.x - start.x
            val dy = e2.y - start.y
            // Only the reading axis turns chapters; the other axis is pan/zoom.
            if (verticalWriting) {
                if (abs(dx) < abs(dy)) return false
                if (abs(dx) < flingThresholdPx || abs(velocityX) < 400f) return false
                handledFling = true
                // Vertical RTL: swipe right -> forward.
                onSwipe?.invoke(dx > 0f)
                return true
            } else {
                if (abs(dy) < abs(dx)) return false
                if (abs(dy) < flingThresholdPx || abs(velocityY) < 400f) return false
                handledFling = true
                // Horizontal LTR: swipe up -> forward.
                onSwipe?.invoke(dy < 0f)
                return true
            }
        }
    })

    init {
        addView(ssiv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        ssiv.setOnImageEventListener(
            object : SubsamplingScaleImageView.DefaultOnImageEventListener() {
                override fun onReady() {
                    val base = ssiv.scale
                    if (base > 0f) {
                        ssiv.maxScale = base * 5f
                        ssiv.setDoubleTapZoomScale(base * 2f)
                    }
                }
            },
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                handledFling = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    handledFling = handledFling || detector.onTouchEvent(event)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!handledFling) detector.onTouchEvent(event)
            }
            MotionEvent.ACTION_CANCEL -> handledFling = false
        }
        return if (handledFling) true else super.onTouchEvent(event)
    }

    fun loadImage(context: Context, uri: String, onDone: (Boolean) -> Unit) {
        if (uri == loadedUri) {
            onDone(loadedBitmap != null)
            return
        }
        loadedUri = uri
        clearImage()
        val req = ImageRequest.Builder(context)
            .data(uri)
            .size(Size.ORIGINAL)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .target(
                onSuccess = { result ->
                    if (uri != loadedUri) return@target
                    val drawable: Drawable = result.asDrawable(context.resources)
                    val src: Bitmap? = (drawable as? BitmapDrawable)?.bitmap
                    if (src != null) {
                        val config = src.config?.takeIf { it != Bitmap.Config.HARDWARE }
                            ?: Bitmap.Config.ARGB_8888
                        val copy = try {
                            if (src.config == config) src else src.copy(config, false)
                        } catch (_: Throwable) {
                            src
                        }
                        loadedBitmap = copy
                        ssiv.setImage(ImageSource.bitmap(copy))
                        onDone(true)
                    } else {
                        onDone(false)
                    }
                },
                onError = {
                    if (uri == loadedUri) onDone(false)
                },
            )
            .build()
        context.imageLoader.enqueue(req)
    }

    fun clearImage() {
        loadedBitmap?.let { if (!it.isRecycled) it.recycle() }
        loadedBitmap = null
        loadedUri = null
        try {
            ssiv.recycle()
        } catch (_: Exception) {
        }
    }

    override fun onDetachedFromWindow() {
        clearImage()
        super.onDetachedFromWindow()
    }
}
