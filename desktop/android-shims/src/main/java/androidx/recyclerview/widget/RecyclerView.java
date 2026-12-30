package androidx.recyclerview.widget;

import android.content.Context;
import android.database.DataSetObserver;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Scroller;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Desktop shim for androidx.recyclerview.widget.RecyclerView (vertical
 * LinearLayoutManager surface Chimahon's webtoon reader uses).
 * Simplified but behaviour-faithful where WebtoonViewer/WebtoonRecyclerView/
 * WebtoonLayoutManager depend on it: adapter window attach/detach, scroll
 * listeners/state, fling settle, smooth scroll to position.
 */
public class RecyclerView extends ViewGroup {
    public static final int NO_POSITION = -1;
    public static final int SCROLL_STATE_IDLE = 0;
    public static final int SCROLL_STATE_DRAGGING = 1;
    public static final int SCROLL_STATE_SETTLING = 2;

    public static class LayoutParams extends ViewGroup.LayoutParams {
        public int mViewPosition = NO_POSITION;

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

    public abstract static class ViewHolder {
        public final View itemView;
        int mPosition = NO_POSITION;
        int mBindingPosition = NO_POSITION;
        boolean mRecycled;

        public ViewHolder(View itemView) {
            this.itemView = itemView;
        }

        public final int getAbsoluteAdapterPosition() {
            return mBindingPosition;
        }

        public final int getBindingAdapterPosition() {
            return mBindingPosition;
        }

        public final int getAdapterPosition() {
            return mBindingPosition;
        }

        public final int getLayoutPosition() {
            return mPosition;
        }
    }

    public abstract static class Adapter<VH extends ViewHolder> {
        private final List<DataSetObserver> observers = new ArrayList<>();

        public abstract VH onCreateViewHolder(ViewGroup parent, int viewType);

        public abstract void onBindViewHolder(VH holder, int position);

        public abstract int getItemCount();

        public int getItemViewType(int position) { return 0; }

        public void onAttachedToRecyclerView(RecyclerView recyclerView) { }
        public void onDetachedFromRecyclerView(RecyclerView recyclerView) { }
        private boolean mHasStableIds;
        public long getItemId(int position) { return NO_POSITION; }
        public boolean hasStableIds() { return mHasStableIds; }
        public void setHasStableIds(boolean hasStableIds) { mHasStableIds = hasStableIds; }
        public void onViewRecycled(VH holder) { }
        public void onViewAttachedToWindow(VH holder) { }
        public void onViewDetachedFromWindow(VH holder) { }

        public final void registerAdapterDataObserver(DataSetObserver observer) {
            if (observer != null && !observers.contains(observer)) observers.add(observer);
        }

        public final void unregisterAdapterDataObserver(DataSetObserver observer) {
            observers.remove(observer);
        }

        public final void notifyDataSetChanged() {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemInserted(int position) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemRemoved(int position) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemChanged(int position) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemRangeInserted(int positionStart, int itemCount) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemRangeRemoved(int positionStart, int itemCount) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemRangeChanged(int positionStart, int itemCount) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemRangeChanged(int positionStart, int itemCount, Object payload) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }

        public final void notifyItemMoved(int fromPosition, int toPosition) {
            for (DataSetObserver o : new ArrayList<>(observers)) o.onChanged();
        }
    }

    public abstract static class OnScrollListener {
        public void onScrollStateChanged(RecyclerView recyclerView, int newState) { }
        public void onScrolled(RecyclerView recyclerView, int dx, int dy) { }
    }

    public static abstract class ItemAnimator {
        public boolean canAnimate() { return false; }
    }

    public static abstract class ItemDecoration {
        public void onDraw(android.graphics.Canvas c, RecyclerView parent, State state) { }
        public void onDrawOver(android.graphics.Canvas c, RecyclerView parent, State state) { }
        public void getItemOffsets(android.graphics.Rect outRect, View view, RecyclerView parent, State state) {
            outRect.set(0, 0, 0, 0);
        }
    }

    public interface OnChildAttachStateChangeListener {
        void onChildViewAttachedToWindow(View view);
        void onChildViewDetachedFromWindow(View view);
    }

    public interface OnItemTouchListener {
        boolean onInterceptTouchEvent(RecyclerView rv, MotionEvent e);
        void onTouchEvent(RecyclerView rv, MotionEvent e);
        void onRequestDisallowInterceptTouchEvent(boolean disallowIntercept);
    }

    public interface OnFlingListener {
        boolean onFling(int velocityX, int velocityY);
    }

    public static class State {
        private int mItemCount;
        private boolean mPreLayout;

        public int getItemCount() { return mItemCount; }
        public boolean isPreLayout() { return mPreLayout; }
        public boolean hasTargetScrollPosition() { return false; }
        public int getTargetScrollPosition() { return NO_POSITION; }

        void setItemCount(int count) { mItemCount = count; }
    }

    public class Recycler {
        ViewHolder getViewForPosition(int position) {
            return obtainViewHolder(position);
        }

        void recycleViewHolder(ViewHolder holder) {
            recycleHolder(holder);
        }
    }

    public abstract static class LayoutManager {
        RecyclerView mRecyclerView;

        public void onAttachedToWindow(RecyclerView recyclerView) { }
        public void onDetachedFromWindow(RecyclerView recyclerView, Recycler recycler) { }

        public abstract void onLayoutChildren(Recycler recycler, State state);

        public LayoutParams generateDefaultLayoutParams() {
            return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        }

        public LayoutParams generateLayoutParams(ViewGroup.LayoutParams lp) {
            if (lp instanceof LayoutParams) return new LayoutParams((LayoutParams) lp);
            if (lp != null) return new LayoutParams(lp);
            return generateDefaultLayoutParams();
        }

        public int getChildCount() {
            return mRecyclerView == null ? 0 : mRecyclerView.getChildCount();
        }

        public View getChildAt(int index) {
            return mRecyclerView.getChildAt(index);
        }

        public int getItemCount() {
            return mRecyclerView == null || mRecyclerView.mAdapter == null ? 0 : mRecyclerView.mAdapter.getItemCount();
        }

        public int getPosition(View view) {
            return mRecyclerView == null ? NO_POSITION : mRecyclerView.getPositionOfChild(view);
        }

        public boolean canScrollHorizontally() { return false; }
        public boolean canScrollVertically() { return false; }

        public int scrollVerticallyBy(int dy, Recycler recycler, State state) { return 0; }
        public int scrollHorizontallyBy(int dx, Recycler recycler, State state) { return 0; }

        public void scrollToPosition(int position) { }
        public void scrollToPositionWithOffset(int position, int offset) { scrollToPosition(position); }
        public void smoothScrollToPosition(RecyclerView recyclerView, State state, int position) { }
        public boolean isSmoothScrollEnabled() { return true; }

        public final void requestLayout() {
            if (mRecyclerView != null) mRecyclerView.requestLayout();
        }

        protected int getExtraLayoutSpace(State state) { return 0; }

        public void setItemPrefetchEnabled(boolean enabled) { }
        public boolean isItemPrefetchEnabled() { return true; }

        public View findViewByPosition(int position) {
            if (mRecyclerView == null) return null;
            for (int i = 0; i < mRecyclerView.getChildCount(); i++) {
                View child = mRecyclerView.getChildAt(i);
                if (mRecyclerView.getPositionOfChild(child) == position) return child;
            }
            return null;
        }

        public boolean supportsPredictiveItemAnimations() { return false; }
    }

    private Adapter mAdapter;
    private int mItemViewCacheSize = 2;
    private boolean mHasFixedSize;
    private boolean mItemPrefetchEnabled = true;
    private LayoutManager mLayoutManager;
    private ItemAnimator mItemAnimator;
    private OnFlingListener mOnFlingListener;
    private final List<OnScrollListener> mOnScrollListeners = new ArrayList<>();
    private final List<ViewHolder> mAttached = new ArrayList<>();
    private final Map<Integer, List<ViewHolder>> mPool = new HashMap<>();
    private final Recycler mRecycler = new Recycler();
    private final State mState = new State();
    private int mScrollState = SCROLL_STATE_IDLE;
    private Scroller mScroller;
    private int mLastFlingX;
    private int mLastFlingY;
    private VelocityTracker mVelocityTracker;
    private boolean mIsBeingDragged;
    private float mLastTouchX;
    private float mLastTouchY;
    private int mTouchSlop;
    private final Runnable mFlingTick = this::flingTick;

    private final DataSetObserver mDataObserver = new DataSetObserver() {
        @Override public void onChanged() {
            onAdapterDataChanged();
        }
    };

    public RecyclerView(Context context) {
        super(context);
        init(context);
    }

    public RecyclerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public RecyclerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    /** Host relayout entry point (SSIV requestLayout after image ready). */
    public void invalidateLayoutCache() {
        if (mLayoutManager instanceof LinearLayoutManager llm) llm.invalidateHeightCache();
    }

    private void onAdapterDataChanged() {
        if (mLayoutManager instanceof LinearLayoutManager llm) llm.invalidateHeightCache();
        requestLayout();
    }

    // --- adapter / layout manager ---

    public void setAdapter(Adapter adapter) {
        if (mAdapter != null) {
            mAdapter.unregisterAdapterDataObserver(mDataObserver);
            clearAttachedHolders();
        }
        mAdapter = adapter;
        if (adapter != null) {
            adapter.registerAdapterDataObserver(mDataObserver);
            adapter.onAttachedToRecyclerView(this);
        }
        mState.setItemCount(adapter == null ? 0 : adapter.getItemCount());
        requestLayout();
    }

    public Adapter getAdapter() { return mAdapter; }

    public void setLayoutManager(LayoutManager layout) {
        if (mLayoutManager != null) mLayoutManager.onDetachedFromWindow(this, mRecycler);
        clearAttachedHolders();
        mLayoutManager = layout;
        if (layout != null) {
            layout.mRecyclerView = this;
            layout.onAttachedToWindow(this);
        }
        requestLayout();
    }

    public LayoutManager getLayoutManager() { return mLayoutManager; }

    public void setItemAnimator(ItemAnimator animator) { mItemAnimator = animator; }
    public ItemAnimator getItemAnimator() { return mItemAnimator; }

    public void setOnFlingListener(OnFlingListener listener) { mOnFlingListener = listener; }
    public OnFlingListener getOnFlingListener() { return mOnFlingListener; }

    public void addOnScrollListener(OnScrollListener listener) {
        if (listener != null) mOnScrollListeners.add(listener);
    }

    public void removeOnScrollListener(OnScrollListener listener) {
        mOnScrollListeners.remove(listener);
    }

    public void clearOnScrollListeners() {
        mOnScrollListeners.clear();
    }

    // --- holder pool / attach (used by LayoutManager) ---

    ViewHolder obtainViewHolder(int position) {
        int viewType = mAdapter.getItemViewType(position);
        List<ViewHolder> pool = mPool.get(viewType);
        ViewHolder holder;
        if (pool != null && !pool.isEmpty()) {
            holder = pool.remove(pool.size() - 1);
        } else {
            holder = mAdapter.onCreateViewHolder(this, viewType);
        }
        holder.mPosition = position;
        holder.mBindingPosition = position;
        holder.mRecycled = false;
        mAdapter.onBindViewHolder(holder, position);
        return holder;
    }

    void recycleHolder(ViewHolder holder) {
        int viewType = mAdapter != null ? mAdapter.getItemViewType(holder.mBindingPosition) : 0;
        holder.mRecycled = true;
        mAdapter.onViewRecycled(holder);
        mPool.computeIfAbsent(viewType, k -> new ArrayList<>()).add(holder);
    }

    List<ViewHolder> attachedHolders() { return mAttached; }

    void attachHolder(ViewHolder holder) {
        if (!mAttached.contains(holder)) {
            mAttached.add(holder);
            super.addView(holder.itemView);
        }
    }

    void detachHolder(ViewHolder holder) {
        mAttached.remove(holder);
        super.removeView(holder.itemView);
        recycleHolder(holder);
    }

    void clearAttachedHolders() {
        for (ViewHolder h : new ArrayList<>(mAttached)) detachHolder(h);
    }

    int getPositionOfChild(View child) {
        for (ViewHolder h : mAttached) if (h.itemView == child) return h.mBindingPosition;
        return NO_POSITION;
    }

    Recycler recycler() { return mRecycler; }
    State state() {
        mState.setItemCount(mAdapter == null ? 0 : mAdapter.getItemCount());
        return mState;
    }

    // --- layout ---

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (mLayoutManager != null) mLayoutManager.onLayoutChildren(mRecycler, state());
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(mFlingTick);
        if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    // --- scrolling API ---

    public void scrollToPosition(int position) {
        if (mLayoutManager instanceof LinearLayoutManager llm) llm.scrollToPosition(position);
    }

    public void smoothScrollToPosition(int position) {
        if (mLayoutManager instanceof LinearLayoutManager llm) {
            llm.smoothScrollToPosition(this, state(), position);
        }
    }

    @Override
    public void scrollTo(int x, int y) {
        int dx = x - getScrollX();
        int dy = y - getScrollY();
        if (dx == 0 && dy == 0) return;
        super.scrollTo(x, y);
        if (mLayoutManager instanceof LinearLayoutManager llm) {
            llm.onScrolledExternally(dx, dy);
        }
    }

    public void scrollBy(int dx, int dy) {
        if (mLayoutManager instanceof LinearLayoutManager llm) {
            int consumed = llm.scrollVerticallyBy(dy, mRecycler, state());
            dispatchOnScrolled(0, consumed);
        }
    }

    public void smoothScrollBy(int dx, int dy) {
        smoothScrollBy(dx, dy, null, 0);
    }

    public void smoothScrollBy(int dx, int dy, android.view.animation.Interpolator interpolator) {
        smoothScrollBy(dx, dy, interpolator, 0);
    }

    public void smoothScrollBy(int dx, int dy, android.view.animation.Interpolator interpolator, int velocity) {
        smoothScrollInternal(dx, dy);
    }

    void smoothScrollInternal(int dx, int dy) {
        if (mScroller == null) mScroller = new Scroller(getContext());
        removeCallbacks(mFlingTick);
        mLastFlingX = mLastFlingY = 0;
        mScroller.startScroll(0, 0, dx, dy, 300);
        setScrollState(SCROLL_STATE_SETTLING);
        postDelayed(mFlingTick, 16);
    }

    private void flingTick() {
        if (mScroller == null || mScroller.isFinished()) {
            setScrollState(SCROLL_STATE_IDLE);
            return;
        }
        if (mScroller.computeScrollOffset()) {
            int dx = mScroller.getCurrX() - mLastFlingX;
            int dy = mScroller.getCurrY() - mLastFlingY;
            mLastFlingX += dx;
            mLastFlingY += dy;
            if (dx != 0 || dy != 0) scrollBy(dx, dy);
            invalidate();
            if (mScroller.isFinished()) {
                setScrollState(SCROLL_STATE_IDLE);
            } else {
                removeCallbacks(mFlingTick);
                postDelayed(mFlingTick, 16);
            }
        } else {
            setScrollState(SCROLL_STATE_IDLE);
        }
    }

    public boolean fling(int velocityX, int velocityY) {
        return fling(velocityX, velocityY, true);
    }

    public boolean fling(int velocityX, int velocityY, boolean canScroll) {
        if (mOnFlingListener != null && mOnFlingListener.onFling(velocityX, velocityY)) return true;
        if (mScroller == null) mScroller = new Scroller(getContext());
        int maxOffset = 0;
        if (mLayoutManager instanceof LinearLayoutManager llm) maxOffset = llm.getMaxScrollOffset();
        removeCallbacks(mFlingTick);
        mLastFlingX = mLastFlingY = 0;
        mScroller.fling(0, 0, velocityX, velocityY,
                Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE);
        setScrollState(SCROLL_STATE_SETTLING);
        postDelayed(mFlingTick, 16);
        return maxOffset > 0;
    }

    public int getMinFlingVelocity() { return ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity(); }
    public int getMaxFlingVelocity() { return ViewConfiguration.get(getContext()).getScaledMaximumFlingVelocity(); }

    // --- scroll callbacks (Chimahon WebtoonRecyclerView overrides these) ---

    public void onScrolled(int dx, int dy) {
    }

    public void onScrollStateChanged(int state) {
    }

    void dispatchOnScrolled(int dx, int dy) {
        onScrolled(dx, dy);
        for (OnScrollListener l : new ArrayList<>(mOnScrollListeners)) l.onScrolled(this, dx, dy);
    }

    void dispatchOnScrollStateChanged(int state) {
        onScrollStateChanged(state);
        for (OnScrollListener l : new ArrayList<>(mOnScrollListeners)) l.onScrollStateChanged(this, state);
    }

    void setScrollState(int state) {
        if (mScrollState == state) return;
        mScrollState = state;
        dispatchOnScrollStateChanged(state);
    }

    public int getScrollState() { return mScrollState; }

    // --- touch ---

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        // Android-faithful-enough for the shim harness: intercept drags beyond
        // slop UNLESS the hit child is a zoomed SSIV that can pan (mirrors the
        // intent of Chimahon's WebtoonRecyclerView, which replaces this class
        // verbatim in the real integration).
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mLastTouchX = ev.getX();
                mLastTouchY = ev.getY();
                mIsBeingDragged = false;
                if (mVelocityTracker == null) mVelocityTracker = VelocityTracker.obtain();
                else mVelocityTracker.clear();
                mVelocityTracker.addMovement(ev);
                if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (mVelocityTracker != null) mVelocityTracker.addMovement(ev);
                if (mIsBeingDragged) return true;
                float dx = ev.getX() - mLastTouchX;
                float dy = ev.getY() - mLastTouchY;
                if (Math.abs(dy) > mTouchSlop && Math.abs(dy) >= Math.abs(dx)) {
                    if (childIsZoomed(hitChild(ev.getX(), ev.getY()))) return false;
                    mIsBeingDragged = true;
                    mLastTouchX = ev.getX();
                    mLastTouchY = ev.getY();
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mIsBeingDragged = false;
                return false;
            default:
                return mIsBeingDragged;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mLastTouchX = ev.getX();
                mLastTouchY = ev.getY();
                if (mVelocityTracker == null) mVelocityTracker = VelocityTracker.obtain();
                else mVelocityTracker.clear();
                mVelocityTracker.addMovement(ev);
                if (mScroller != null && !mScroller.isFinished()) mScroller.abortAnimation();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = ev.getX(), y = ev.getY();
                int dx = (int) (mLastTouchX - x);
                int dy = (int) (mLastTouchY - y);
                if (!mIsBeingDragged && Math.hypot(x - mLastTouchX, y - mLastTouchY) > 0) {
                    // slop check handled by caller drag start below
                }
                if (!mIsBeingDragged) {
                    // start drag once moved beyond slop from down point tracked via last positions
                }
                mIsBeingDragged = true;
                if (mScrollState != SCROLL_STATE_DRAGGING) setScrollState(SCROLL_STATE_DRAGGING);
                scrollBy(dx, dy);
                mLastTouchX = x;
                mLastTouchY = y;
                if (mVelocityTracker != null) mVelocityTracker.addMovement(ev);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = mIsBeingDragged;
                mIsBeingDragged = false;
                if (mVelocityTracker != null) {
                    mVelocityTracker.addMovement(ev);
                    int maxV = getMaxFlingVelocity();
                    int minV = getMinFlingVelocity();
                    mVelocityTracker.computeCurrentVelocity(1000, maxV);
                    int vx = Math.max(-maxV, Math.min(maxV, (int) mVelocityTracker.getXVelocity()));
                    int vy = Math.max(-maxV, Math.min(maxV, (int) mVelocityTracker.getYVelocity()));
                    mVelocityTracker = null;
                    if (wasDragging && (Math.abs(vx) >= minV || Math.abs(vy) >= minV) && fling(-vx, -vy)) {
                        return true;
                    }
                }
                setScrollState(SCROLL_STATE_IDLE);
                return wasDragging;
            }
        }
        return false;
    }

    public boolean dispatchNestedFling(float velocityX, float velocityY, boolean canScrollHorizontal) {
        return false;
    }

    public boolean dispatchNestedPreFling(float velocityX, float velocityY) {
        return false;
    }

    // --- cache-size / fixed-size / prefetch surface used by WebtoonViewer ---

    public void setItemViewCacheSize(int size) {
        mItemViewCacheSize = size;
    }

    public int getItemViewCacheSize() {
        return mItemViewCacheSize;
    }

    public void setHasFixedSize(boolean hasFixedSize) {
        mHasFixedSize = hasFixedSize;
    }

    public boolean hasFixedSize() {
        return mHasFixedSize;
    }

    public void setItemPrefetchEnabled(boolean enabled) {
        mItemPrefetchEnabled = enabled;
        if (mLayoutManager != null) mLayoutManager.setItemPrefetchEnabled(enabled);
    }

    public boolean getItemPrefetchEnabled() {
        return mItemPrefetchEnabled;
    }

    public View findChildViewUnder(float x, float y) {
        float px = x + getScrollX();
        float py = y + getScrollY();
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View child = getChildAt(i);
            float lx = px - child.getX();
            float ly = py - child.getY();
            if (lx >= 0 && lx < child.getWidth() && ly >= 0 && ly < child.getHeight()) {
                return child;
            }
        }
        return null;
    }

    public ViewHolder getChildViewHolder(View child) {
        for (ViewHolder holder : mAttached) {
            if (holder.itemView == child) return holder;
        }
        return null;
    }

    public ViewHolder findViewHolderForAdapterPosition(int position) {
        for (ViewHolder holder : mAttached) {
            if (holder.getAbsoluteAdapterPosition() == position) return holder;
        }
        return null;
    }

    public ViewHolder findViewHolderForItemId(long id) {
        if (mAdapter == null || !mAdapter.hasStableIds()) return null;
        for (ViewHolder holder : mAttached) {
            int pos = holder.getAbsoluteAdapterPosition();
            if (pos != NO_POSITION && mAdapter.getItemId(pos) == id) return holder;
        }
        return null;
    }

    public int getChildAdapterPosition(View child) {
        ViewHolder holder = getChildViewHolder(child);
        return holder != null ? holder.getAbsoluteAdapterPosition() : NO_POSITION;
    }

    public int getChildLayoutPosition(View child) {
        ViewHolder holder = getChildViewHolder(child);
        return holder != null ? holder.getLayoutPosition() : NO_POSITION;
    }

    public int computeVerticalScrollExtent() {
        return Math.max(0, getHeight());
    }

    public int computeVerticalScrollRange() {
        return Math.max(0, getHeight());
    }

    public int computeVerticalScrollOffset() {
        return Math.max(0, -getScrollY());
    }

    public int computeHorizontalScrollExtent() {
        return Math.max(0, getWidth());
    }

    public int computeHorizontalScrollRange() {
        return Math.max(0, getWidth());
    }

    public int computeHorizontalScrollOffset() {
        return Math.max(0, -getScrollX());
    }

    public void addItemDecoration(ItemDecoration decor) { }
    public void addItemDecoration(ItemDecoration decor, int index) { }
    public void removeItemDecoration(ItemDecoration decor) { }

    public void addOnChildAttachStateChangeListener(OnChildAttachStateChangeListener listener) { }
    public void removeOnChildAttachStateChangeListener(OnChildAttachStateChangeListener listener) { }

    public void addOnItemTouchListener(OnItemTouchListener listener) { }
    public void removeOnItemTouchListener(OnItemTouchListener listener) { }
}
