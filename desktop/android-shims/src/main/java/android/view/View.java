package android.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;

import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * Desktop shim for android.view.View (standalone, not a Swing component).
 * SSIV subclasses this. Embedding (Compose SwingPanel / test harness)
 * drives it via setSize/paint(Graphics) and forwards mouse events through
 * dispatchTouchEvent. getParent() can return ViewParent here because this
 * class does not extend java.awt.Component (whose getParent() would clash).
 */
public class View {
    private static final android.os.Handler UI_HANDLER = new android.os.Handler();

    public interface OnLongClickListener {
        boolean onLongClick(View v);
    }

    public interface OnClickListener {
        void onClick(View v);
    }

    public interface OnTouchListener {
        boolean onTouch(View v, MotionEvent event);
    }

    public interface OnKeyListener {
        boolean onKey(View v, int keyCode, KeyEvent event);
    }

    public interface OnCreateContextMenuListener {
        void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo);
    }

    public interface OnScrollChangeListener {
        void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY);
    }

    public static final int SYSTEM_UI_FLAG_LOW_PROFILE = 0x00000001;
    public static final int SYSTEM_UI_FLAG_HIDE_NAVIGATION = 0x00000002;
    public static final int SYSTEM_UI_FLAG_FULLSCREEN = 0x00000004;
    public static final int SYSTEM_UI_FLAG_LAYOUT_STABLE = 0x00000100;
    public static final int SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION = 0x00000200;
    public static final int SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN = 0x00000400;
    public static final int SYSTEM_UI_FLAG_IMMERSIVE = 0x00000800;
    public static final int SYSTEM_UI_FLAG_IMMERSIVE_STICKY = 0x00001000;

    public static final int VISIBLE = 0;
    public static final int INVISIBLE = 4;
    public static final int GONE = 8;
    public static final int LAYOUT_DIRECTION_LTR = 0;
    public static final int LAYOUT_DIRECTION_RTL = 1;
    public static final int LAYOUT_DIRECTION_INHERIT = 2;
    public static final int LAYOUT_DIRECTION_LOCALE = 3;

    private static final java.util.concurrent.atomic.AtomicInteger NEXT_VIEW_ID =
            new java.util.concurrent.atomic.AtomicInteger(1);

    public static int generateViewId() {
        return NEXT_VIEW_ID.getAndIncrement();
    }

    public static class MeasureSpec {
        public static final int MODE_UNSPECIFIED = 0;
        public static final int MODE_EXACTLY = 1 << 30;
        public static final int MODE_AT_MOST = 2 << 30;
        public static final int UNSPECIFIED = MODE_UNSPECIFIED;
        public static final int EXACTLY = MODE_EXACTLY;
        public static final int AT_MOST = MODE_AT_MOST;

        public static int makeMeasureSpec(int size, int mode) {
            return (size & 0x3FFFFFFF) | mode;
        }

        public static int getMode(int measureSpec) { return measureSpec & 0xC0000000; }
        public static int getSize(int measureSpec) { return measureSpec & 0x3FFFFFFF; }
    }

    public static class LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public int width;
        public int height;

        public LayoutParams(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public LayoutParams(Context context, android.util.AttributeSet attrs) {
            width = WRAP_CONTENT;
            height = WRAP_CONTENT;
        }
    }

    private final Context context;
    private OnLongClickListener longClickListener;
    private OnClickListener clickListener;
    private OnTouchListener touchListener;
    private OnKeyListener keyListener;
    private Object tag;
    private float alpha = 1f;
    private int visibility = VISIBLE;
    private boolean keepScreenOn;
    private android.view.WindowId windowId;
    private ViewGroup.LayoutParams layoutParams;
    private int width;
    private int height;
    private int scrollX;
    private int scrollY;
    protected int mLeft;
    protected int mTop;
    protected int mRight;
    protected int mBottom;
    ViewGroup parentGroup;

    public int getLeft() { return mLeft; }
    public int getTop() { return mTop; }
    public int getRight() { return mRight; }
    public int getBottom() { return mBottom; }
    private int paddingLeft;
    private int paddingTop;
    private int paddingRight;
    private int paddingBottom;

    public void setPadding(int left, int top, int right, int bottom) {
        paddingLeft = left;
        paddingTop = top;
        paddingRight = right;
        paddingBottom = bottom;
    }

    public void setPaddingRelative(int start, int top, int end, int bottom) {
        setPadding(start, top, end, bottom);
    }

    public int getPaddingLeft() { return paddingLeft; }
    public int getPaddingTop() { return paddingTop; }
    public int getPaddingRight() { return paddingRight; }
    public int getPaddingBottom() { return paddingBottom; }
    public int getPaddingStart() { return paddingLeft; }
    public int getPaddingEnd() { return paddingRight; }

    public View() {
        this.context = null;
    }

    public View(Context context) {
        this.context = context;
    }

    public View(Context context, android.util.AttributeSet attrs) {
        this.context = context;
    }

    public View(Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        this.context = context;
    }

    public Context getContext() { return context; }

    public android.content.res.Resources getResources() {
        return context != null ? context.getResources() : null;
    }

    public android.view.WindowId getWindowId() {
        if (windowId == null) windowId = new android.view.WindowId();
        return windowId;
    }

    private android.os.Handler handler;

    public android.os.Handler getHandler() {
        if (handler == null) handler = new android.os.Handler();
        return handler;
    }

    public float getAlpha() { return alpha; }
    public void setAlpha(float alpha) { this.alpha = alpha; }
    public int getVisibility() { return visibility; }
    public void setVisibility(int visibility) {
        if (this.visibility == visibility) return;
        this.visibility = visibility;
        requestLayout();
        invalidate();
    }
    public boolean isShown() {
        return visibility == VISIBLE && (parentGroup == null || parentGroup.isShown());
    }
    public boolean getKeepScreenOn() { return keepScreenOn; }
    public void setKeepScreenOn(boolean keepScreenOn) { this.keepScreenOn = keepScreenOn; }
    private int id = NO_ID;
    public static final int NO_ID = -1;

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    @SuppressWarnings("unchecked")
    public <T extends View> T findViewById(int id) {
        return id != NO_ID && id == this.id ? (T) this : null;
    }

    public View getRootView() {
        View root = this;
        while (root.parentGroup != null) root = root.parentGroup;
        return root;
    }

    private java.util.Map<Integer, Object> keyedTags;
    public Object getTag() { return tag; }
    public void setTag(Object tag) { this.tag = tag; }
    public Object getTag(int key) { return keyedTags != null ? keyedTags.get(key) : null; }
    public void setTag(int key, Object tag) {
        if (keyedTags == null) keyedTags = new java.util.HashMap<>();
        keyedTags.put(key, tag);
    }
    public void setOnClickListener(OnClickListener listener) { this.clickListener = listener; }
    public boolean performClick() {
        if (clickListener != null) {
            clickListener.onClick(this);
            return true;
        }
        return false;
    }
    public boolean postOnAnimation(Runnable action) { return post(action); }

    protected void onDraw(Canvas canvas) {
    }

    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                getDefaultSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                getDefaultSize(getSuggestedMinimumHeight(), heightMeasureSpec));
    }

    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
    }

    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    }

    public final void measure(int widthMeasureSpec, int heightMeasureSpec) {
        onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    public void layout(int l, int t, int r, int b) {
        int oldw = width, oldh = height;
        int oldl = mLeft, oldt = mTop, oldr = mRight, oldb = mBottom;
        mLeft = l;
        mTop = t;
        mRight = r;
        mBottom = b;
        width = r - l;
        height = b - t;
        laidOut = true;
        layoutRequested = false;
        if (width != oldw || height != oldh) {
            onSizeChanged(width, height, oldw, oldh);
        }
        onLayout(l != 0 || t != 0, l, t, r, b);
        if (layoutChangeListeners != null && !layoutChangeListeners.isEmpty()) {
            for (OnLayoutChangeListener listener : new java.util.ArrayList<>(layoutChangeListeners)) {
                listener.onLayoutChange(this, l, t, r, b, oldl, oldt, oldr, oldb);
            }
        }
    }

    public void setSize(int newWidth, int newHeight) {
        int oldw = width, oldh = height;
        width = newWidth;
        height = newHeight;
        if (newWidth != oldw || newHeight != oldh) {
            onSizeChanged(newWidth, newHeight, oldw, oldh);
        }
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    private int measuredWidth;
    private int measuredHeight;

    public final void setMeasuredDimension(int measuredWidth, int measuredHeight) {
        this.measuredWidth = measuredWidth;
        this.measuredHeight = measuredHeight;
    }

    public int getMeasuredWidth() { return measuredWidth != 0 ? measuredWidth : width; }
    public int getMeasuredHeight() { return measuredHeight != 0 ? measuredHeight : height; }
    private int minWidthPx;
    private int minHeightPx;
    private android.graphics.drawable.Drawable background;

    public int getSuggestedMinimumWidth() { return minWidthPx; }
    public int getSuggestedMinimumHeight() { return minHeightPx; }
    public void setMinimumWidth(int minWidth) { minWidthPx = minWidth; }
    public void setMinimumHeight(int minHeight) { minHeightPx = minHeight; }
    public int getMinimumWidth() { return minWidthPx; }
    public int getMinimumHeight() { return minHeightPx; }

    public void setBackground(android.graphics.drawable.Drawable drawable) {
        background = drawable;
        invalidate();
    }

    public void setBackgroundColor(int color) {
        setBackground(new android.graphics.drawable.ColorDrawable(color));
    }

    public android.graphics.drawable.Drawable getBackground() { return background; }

    public static int resolveSize(int size, int measureSpec) {
        int mode = MeasureSpec.getMode(measureSpec);
        int specSize = MeasureSpec.getSize(measureSpec);
        switch (mode) {
            case MeasureSpec.EXACTLY: return specSize;
            case MeasureSpec.AT_MOST: return Math.min(size, specSize);
            default: return size;
        }
    }

    public static int getDefaultSize(int size, int measureSpec) {
        int specSize = MeasureSpec.getSize(measureSpec);
        int mode = MeasureSpec.getMode(measureSpec);
        return mode == MeasureSpec.UNSPECIFIED ? size : specSize;
    }

    public boolean isAttachedToWindow() { return attachedToWindow; }

    private boolean attachedToWindow;

    public boolean hasTransientState() { return hasTransientState; }
    public void setHasTransientState(boolean hasTransientState) { this.hasTransientState = hasTransientState; }

    private float translationX;
    private float translationY;
    private float scaleX = 1f;
    private float scaleY = 1f;
    private float pivotX = Float.NaN;
    private float pivotY = Float.NaN;

    public float getX() { return translationX + mLeft; }
    public void setX(float x) { translationX = x - mLeft; }
    public float getY() { return translationY + mTop; }
    public void setY(float y) { translationY = y - mTop; }
    public float getTranslationX() { return translationX; }
    public void setTranslationX(float translationX) { this.translationX = translationX; }
    public float getTranslationY() { return translationY; }
    public void setTranslationY(float translationY) { this.translationY = translationY; }
    public float getScaleX() { return scaleX; }
    public void setScaleX(float scaleX) { this.scaleX = scaleX; }
    public float getScaleY() { return scaleY; }
    public void setScaleY(float scaleY) { this.scaleY = scaleY; }
    public float getPivotX() { return Float.isNaN(pivotX) ? width / 2f : pivotX; }
    public void setPivotX(float pivotX) { this.pivotX = pivotX; }
    public float getPivotY() { return Float.isNaN(pivotY) ? height / 2f : pivotY; }
    public void setPivotY(float pivotY) { this.pivotY = pivotY; }

    public int getScrollX() { return scrollX; }
    public void setScrollX(int value) { scrollTo(value, scrollY); }
    public int getScrollY() { return scrollY; }
    public void setScrollY(int value) { scrollTo(scrollX, value); }
    public void scrollBy(int x, int y) { scrollTo(scrollX + x, scrollY + y); }
    public boolean canScrollHorizontally(int direction) { return false; }
    public boolean canScrollVertically(int direction) { return false; }
    public void scrollTo(int x, int y) {
        if (scrollX != x || scrollY != y) {
            int oldX = scrollX;
            int oldY = scrollY;
            scrollX = x;
            scrollY = y;
            if (scrollChangeListener != null) {
                scrollChangeListener.onScrollChange(this, scrollX, scrollY, oldX, oldY);
            }
            invalidate();
        }
    }
    private OnScrollChangeListener scrollChangeListener;
    public void setOnScrollChangeListener(OnScrollChangeListener l) { this.scrollChangeListener = l; }

    /** Embedding entry point: paint this view hierarchy onto AWT graphics. */
    public void paint(Graphics g) {
        if (g instanceof Graphics2D g2) {
            java.awt.geom.AffineTransform base = g2.getTransform();
            if (translationX != 0 || translationY != 0) g2.translate(translationX, translationY);
            if (scaleX != 1f || scaleY != 1f) {
                g2.translate(getPivotX(), getPivotY());
                g2.scale(scaleX, scaleY);
                g2.translate(-getPivotX(), -getPivotY());
            }
            Canvas canvas = new Canvas(g2, width, height);
            onDraw(canvas);
            canvas.flushToGraphics(g2);
            g2.setTransform(base);
        }
    }

    public boolean onTouchEvent(MotionEvent event) {
        if (clickListener == null) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_UP
                && event.getX() >= 0 && event.getX() < getWidth()
                && event.getY() >= 0 && event.getY() < getHeight()) {
            performClick();
        }
        return true;
    }

    public boolean onGenericMotionEvent(MotionEvent event) {
        return false;
    }

    public boolean dispatchTouchEvent(MotionEvent event) {
        if (touchListener != null && touchListener.onTouch(this, event)) {
            return true;
        }
        return onTouchEvent(event);
    }

    public void setOnTouchListener(OnTouchListener listener) {
        this.touchListener = listener;
    }

    public void setOnKeyListener(OnKeyListener listener) {
        this.keyListener = listener;
    }

    public boolean dispatchKeyEvent(KeyEvent event) {
        if (keyListener != null && keyListener.onKey(this, event.getKeyCode(), event)) {
            return true;
        }
        return onKeyEvent(event);
    }

    public boolean onKeyEvent(KeyEvent event) {
        return false;
    }

    public boolean onInterceptTouchEvent(MotionEvent event) {
        return false;
    }

    // Host embedding hooks: the Swing/Compose host registers repaint/layout
    // callbacks so SSIV animation frames (which advance on invalidate+draw)
    // actually repaint. Without this, pending scale/anim steps never draw.
    private static volatile Runnable invalidateHook;
    private static volatile Runnable layoutHook;
    private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> invalidateListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> layoutListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void setInvalidateHook(Runnable hook) { invalidateHook = hook; }
    public static void setLayoutHook(Runnable hook) { layoutHook = hook; }

    public static void addInvalidateListener(Runnable listener) {
        if (listener != null) invalidateListeners.addIfAbsent(listener);
    }

    public static void removeInvalidateListener(Runnable listener) {
        if (listener != null) invalidateListeners.remove(listener);
    }

    public static void addLayoutListener(Runnable listener) {
        if (listener != null) layoutListeners.addIfAbsent(listener);
    }

    public static void removeLayoutListener(Runnable listener) {
        if (listener != null) layoutListeners.remove(listener);
    }

    private static void dispatchInvalidateHooks() {
        Runnable h = invalidateHook;
        if (h != null) h.run();
        for (Runnable listener : invalidateListeners) {
            listener.run();
        }
    }

    private static void dispatchLayoutHooks() {
        Runnable h = layoutHook;
        if (h != null) h.run();
        for (Runnable listener : layoutListeners) {
            listener.run();
        }
    }

    public void invalidate() {
        dispatchInvalidateHooks();
    }

    public void postInvalidate() {
        dispatchInvalidateHooks();
    }

    public boolean post(Runnable action) {
        return UI_HANDLER.post(action);
    }

    public boolean postDelayed(Runnable action, long delayMillis) {
        return UI_HANDLER.postDelayed(action, delayMillis);
    }

    public boolean removeCallbacks(Runnable action) {
        UI_HANDLER.removeCallbacks(action);
        return true;
    }

    public void requestLayout() {
        layoutRequested = true;
        View p = parentGroup;
        if (p != null) p.requestLayout();
        dispatchLayoutHooks();
    }

    public void setOnLongClickListener(OnLongClickListener listener) {
        longClickListener = listener;
    }

    public boolean performLongClick() {
        return longClickListener != null && longClickListener.onLongClick(this);
    }

    private ViewParent hostParent;

    public void setHostParent(ViewParent parent) {
        hostParent = parent;
    }

    public ViewParent getParent() {
        return parentGroup != null ? parentGroup : (hostParent != null ? hostParent : disallowParent);
    }

    private static final ViewParent disallowParent = new ViewParent() {
        @Override
        public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        }
    };

    protected void onAttachedToWindow() {
        attachedToWindow = true;
    }

    protected void onDetachedFromWindow() {
        attachedToWindow = false;
    }

    public void computeScroll() {
    }

    public android.os.Parcelable onSaveInstanceState() {
        return null;
    }

    public void onRestoreInstanceState(android.os.Parcelable state) {
    }

    public boolean performHapticFeedback(int hapticFeedbackConstants, int flags) {
        return false;
    }

    public boolean performHapticFeedback(int hapticFeedbackConstants) {
        return performHapticFeedback(hapticFeedbackConstants, 0);
    }

    public void setLayoutParams(ViewGroup.LayoutParams params) {
        layoutParams = params;
    }

    public void setLayoutParams(LayoutParams params) {
        if (params instanceof ViewGroup.LayoutParams) {
            layoutParams = (ViewGroup.LayoutParams) params;
        } else if (params != null) {
            layoutParams = new ViewGroup.LayoutParams(params.width, params.height);
        } else {
            layoutParams = null;
        }
    }

    public static final int OVER_SCROLL_ALWAYS = 0;
    public static final int OVER_SCROLL_IF_CONTENT_SCROLLS = 1;
    public static final int OVER_SCROLL_NEVER = 2;
    public static final int FOCUSABLE = 1;
    public static final int FOCUSABLE_IN_TOUCH_MODE = 0x40000;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_AUTO = 0;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_YES = 1;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_NO = 2;

    private boolean focusable;
    private boolean focusableInTouchMode;
    private boolean selected;
    private boolean pressed;
    private boolean willNotDraw;
    private boolean horizontalScrollBarEnabled = true;
    private boolean verticalScrollBarEnabled = true;
    private boolean clipChildren = true;
    private boolean clipToPadding = true;
    private int overScrollMode = OVER_SCROLL_ALWAYS;
    private boolean drawingCacheEnabled;
    private CharSequence contentDescription;
    private int layoutDirection = LAYOUT_DIRECTION_LTR;

    public void setFocusable(boolean focusable) { this.focusable = focusable; }
    public void setFocusable(int focusable) { this.focusable = focusable != 0; }
    public boolean isFocusable() { return focusable; }
    public void setFocusableInTouchMode(boolean focusableInTouchMode) { this.focusableInTouchMode = focusableInTouchMode; }
    public boolean isFocusableInTouchMode() { return focusableInTouchMode; }
    public boolean requestFocus() { return true; }
    public boolean requestFocus(int direction, Rect previouslyFocusedRect) { return true; }
    public void clearFocus() { }
    public boolean hasFocus() { return false; }
    public boolean isSelected() { return selected; }
    public void setSelected(boolean selected) { this.selected = selected; }
    public boolean isPressed() { return pressed; }
    public void setPressed(boolean pressed) { this.pressed = pressed; }
    public void setWillNotDraw(boolean willNotDraw) { this.willNotDraw = willNotDraw; }
    public void setOverScrollMode(int mode) { this.overScrollMode = mode; }
    public int getOverScrollMode() { return overScrollMode; }
    public void setHorizontalScrollBarEnabled(boolean enabled) { horizontalScrollBarEnabled = enabled; }
    public void setVerticalScrollBarEnabled(boolean enabled) { verticalScrollBarEnabled = enabled; }
    public boolean isHorizontalScrollBarEnabled() { return horizontalScrollBarEnabled; }
    public boolean isVerticalScrollBarEnabled() { return verticalScrollBarEnabled; }
    public void setClipChildren(boolean clip) { clipChildren = clip; }
    public boolean getClipChildren() { return clipChildren; }
    public void setClipToPadding(boolean clip) { clipToPadding = clip; }
    public boolean getClipToPadding() { return clipToPadding; }
    private boolean clickable = true;
    public boolean isClickable() { return clickable; }
    public void setClickable(boolean clickable) { this.clickable = clickable; }
    public boolean isHardwareAccelerated() { return true; }
    private int systemUiVisibility;
    public int getSystemUiVisibility() { return systemUiVisibility; }
    public void setSystemUiVisibility(int visibility) { this.systemUiVisibility = visibility; }
    public void setDrawingCacheEnabled(boolean enabled) { drawingCacheEnabled = enabled; }
    public void setContentDescription(CharSequence description) { contentDescription = description; }
    public CharSequence getContentDescription() { return contentDescription; }
    public void setLayoutDirection(int direction) { layoutDirection = direction; }
    public int getLayoutDirection() { return layoutDirection; }
    public void setHapticFeedbackEnabled(boolean enabled) { }
    public void setSoundEffectsEnabled(boolean enabled) { }
    public void setSaveEnabled(boolean enabled) { }
    public void setFilterTouchesWhenObscured(boolean enabled) { }
    public void setNestedScrollingEnabled(boolean enabled) { }
    public boolean isNestedScrollingEnabled() { return false; }
    public void setScrollContainer(boolean isScrollContainer) { }
    public void setScrollbarFadingEnabled(boolean fadeScrollbars) { }
    public void setVerticalFadingEdgeEnabled(boolean enabled) { }
    public void setHorizontalFadingEdgeEnabled(boolean enabled) { }
    public void setFadingEdgeLength(int length) { }
    public void setImportantForAccessibility(int mode) { }
    public void setAccessibilityDelegate(Object delegate) { }
    public void setFocusableInTouchMode(boolean inTouchMode, boolean unused) { focusableInTouchMode = inTouchMode; }
    public int getImportantForAccessibility() { return IMPORTANT_FOR_ACCESSIBILITY_AUTO; }
    public void setDuplicateParentStateEnabled(boolean enabled) { }
    public void setAddStatesFromChildren(boolean adds) { }
    public void setChildrenDrawingOrderEnabled(boolean enabled) { }
    public void setMotionEventSplittingEnabled(boolean enabled) { }
    public void setLayerType(int layerType, Object paint) { }
    public void setKeepScreenOn(boolean keepScreenOn, boolean unused) { this.keepScreenOn = keepScreenOn; }

    public ViewGroup.LayoutParams getLayoutParams() {
        return layoutParams;
    }

    // --- standard View drawing/measurement surface used by AndroidX/SSIV ---

    public void draw(android.graphics.Canvas canvas) {
        if (background != null) {
            background.setBounds(0, 0, width, height);
            background.draw(canvas);
        }
        if (scrollX != 0 || scrollY != 0) {
            int save = canvas.save();
            canvas.translate(-scrollX, -scrollY);
            onDraw(canvas);
            canvas.restoreToCount(save);
        } else {
            onDraw(canvas);
        }
    }

    public boolean getLocalVisibleRect(android.graphics.Rect outRect) {
        if (outRect == null) return false;
        outRect.set(0, 0, width, height);
        ViewGroup p = parentGroup;
        int offsetX = 0;
        int offsetY = 0;
        View cur = this;
        while (p != null) {
            offsetX += cur.mLeft - p.getScrollX();
            offsetY += cur.mTop - p.getScrollY();
            int pl = Math.max(outRect.left, -offsetX);
            int pt = Math.max(outRect.top, -offsetY);
            int pr = Math.min(outRect.right, p.getWidth() - offsetX);
            int pb = Math.min(outRect.bottom, p.getHeight() - offsetY);
            outRect.set(pl, pt, pr, pb);
            if (outRect.isEmpty()) return false;
            cur = p;
            p = p.parentGroup;
        }
        return !outRect.isEmpty();
    }

    public void getHitRect(android.graphics.Rect outRect) {
        if (outRect != null) {
            outRect.set(mLeft, mTop, mRight, mBottom);
        }
    }

    public void getDrawingRect(android.graphics.Rect outRect) {
        if (outRect != null) {
            outRect.set(scrollX, scrollY, scrollX + width, scrollY + height);
        }
    }

    public boolean getGlobalVisibleRect(android.graphics.Rect outRect) {
        return getLocalVisibleRect(outRect);
    }

    public void getLocationOnScreen(int[] outLocation) {
        getLocationInWindow(outLocation);
    }

    public void getLocationInWindow(int[] outLocation) {
        if (outLocation == null || outLocation.length < 2) return;
        int x = 0;
        int y = 0;
        View cur = this;
        while (cur != null) {
            x += cur.mLeft - cur.scrollX;
            y += cur.mTop - cur.scrollY;
            cur = cur.parentGroup;
        }
        outLocation[0] = x;
        outLocation[1] = y;
    }

    public interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }

    private java.util.List<OnAttachStateChangeListener> attachStateChangeListeners;

    public void addOnAttachStateChangeListener(OnAttachStateChangeListener listener) {
        if (listener == null) return;
        if (attachStateChangeListeners == null) attachStateChangeListeners = new java.util.ArrayList<>();
        if (!attachStateChangeListeners.contains(listener)) attachStateChangeListeners.add(listener);
    }

    public void removeOnAttachStateChangeListener(OnAttachStateChangeListener listener) {
        if (attachStateChangeListeners != null) attachStateChangeListeners.remove(listener);
    }

    public interface OnLayoutChangeListener {
        void onLayoutChange(View v, int left, int top, int right, int bottom,
                int oldLeft, int oldTop, int oldRight, int oldBottom);
    }

    private java.util.List<OnLayoutChangeListener> layoutChangeListeners;
    private boolean laidOut;
    private boolean layoutRequested;
    private boolean hasTransientState;

    public void addOnLayoutChangeListener(OnLayoutChangeListener listener) {
        if (listener == null) return;
        if (layoutChangeListeners == null) layoutChangeListeners = new java.util.ArrayList<>();
        if (!layoutChangeListeners.contains(listener)) layoutChangeListeners.add(listener);
    }

    public void removeOnLayoutChangeListener(OnLayoutChangeListener listener) {
        if (layoutChangeListeners != null) layoutChangeListeners.remove(listener);
    }

    public boolean isLaidOut() { return laidOut; }

    public boolean isLayoutRequested() { return layoutRequested; }

    public ViewPropertyAnimator animate() {
        return new ViewPropertyAnimator(this);
    }

    public void forceLayout() { layoutRequested = true; }

    public void offsetLeftAndRight(int offset) {
        mLeft += offset;
        mRight += offset;
    }

    public void offsetTopAndBottom(int offset) {
        mTop += offset;
        mBottom += offset;
    }

    public void setLeft(int left) {
        int w = mRight - mLeft;
        mLeft = left;
        mRight = left + w;
    }

    public void setTop(int top) {
        int h = mBottom - mTop;
        mTop = top;
        mBottom = top + h;
    }

    public void setRight(int right) { mRight = right; }

    public void setBottom(int bottom) { mBottom = bottom; }

    public void setMinimumWidth(int minWidth, boolean unused) { minWidthPx = minWidth; }

    public final int[] getDrawableState() { return new int[0]; }

    public void setPressed(boolean pressed, boolean unused) { this.pressed = pressed; }

    public void setActivated(boolean activated) { }

    public boolean isActivated() { return false; }

    public boolean isEnabled() { return enabled; }

    private boolean enabled = true;

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public void setRotation(float rotation) { }

    public float getRotation() { return 0f; }

    public void setRotationX(float rotationX) { }

    public void setRotationY(float rotationY) { }

    public void setCameraDistance(float distance) { }

    public void setTranslationZ(float z) { }

    public void setElevation(float elevation) { }

    public float getElevation() { return 0f; }

    public void setOutlineProvider(Object provider) { }

    public void setClipToOutline(boolean clip) { }

    private android.content.res.ColorStateList backgroundTintList;
    public void setBackgroundTintList(android.content.res.ColorStateList tint) { this.backgroundTintList = tint; }
    public android.content.res.ColorStateList getBackgroundTintList() { return backgroundTintList; }
    public void setBackgroundTintList(Object tint) { }

    public void setBackgroundTintMode(Object mode) { }

    public void setForeground(android.graphics.drawable.Drawable foreground) { }

    public android.graphics.drawable.Drawable getForeground() { return null; }

    public void measureWithSpec(int widthMeasureSpec, int heightMeasureSpec) {
        measure(widthMeasureSpec, heightMeasureSpec);
    }

    private final ViewTreeObserver viewTreeObserver = new ViewTreeObserver();
    public ViewTreeObserver getViewTreeObserver() { return viewTreeObserver; }

    public WindowInsets getRootWindowInsets() { return new WindowInsets(); }

    public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcher() {
        return new android.window.OnBackInvokedDispatcher() {
            @Override public void registerOnBackInvokedCallback(int priority, android.window.OnBackInvokedCallback callback) { }
            @Override public void unregisterOnBackInvokedCallback(android.window.OnBackInvokedCallback callback) { }
        };
    }

    public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) { }

    public boolean performAccessibilityAction(int action, android.os.Bundle arguments) { return false; }

    public ActionMode startActionMode(ActionMode.Callback callback) { return null; }
    public ActionMode startActionMode(ActionMode.Callback callback, int type) { return null; }
    public boolean requestFocusFromTouch() { return requestFocus(); }
    public android.os.IBinder getWindowToken() { return null; }
}
