package androidx.viewpager.widget;

import android.content.Context;
import android.database.DataSetObserver;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Scroller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Desktop shim for Tachiyomi's DirectionalViewPager fork (a ViewPager v1
 * copy with vertical support). Simplified but behaviour-faithful where
 * Chimahon's Pager/PagerViewer depend on it: populate window, current-item
 * callbacks, scroll/fling settling, and the exact private field names
 * Chimahon's Pager.kt reflects into (mScroller, mTouchSlop,
 * mMinimumVelocity, mFlingDistance — declared HERE, mirroring the fork).
 */
public class DirectionalViewPager extends ViewGroup {
    public static final int SCROLL_STATE_IDLE = 0;
    public static final int SCROLL_STATE_DRAGGING = 1;
    public static final int SCROLL_STATE_SETTLING = 2;

    public interface OnAdapterChangeListener {
        void onAdapterChanged(PagerAdapter oldAdapter, PagerAdapter newAdapter);
    }

    public static class LayoutParams extends ViewGroup.LayoutParams {
        public float widthFactor = 1f;

        public LayoutParams() {
            super(WRAP_CONTENT, WRAP_CONTENT);
        }

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }
    }

    static class ItemInfo {
        Object object;
        int position;
        boolean scrolling;
        float widthFactor = 1f;
        float offset;
    }

    static class PagerObserver extends DataSetObserver {
        @Override public void onChanged() {
            // wired via outer instance below (set in setAdapter)
        }
    }

    PagerAdapter mAdapter;
    int mCurItem;
    private final boolean mIsHorizontal;
    private Scroller mScroller;
    private int mTouchSlop;
    private int mMinimumVelocity;
    private int mFlingDistance;
    private int mOffscreenPageLimit = 1;
    private int mPageMargin;
    private final List<ItemInfo> mItems = new ArrayList<>();
    private final List<ViewPager.OnPageChangeListener> mOnPageChangeListeners = new ArrayList<>();
    private final List<OnAdapterChangeListener> mOnAdapterChangeListeners = new ArrayList<>();
    private ViewPager.OnPageChangeListener mInternalListener;
    private int mScrollState = SCROLL_STATE_IDLE;
    private boolean mIsBeingDragged;
    private boolean mIsUnableToDrag;
    private float mLastMotionX;
    private float mLastMotionY;
    private VelocityTracker mVelocityTracker;
    private boolean mPopulatePending;
    private boolean mFakeDragging;
    private Drawable mPageMarginDrawable;
    private final Runnable mScrollTick = this::computeScroll;

    private final DataSetObserver mObserver = new DataSetObserver() {
        @Override public void onChanged() {
            dataSetChanged();
        }
    };

    public DirectionalViewPager(Context context) {
        this(context, true);
    }

    public DirectionalViewPager(Context context, boolean isHorizontal) {
        super(context);
        mIsHorizontal = isHorizontal;
        initViewPager();
    }

    public DirectionalViewPager(Context context, AttributeSet attrs) {
        super(context, attrs);
        mIsHorizontal = true;
        initViewPager();
    }

    void initViewPager() {
        mScroller = new Scroller(getContext());
        ViewConfiguration vc = ViewConfiguration.get(getContext());
        mTouchSlop = vc.getScaledTouchSlop();
        mMinimumVelocity = vc.getScaledMinimumFlingVelocity();
        mFlingDistance = vc.getScaledFlingDistance();
        setWillNotDraw(false);
    }

    public boolean isHorizontal() { return mIsHorizontal; }

    // --- adapter / current item ---

    public void setAdapter(PagerAdapter adapter) {
        if (mAdapter != null) {
            mAdapter.unregisterDataSetObserver(mObserver);
            destroyAllItems();
        }
        PagerAdapter old = mAdapter;
        mAdapter = adapter;
        mCurItem = 0;
        if (adapter != null) {
            adapter.registerDataSetObserver(mObserver);
        }
        for (OnAdapterChangeListener l : mOnAdapterChangeListeners) l.onAdapterChanged(old, adapter);
        populate();
    }

    public PagerAdapter getAdapter() { return mAdapter; }

    public void addOnAdapterChangeListener(OnAdapterChangeListener listener) {
        if (listener != null) mOnAdapterChangeListeners.add(listener);
    }

    public void removeOnAdapterChangeListener(OnAdapterChangeListener listener) {
        mOnAdapterChangeListeners.remove(listener);
    }

    public void setCurrentItem(int item) {
        setCurrentItemInternal(item, !mIsBeingDragged, false, 0);
    }

    public void setCurrentItem(int item, boolean smoothScroll) {
        setCurrentItemInternal(item, !mIsBeingDragged, smoothScroll, 0);
    }

    public int getCurrentItem() { return mCurItem; }

    void setCurrentItemInternal(int item, boolean always, boolean smoothScroll) {
        setCurrentItemInternal(item, always, smoothScroll, 0);
    }

    void setCurrentItemInternal(int item, boolean always, boolean smoothScroll, int velocity) {
        if (mAdapter == null || mAdapter.getCount() <= 0) {
            setScrollState(SCROLL_STATE_IDLE);
            return;
        }
        int clamped = Math.max(0, Math.min(item, mAdapter.getCount() - 1));
        int pageSize = pageSize();
        if (!always && mCurItem == clamped && mItems.size() != 0) return;
        boolean changed = mCurItem != clamped;
        mCurItem = clamped;
        populate(clamped);
        if (smoothScroll && pageSize > 0) {
            int tx = mIsHorizontal ? clamped * pageSize : 0;
            int ty = mIsHorizontal ? 0 : clamped * pageSize;
            smoothScrollTo(tx, ty, velocity);
            if (changed) dispatchOnPageSelected(clamped);
        } else {
            removeCallbacks(mScrollTick);
            if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
            if (mIsHorizontal) scrollTo(clamped * pageSize, 0);
            else scrollTo(0, clamped * pageSize);
            dispatchOnPageSelected(clamped);
            dispatchOnPageScrolled();
            setScrollState(SCROLL_STATE_IDLE);
        }
    }

    public void setOnPageChangeListener(ViewPager.OnPageChangeListener listener) {
        mOnPageChangeListeners.clear();
        if (listener != null) mOnPageChangeListeners.add(listener);
    }

    public void addOnPageChangeListener(ViewPager.OnPageChangeListener listener) {
        if (listener != null && !mOnPageChangeListeners.contains(listener)) mOnPageChangeListeners.add(listener);
    }

    public void removeOnPageChangeListener(ViewPager.OnPageChangeListener listener) {
        mOnPageChangeListeners.remove(listener);
    }

    public void clearOnPageChangeListeners() {
        mOnPageChangeListeners.clear();
    }

    ViewPager.OnPageChangeListener setInternalPageChangeListener(ViewPager.OnPageChangeListener l) {
        ViewPager.OnPageChangeListener old = mInternalListener;
        mInternalListener = l;
        return old;
    }

    public int getOffscreenPageLimit() { return mOffscreenPageLimit; }

    public void setOffscreenPageLimit(int limit) {
        if (limit < 1) limit = 1;
        if (limit != mOffscreenPageLimit) {
            mOffscreenPageLimit = limit;
            populate();
        }
    }

    public void setPageMargin(int marginPixels) { mPageMargin = marginPixels; }
    public int getPageMargin() { return mPageMargin; }
    public void setPageMarginDrawable(Drawable d) { mPageMarginDrawable = d; }
    public void setPageMarginDrawable(int resId) { mPageMarginDrawable = null; }
    protected boolean verifyDrawable(Drawable who) { return false; }
    protected void drawableStateChanged() { }

    public void setPageTransformer(boolean reverseDrawingOrder, ViewPager.PageTransformer transformer) {
    }

    public void setPageTransformer(boolean reverseDrawingOrder, ViewPager.PageTransformer transformer, int pageDrawingOrder) {
    }

    protected int getChildDrawingOrder(int childCount, int drawingPosition) {
        return drawingPosition;
    }

    float distanceInfluenceForSnapDuration(float f) {
        f -= 0.5f;
        f *= 0.3f;
        return Math.abs(f) < 0.4f ? 0.93f * f + 0.07f : f;
    }

    void smoothScrollTo(int x, int y) {
        smoothScrollTo(x, y, 0);
    }

    void smoothScrollTo(int x, int y, int velocity) {
        int pageSize = Math.max(1, pageSize());
        int sx = getScrollX(), sy = getScrollY();
        int dx = x - sx, dy = y - sy;
        if (dx == 0 && dy == 0) {
            removeCallbacks(mScrollTick);
            if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
            setScrollState(SCROLL_STATE_IDLE);
            return;
        }
        int delta = Math.abs(mIsHorizontal ? dx : dy);
        int duration = Math.min(350, Math.max(150, (int) (200f * (1f + (float) delta / pageSize))));
        mScroller.startScroll(sx, sy, dx, dy, duration);
        setScrollState(SCROLL_STATE_SETTLING);
        removeCallbacks(mScrollTick);
        postDelayed(mScrollTick, 16);
        invalidate();
    }

    // --- populate / items ---

    ItemInfo addNewItem(int position, int index) {
        ItemInfo ii = new ItemInfo();
        ii.position = position;
        Object obj = mAdapter.instantiateItem(this, position);
        ii.object = obj;
        ii.widthFactor = mAdapter.getPageWidth(position);
        if (index < 0 || index >= mItems.size()) mItems.add(ii);
        else mItems.add(index, ii);
        return ii;
    }

    void dataSetChanged() {
        int count = mAdapter == null ? 0 : mAdapter.getCount();
        mCurItem = Math.max(0, Math.min(mCurItem, Math.max(0, count - 1)));
        // Re-evaluate positions (simplified POSITION_NONE handling).
        for (int i = mItems.size() - 1; i >= 0; i--) {
            ItemInfo ii = mItems.get(i);
            int pos = mAdapter.getItemPosition(ii.object);
            if (pos == PagerAdapter.POSITION_NONE) {
                mAdapter.destroyItem(this, ii.position, ii.object);
                removeView((View) ii.object);
                mItems.remove(i);
            } else if (pos != ii.position) {
                ii.position = pos;
            }
        }
        Collections.sort(mItems, Comparator.comparingInt(a -> a.position));
        populate();
    }

    void populate() {
        populate(mCurItem);
    }

    void populate(int newCurrentItem) {
        if (mAdapter == null) return;
        if (mPopulatePending) return;
        mPopulatePending = true;
        int count = mAdapter.getCount();
        if (count <= 0) {
            mPopulatePending = false;
            return;
        }
        mCurItem = Math.max(0, Math.min(newCurrentItem, count - 1));
        int start = Math.max(0, mCurItem - mOffscreenPageLimit);
        int end = Math.min(count - 1, mCurItem + mOffscreenPageLimit);
        // Destroy outside window.
        for (int i = mItems.size() - 1; i >= 0; i--) {
            ItemInfo ii = mItems.get(i);
            if (ii.position < start || ii.position > end) {
                mAdapter.destroyItem(this, ii.position, ii.object);
                removeView((View) ii.object);
                mItems.remove(i);
            }
        }
        // Instantiate missing in window.
        for (int pos = start; pos <= end; pos++) {
            if (infoForPosition(pos) == null) {
                int index = 0;
                while (index < mItems.size() && mItems.get(index).position < pos) index++;
                addNewItem(pos, index);
            }
        }
        Collections.sort(mItems, Comparator.comparingInt(a -> a.position));
        layoutChildren();
        mPopulatePending = false;
    }

    void destroyAllItems() {
        for (int i = mItems.size() - 1; i >= 0; i--) {
            ItemInfo ii = mItems.remove(i);
            mAdapter.destroyItem(this, ii.position, ii.object);
            removeView((View) ii.object);
        }
    }

    ItemInfo infoForChild(View child) {
        for (ItemInfo ii : mItems) if (ii.object == child) return ii;
        return null;
    }

    ItemInfo infoForAnyChild(View child) {
        return infoForChild(child);
    }

    ItemInfo infoForPosition(int position) {
        for (ItemInfo ii : mItems) if (ii.position == position) return ii;
        return null;
    }

    // --- layout / measure ---

    private int pageSize() {
        return mIsHorizontal ? getWidth() : getHeight();
    }

    private void layoutChildren() {
        int w = getWidth();
        int h = getHeight();
        int ps = pageSize();
        if (ps <= 0 || w <= 0 || h <= 0) return;
        int wSpec = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        int hSpec = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (ItemInfo ii : mItems) {
            View v = (View) ii.object;
            if (v.getMeasuredWidth() != w || v.getMeasuredHeight() != h || v.isLayoutRequested()) {
                v.measure(wSpec, hSpec);
            }
            if (mIsHorizontal) v.layout(ii.position * ps, 0, (ii.position + 1) * ps, h);
            else v.layout(0, ii.position * ps, w, (ii.position + 1) * ps);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        for (ItemInfo ii : mItems) {
            View v = (View) ii.object;
            if (v.getMeasuredWidth() != w || v.getMeasuredHeight() != h || v.isLayoutRequested()) {
                v.measure(widthMeasureSpec, heightMeasureSpec);
            }
        }
        // Real ViewPager measures as a normal view; without this its measured
        // size stays 0 and a wrapping parent lays the pager out at 0x0.
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw || h != oldh) {
            removeCallbacks(mScrollTick);
            if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
            int target = mCurItem * pageSize();
            scrollTo(mIsHorizontal ? target : 0, mIsHorizontal ? 0 : target);
            populate();
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        layoutChildren();
    }

    @Override
    public void computeScroll() {
        if (mScroller == null) return;
        if (!mScroller.isFinished() && mScroller.computeScrollOffset()) {
            int oldX = getScrollX(), oldY = getScrollY();
            int newX = mScroller.getCurrX(), newY = mScroller.getCurrY();
            if (oldX != newX || oldY != newY) {
                scrollTo(newX, newY);
                dispatchOnPageScrolled();
            }
            if ((getScrollX() == mScroller.getFinalX() && getScrollY() == mScroller.getFinalY())
                    || mScroller.isFinished()) {
                removeCallbacks(mScrollTick);
                mScroller.abortAnimation();
                finishScroll();
            } else {
                removeCallbacks(mScrollTick);
                postDelayed(mScrollTick, 16);
                invalidate();
            }
        } else if (!mScroller.isFinished()) {
            removeCallbacks(mScrollTick);
            mScroller.abortAnimation();
            finishScroll();
        }
    }

    private void finishScroll() {
        if (mScrollState == SCROLL_STATE_SETTLING) {
            populate();
            setScrollState(SCROLL_STATE_IDLE);
        }
    }

    protected void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
    }

    private void dispatchOnPageScrolled() {
        if (mAdapter == null || mAdapter.getCount() == 0) return;
        int ps = pageSize();
        if (ps <= 0) return;
        int scroll = mIsHorizontal ? getScrollX() : getScrollY();
        int position = scroll / ps;
        float frac = (scroll % ps) / (float) ps;
        if (frac < 0) { position--; frac += 1f; }
        int px = scroll - position * ps;
        onPageScrolled(position, frac, px);
        for (ViewPager.OnPageChangeListener l : new ArrayList<>(mOnPageChangeListeners)) l.onPageScrolled(position, frac, px);
        if (mInternalListener != null) mInternalListener.onPageScrolled(position, frac, px);
    }

    private void dispatchOnPageSelected(int position) {
        for (ViewPager.OnPageChangeListener l : new ArrayList<>(mOnPageChangeListeners)) l.onPageSelected(position);
        if (mInternalListener != null) mInternalListener.onPageSelected(position);
    }

    void setScrollState(int state) {
        if (mScrollState == state) return;
        mScrollState = state;
        for (ViewPager.OnPageChangeListener l : new ArrayList<>(mOnPageChangeListeners)) l.onPageScrollStateChanged(state);
        if (mInternalListener != null) mInternalListener.onPageScrollStateChanged(state);
    }

    // --- touch ---

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (mIsBeingDragged || mFakeDragging || mAdapter == null || mAdapter.getCount() <= 1) return mIsBeingDragged;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mLastMotionX = ev.getX();
                mLastMotionY = ev.getY();
                mIsUnableToDrag = false;
                if (mScrollState == SCROLL_STATE_SETTLING && mScroller != null && !mScroller.isFinished()) {
                    removeCallbacks(mScrollTick);
                    mScroller.abortAnimation();
                    setScrollState(SCROLL_STATE_IDLE);
                }
                mIsBeingDragged = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                float xDiff = Math.abs(ev.getX() - mLastMotionX);
                float yDiff = Math.abs(ev.getY() - mLastMotionY);
                float diff = mIsHorizontal ? xDiff : yDiff;
                float crossDiff = mIsHorizontal ? yDiff : xDiff;
                if (diff > mTouchSlop && diff > crossDiff) {
                    // Zoomed page (SSIV scale > min) keeps the gesture for panning;
                    // shim simplification: page change still available via
                    // buttons/wheel/keys (production fork is edge-aware).
                    if (childIsZoomed(hitChild(ev.getX(), ev.getY()))) return false;
                    mIsBeingDragged = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    setScrollState(SCROLL_STATE_DRAGGING);
                    mLastMotionX = ev.getX();
                    mLastMotionY = ev.getY();
                    if (mVelocityTracker == null) mVelocityTracker = VelocityTracker.obtain();
                    else mVelocityTracker.clear();
                    mVelocityTracker.addMovement(ev);
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                mIsBeingDragged = false;
                mIsUnableToDrag = false;
                break;
        }
        return mIsBeingDragged;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (mFakeDragging) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (mIsBeingDragged) mIsBeingDragged = false;
                mLastMotionX = ev.getX();
                mLastMotionY = ev.getY();
                if (mVelocityTracker == null) mVelocityTracker = VelocityTracker.obtain();
                else mVelocityTracker.clear();
                mVelocityTracker.addMovement(ev);
                if (mScroller != null && !mScroller.isFinished()) {
                    removeCallbacks(mScrollTick);
                    mScroller.abortAnimation();
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!mIsBeingDragged) {
                    float xDiff = Math.abs(ev.getX() - mLastMotionX);
                    float yDiff = Math.abs(ev.getY() - mLastMotionY);
                    float diff = mIsHorizontal ? xDiff : yDiff;
                    float crossDiff = mIsHorizontal ? yDiff : xDiff;
                    if (diff > mTouchSlop && diff > crossDiff) {
                        mIsBeingDragged = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        setScrollState(SCROLL_STATE_DRAGGING);
                        mLastMotionX = ev.getX();
                        mLastMotionY = ev.getY();
                    }
                }
                if (mIsBeingDragged) {
                    float x = ev.getX(), y = ev.getY();
                    int scrollX = getScrollX(), scrollY = getScrollY();
                    int deltaX = (int) (mLastMotionX - x);
                    int deltaY = (int) (mLastMotionY - y);
                    mLastMotionX = x;
                    mLastMotionY = y;
                    if (mIsHorizontal) scrollTo(clampScrollX(scrollX + deltaX), 0);
                    else scrollTo(0, clampScrollY(scrollY + deltaY));
                    if (mVelocityTracker != null) mVelocityTracker.addMovement(ev);
                    dispatchOnPageScrolled();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = mIsBeingDragged;
                mIsBeingDragged = false;
                float vel = 0f;
                if (mVelocityTracker != null) {
                    mVelocityTracker.addMovement(ev);
                    mVelocityTracker.computeCurrentVelocity(1000);
                    vel = mIsHorizontal ? mVelocityTracker.getXVelocity() : mVelocityTracker.getYVelocity();
                    mVelocityTracker = null;
                }
                int curScroll = mIsHorizontal ? getScrollX() : getScrollY();
                if (wasDragging || curScroll != mCurItem * pageSize()) {
                    int target = determineTargetPage(getScrollX(), getScrollY(), wasDragging ? vel : 0f);
                    setCurrentItemInternal(target, true, true, (int) vel);
                } else {
                    setScrollState(SCROLL_STATE_IDLE);
                }
                return true;
            }
        }
        return false;
    }

    private int clampScrollX(int x) {
        int max = mAdapter == null ? 0 : Math.max(0, (mAdapter.getCount() - 1) * pageSize());
        return Math.max(0, Math.min(x, max));
    }

    private int clampScrollY(int y) {
        return clampScrollX(y);
    }

    private int determineTargetPage(int scrollX, int scrollY, float velocity) {
        int ps = pageSize();
        if (ps <= 0 || mAdapter == null || mAdapter.getCount() == 0) return 0;
        int scroll = mIsHorizontal ? scrollX : scrollY;
        int offset = scroll / ps;
        float frac = (scroll % ps) / (float) ps;
        if (frac < 0) { offset--; frac += 1f; }
        int target;
        if (Math.abs(velocity) > mMinimumVelocity) {
            // velocity<0 (finger moving left/up) = fling to next page.
            target = velocity < 0 ? offset + 1 : offset;
            if (frac == 0f) target = offset;
        } else {
            target = frac < 0.5f ? offset : offset + 1;
        }
        return Math.max(0, Math.min(mAdapter.getCount() - 1, target));
    }

    // --- fake drag (API parity) ---

    public boolean beginFakeDrag() {
        mFakeDragging = true;
        return true;
    }

    public void endFakeDrag() {
        mFakeDragging = false;
    }

    public void fakeDragBy(float xIncrement) {
        if (mIsHorizontal) scrollTo(clampScrollX(getScrollX() + Math.round(-xIncrement)), getScrollY());
        else scrollTo(getScrollX(), clampScrollX(getScrollY() + Math.round(-xIncrement)));
        dispatchOnPageScrolled();
    }

    public boolean isFakeDragging() { return mFakeDragging; }

    public boolean canScrollHorizontally(int direction) {
        if (!mIsHorizontal || mAdapter == null) return false;
        int ps = pageSize();
        int max = Math.max(0, (mAdapter.getCount() - 1) * ps);
        return direction < 0 ? getScrollX() > 0 : getScrollX() < max;
    }

    public boolean canScrollVertically(int direction) {
        if (mIsHorizontal || mAdapter == null) return false;
        int ps = pageSize();
        int max = Math.max(0, (mAdapter.getCount() - 1) * ps);
        return direction < 0 ? getScrollY() > 0 : getScrollY() < max;
    }

    protected boolean canScroll(View v, boolean checkV, int dx, int dy, int x, int y) {
        return false;
    }

    public boolean dispatchKeyEvent(KeyEvent event) {
        return executeKeyEvent(event);
    }

    public boolean executeKeyEvent(KeyEvent event) {
        return false;
    }

    public boolean arrowScroll(int direction) {
        return false;
    }

    boolean pageLeft() { return false; }
    boolean pageRight() { return false; }

    public void addFocusables(java.util.ArrayList<View> views, int direction, int focusableMode) {
    }

    public void addTouchables(java.util.ArrayList<View> views) {
    }

    protected boolean onRequestFocusInDescendants(int direction, android.graphics.Rect previouslyFocusedRect) {
        return false;
    }

    @Override
    public Parcelable onSaveInstanceState() {
        return null;
    }

    @Override
    public void onRestoreInstanceState(Parcelable state) {
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        super.addView(child, index, params);
    }

    @Override
    public void removeView(View view) {
        super.removeView(view);
    }

    @Override
    protected void onAttachedToWindow() {
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(mScrollTick);
        if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    public void paint(java.awt.Graphics g) {
        if (g instanceof java.awt.Graphics2D g2) {
            java.awt.geom.AffineTransform base = g2.getTransform();
            g2.translate(-getScrollX(), -getScrollY());
            super.paint(g2);
            g2.setTransform(base);
        } else {
            super.paint(g);
        }
    }
}
