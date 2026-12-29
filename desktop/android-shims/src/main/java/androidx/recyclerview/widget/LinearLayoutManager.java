package androidx.recyclerview.widget;

import android.content.Context;
import android.view.View;

import java.util.HashMap;
import java.util.Map;

/**
 * Desktop shim for androidx.recyclerview.widget.LinearLayoutManager
 * (vertical webtoon surface + the package-private internals Chimahon's
 * WebtoonLayoutManager accesses: mOrientation, bound-check callbacks,
 * ensureLayoutState).
 */
public class LinearLayoutManager extends RecyclerView.LayoutManager {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;

    int mOrientation;
    OrientationHelper mOrientationHelper;

    final ViewBoundsCheck mHorizontalBoundCheck = new ViewBoundsCheck();
    final ViewBoundsCheck mVerticalBoundCheck = new ViewBoundsCheck();

    private boolean mItemPrefetchEnabled = true;
    private boolean mReverseLayout;
    private int mScrollOffset;
    private int mPendingScrollPosition = RecyclerView.NO_POSITION;
    private int mPendingScrollOffset;
    private final Map<Integer, Integer> mHeightCache = new HashMap<>();

    public LinearLayoutManager(Context context) {
        this(context, VERTICAL, false);
    }

    public LinearLayoutManager(Context context, int orientation, boolean reverseLayout) {
        mOrientation = orientation;
        mReverseLayout = reverseLayout;
        mOrientationHelper = orientation == HORIZONTAL
                ? OrientationHelper.createHorizontalHelper(this)
                : OrientationHelper.createVerticalHelper(this);
        mHorizontalBoundCheck.mCallback = new OrientationHelper.Callback(this, true);
        mVerticalBoundCheck.mCallback = new OrientationHelper.Callback(this, false);
    }

    void ensureLayoutState() {
        if (mOrientationHelper == null) {
            mOrientationHelper = mOrientation == HORIZONTAL
                    ? OrientationHelper.createHorizontalHelper(this)
                    : OrientationHelper.createVerticalHelper(this);
        }
    }

    public void setOrientation(int orientation) {
        if (orientation != HORIZONTAL && orientation != VERTICAL) {
            throw new IllegalArgumentException("invalid orientation");
        }
        mOrientation = orientation;
        mOrientationHelper = orientation == HORIZONTAL
                ? OrientationHelper.createHorizontalHelper(this)
                : OrientationHelper.createVerticalHelper(this);
        requestLayout();
    }

    public int getOrientation() { return mOrientation; }

    public void setReverseLayout(boolean reverseLayout) {
        mReverseLayout = reverseLayout;
        requestLayout();
    }

    public boolean getReverseLayout() { return mReverseLayout; }

    public void setItemPrefetchEnabled(boolean enabled) {
        mItemPrefetchEnabled = enabled;
    }

    public boolean isItemPrefetchEnabled() {
        return mItemPrefetchEnabled;
    }

    protected int getExtraLayoutSpace(RecyclerView.State state) {
        return 0;
    }

    @Override
    public RecyclerView.LayoutParams generateDefaultLayoutParams() {
        return new RecyclerView.LayoutParams(RecyclerView.LayoutParams.WRAP_CONTENT,
                RecyclerView.LayoutParams.WRAP_CONTENT);
    }

    @Override
    public boolean canScrollVertically() {
        return mOrientation == VERTICAL;
    }

    @Override
    public boolean canScrollHorizontally() {
        return mOrientation == HORIZONTAL;
    }

    void invalidateHeightCache() {
        mHeightCache.clear();
        // Keep current visible position anchored if relayout occurs on data change without explicit jump
    }

    int getScrollOffset() { return mScrollOffset; }

    int measureItemHeight(RecyclerView.ViewHolder holder) {
        View child = holder.itemView;
        android.view.ViewGroup.LayoutParams lp = child.getLayoutParams();
        int leftMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).leftMargin : 0;
        int rightMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).rightMargin : 0;
        int topMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).topMargin : 0;
        int bottomMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).bottomMargin : 0;
        int paddingW = mRecyclerView.getPaddingLeft() + mRecyclerView.getPaddingRight();
        int availW = Math.max(1, mRecyclerView.getWidth() - paddingW - leftMargin - rightMargin);
        int wSpec = View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        child.measure(wSpec, hSpec);
        int mh = child.getMeasuredHeight() > 0 ? child.getMeasuredHeight() : child.getHeight();
        return Math.max(0, mh) + topMargin + bottomMargin;
    }

    private int estimatedHeight(int viewport) {
        if (!mHeightCache.isEmpty()) {
            long sum = 0;
            int count = 0;
            for (int v : mHeightCache.values()) {
                if (v > 0) { sum += v; count++; }
            }
            if (count > 0) return (int) (sum / count);
        }
        return Math.max(200, viewport);
    }

    private int cachedOrEstimatedHeight(int position, int fallback) {
        Integer cached = mHeightCache.get(position);
        return (cached != null && cached > 0) ? cached : fallback;
    }

    private RecyclerView.ViewHolder findAttached(int position) {
        if (mRecyclerView == null) return null;
        for (RecyclerView.ViewHolder h : mRecyclerView.attachedHolders()) {
            if (h.mBindingPosition == position) return h;
        }
        return null;
    }

    private int[] orderedPositions() {
        int count = getItemCount();
        int[] arr = new int[count];
        for (int i = 0; i < count; i++) arr[i] = mReverseLayout ? count - 1 - i : i;
        return arr;
    }

    private int paddingStart() {
        return mOrientation == VERTICAL ? mRecyclerView.getPaddingTop() : mRecyclerView.getPaddingLeft();
    }

    private int paddingEnd() {
        return mOrientation == VERTICAL ? mRecyclerView.getPaddingBottom() : mRecyclerView.getPaddingRight();
    }

    private int totalContentHeight() {
        int viewport = mRecyclerView == null ? 0 : (mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth());
        int fallback = estimatedHeight(viewport);
        int sum = 0;
        int count = getItemCount();
        for (int p = 0; p < count; p++) sum += cachedOrEstimatedHeight(p, fallback);
        return sum;
    }

    int getMaxScrollOffset() {
        if (mRecyclerView == null) return 0;
        int total = paddingStart() + totalContentHeight() + paddingEnd();
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        return Math.max(0, total - viewport);
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
        ensureLayoutState();
        relayout(recycler, state, true);
    }

    private void relayout(RecyclerView.Recycler recycler, RecyclerView.State state) {
        relayout(recycler, state, false, RecyclerView.NO_POSITION, 0);
    }

    private void relayout(RecyclerView.Recycler recycler, RecyclerView.State state, boolean preserveAnchor) {
        relayout(recycler, state, preserveAnchor, RecyclerView.NO_POSITION, 0);
    }

    private void relayout(
            RecyclerView.Recycler recycler,
            RecyclerView.State state,
            boolean preserveAnchor,
            int explicitAnchorPos,
            int explicitAnchorTop) {
        if (mRecyclerView == null || mRecyclerView.getAdapter() == null) return;
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        int width = mRecyclerView.getWidth();
        if (viewport <= 0 || width <= 0) {
            // Not laid out yet: binding holders now would freeze placeholder
            // heights computed against a zero-size RecyclerView.
            return;
        }
        int extra = getExtraLayoutSpace(state);
        int fallback = estimatedHeight(viewport);

        // Apply pending scrollToPosition once viewport is laid out, or capture anchor
        // before re-measuring so loaded pages above don't push the current page away.
        int anchorPos = RecyclerView.NO_POSITION;
        int anchorTop = 0;
        if (mPendingScrollPosition != RecyclerView.NO_POSITION) {
            int accPending = 0;
            for (int p : orderedPositions()) {
                if (p == mPendingScrollPosition) break;
                accPending += cachedOrEstimatedHeight(p, fallback);
            }
            mScrollOffset = Math.max(0, accPending - mPendingScrollOffset);
            anchorPos = mPendingScrollPosition;
            anchorTop = paddingStart() + mPendingScrollOffset;
            mPendingScrollPosition = RecyclerView.NO_POSITION;
            mPendingScrollOffset = 0;
        } else if (explicitAnchorPos != RecyclerView.NO_POSITION) {
            anchorPos = explicitAnchorPos;
            anchorTop = explicitAnchorTop;
        } else if (preserveAnchor) {
            int firstVisible = findFirstVisibleItemPosition();
            if (firstVisible != RecyclerView.NO_POSITION) {
                RecyclerView.ViewHolder ah = findAttached(firstVisible);
                if (ah != null) {
                    anchorPos = firstVisible;
                    anchorTop = mOrientation == VERTICAL ? ah.itemView.getTop() : ah.itemView.getLeft();
                }
            }
        }

        int windowStart = mScrollOffset - extra;
        int windowEnd = mScrollOffset + viewport + extra;

        OrientationHelper.Callback cb = (OrientationHelper.Callback) (
                mOrientation == HORIZONTAL
                        ? mHorizontalBoundCheck.mCallback : mVerticalBoundCheck.mCallback);
        cb.parentStart = 0;
        cb.parentEnd = viewport;

        int[] positions = orderedPositions();
        int[] starts = new int[positions.length];
        int[] heights = new int[positions.length];
        java.util.Set<Integer> keep = new java.util.HashSet<>();

        int acc = paddingStart();
        int anchorIndex = -1;
        for (int i = 0; i < positions.length; i++) {
            int p = positions[i];
            if (p == anchorPos) anchorIndex = i;
            RecyclerView.ViewHolder holder = findAttached(p);
            Integer cached = mHeightCache.get(p);
            int estH = (cached != null && cached > 0) ? cached : fallback;
            boolean inWindow = (acc + estH >= windowStart) && (acc <= windowEnd);
            if (!inWindow && holder == null) {
                starts[i] = acc;
                heights[i] = estH;
                acc += estH;
                if (acc > windowEnd && anchorIndex != -1) {
                    for (int j = i + 1; j < positions.length; j++) {
                        int pj = positions[j];
                        int hj = cachedOrEstimatedHeight(pj, fallback);
                        starts[j] = acc;
                        heights[j] = hj;
                        acc += hj;
                    }
                    break;
                }
                continue;
            }
            boolean newlyAttached = false;
            if (holder == null) {
                holder = recycler.getViewForPosition(p);
                mRecyclerView.attachHolder(holder);
                newlyAttached = true;
            }
            int h;
            if (newlyAttached || cached == null || cached <= 0 || holder.itemView.isLayoutRequested()) {
                h = measureItemHeight(holder);
                if (h <= 0) h = estH;
                mHeightCache.put(p, h);
            } else {
                h = cached;
            }
            starts[i] = acc;
            heights[i] = h;
            acc += h;
        }

        // Preserve anchor item position if earlier items grew/shrank
        if (anchorIndex >= 0) {
            int newOffset = Math.max(0, starts[anchorIndex] - anchorTop);
            int maxOffset = Math.max(0, acc + paddingEnd() - viewport);
            mScrollOffset = Math.min(newOffset, maxOffset);
            windowStart = mScrollOffset - extra;
            windowEnd = mScrollOffset + viewport + extra;
        }

        for (int i = 0; i < positions.length; i++) {
            int p = positions[i];
            if (starts[i] + heights[i] >= windowStart && starts[i] <= windowEnd) {
                keep.add(p);
            }
        }

        for (RecyclerView.ViewHolder h : new java.util.ArrayList<>(mRecyclerView.attachedHolders())) {
            if (!keep.contains(h.mBindingPosition)) mRecyclerView.detachHolder(h);
        }

        for (int i = 0; i < positions.length; i++) {
            int p = positions[i];
            if (!keep.contains(p)) continue;
            RecyclerView.ViewHolder holder = findAttached(p);
            if (holder == null) {
                holder = recycler.getViewForPosition(p);
                mRecyclerView.attachHolder(holder);
                int h = measureItemHeight(holder);
                if (h > 0) {
                    mHeightCache.put(p, h);
                    heights[i] = h;
                }
            }
            int h = heights[i];
            int top = starts[i] - mScrollOffset;
            android.view.ViewGroup.LayoutParams lp = holder.itemView.getLayoutParams();
            int leftMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).leftMargin : 0;
            int rightMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).rightMargin : 0;
            int topMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).topMargin : 0;
            int bottomMargin = lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).bottomMargin : 0;
            if (mOrientation == VERTICAL) {
                int left = mRecyclerView.getPaddingLeft() + leftMargin;
                int right = width - mRecyclerView.getPaddingRight() - rightMargin;
                holder.itemView.layout(left, top + topMargin, Math.max(left, right), top + h - bottomMargin);
            } else {
                holder.itemView.layout(top + leftMargin, topMargin, top + h - rightMargin, Math.max(topMargin, mRecyclerView.getHeight() - bottomMargin));
            }
        }
    }

    @Override
    public int scrollVerticallyBy(int dy, RecyclerView.Recycler recycler, RecyclerView.State state) {
        if (mOrientation != VERTICAL) return 0;
        int anchorPos = findFirstVisibleItemPosition();
        int anchorTop = 0;
        if (anchorPos != RecyclerView.NO_POSITION) {
            RecyclerView.ViewHolder ah = findAttached(anchorPos);
            if (ah != null) anchorTop = ah.itemView.getTop();
            else anchorPos = RecyclerView.NO_POSITION;
        }
        int max = getMaxScrollOffset();
        int newOffset = Math.max(0, Math.min(max, mScrollOffset + dy));
        int consumed = newOffset - mScrollOffset;
        if (consumed != 0) {
            mScrollOffset = newOffset;
            relayout(recycler, state, false, anchorPos, anchorTop - consumed);
            if (mRecyclerView != null) mRecyclerView.invalidate();
        }
        return consumed;
    }

    @Override
    public int scrollHorizontallyBy(int dx, RecyclerView.Recycler recycler, RecyclerView.State state) {
        if (mOrientation != HORIZONTAL) return 0;
        int anchorPos = findFirstVisibleItemPosition();
        int anchorLeft = 0;
        if (anchorPos != RecyclerView.NO_POSITION) {
            RecyclerView.ViewHolder ah = findAttached(anchorPos);
            if (ah != null) anchorLeft = ah.itemView.getLeft();
            else anchorPos = RecyclerView.NO_POSITION;
        }
        int max = getMaxScrollOffset();
        int newOffset = Math.max(0, Math.min(max, mScrollOffset + dx));
        int consumed = newOffset - mScrollOffset;
        if (consumed != 0) {
            mScrollOffset = newOffset;
            relayout(recycler, state, false, anchorPos, anchorLeft - consumed);
            if (mRecyclerView != null) mRecyclerView.invalidate();
        }
        return consumed;
    }

    void onScrolledExternally(int dx, int dy) {
        // RecyclerView.scrollTo(x,y) path: sync offset from view scroll.
        int delta = mOrientation == VERTICAL ? dy : dx;
        if (delta != 0) {
            mScrollOffset = Math.max(0, mScrollOffset + delta);
            if (mRecyclerView != null) {
                relayout(mRecyclerView.recycler(), mRecyclerView.state());
                mRecyclerView.invalidate();
            }
        }
    }

    @Override
    public void scrollToPosition(int position) {
        scrollToPositionWithOffset(position, 0);
    }

    @Override
    public void scrollToPositionWithOffset(int position, int offset) {
        if (mRecyclerView == null) return;
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        if (viewport <= 0 || mRecyclerView.getWidth() <= 0) {
            mPendingScrollPosition = position;
            mPendingScrollOffset = offset;
            return;
        }
        mPendingScrollPosition = RecyclerView.NO_POSITION;
        mPendingScrollOffset = 0;
        int fallback = estimatedHeight(viewport);
        int acc = 0;
        for (int p : orderedPositions()) {
            if (p == position) break;
            acc += cachedOrEstimatedHeight(p, fallback);
        }
        int max = getMaxScrollOffset();
        mScrollOffset = Math.max(0, Math.min(acc - offset, max));
        relayout(mRecyclerView.recycler(), mRecyclerView.state());
        mRecyclerView.invalidate();
    }

    @Override
    public void smoothScrollToPosition(RecyclerView recyclerView, RecyclerView.State state, int position) {
        int viewport = mOrientation == VERTICAL ? recyclerView.getHeight() : recyclerView.getWidth();
        int fallback = estimatedHeight(viewport);
        int acc = 0;
        for (int p : orderedPositions()) {
            if (p == position) break;
            acc += cachedOrEstimatedHeight(p, fallback);
        }
        int dy = acc - mScrollOffset;
        if (mOrientation == VERTICAL) recyclerView.smoothScrollBy(0, dy);
        else recyclerView.smoothScrollBy(dy, 0);
    }

    public int findFirstVisibleItemPosition() {
        if (mRecyclerView == null) return RecyclerView.NO_POSITION;
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        for (RecyclerView.ViewHolder h : mRecyclerView.attachedHolders()) {
            View v = h.itemView;
            int start = mOrientation == VERTICAL ? v.getTop() : v.getLeft();
            int end = mOrientation == VERTICAL ? v.getBottom() : v.getRight();
            if (end > 0 && start < viewport) return h.mBindingPosition;
        }
        return RecyclerView.NO_POSITION;
    }

    public int findLastVisibleItemPosition() {
        if (mRecyclerView == null) return RecyclerView.NO_POSITION;
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        int last = RecyclerView.NO_POSITION;
        for (RecyclerView.ViewHolder h : mRecyclerView.attachedHolders()) {
            View v = h.itemView;
            int start = mOrientation == VERTICAL ? v.getTop() : v.getLeft();
            int end = mOrientation == VERTICAL ? v.getBottom() : v.getRight();
            if (end > 0 && start < viewport) last = h.mBindingPosition;
        }
        return last;
    }

    public int findFirstCompletelyVisibleItemPosition() {
        if (mRecyclerView == null) return RecyclerView.NO_POSITION;
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        int best = RecyclerView.NO_POSITION;
        for (RecyclerView.ViewHolder h : mRecyclerView.attachedHolders()) {
            View v = h.itemView;
            int start = mOrientation == VERTICAL ? v.getTop() : v.getLeft();
            int end = mOrientation == VERTICAL ? v.getBottom() : v.getRight();
            if (start >= 0 && end <= viewport && (best == RecyclerView.NO_POSITION || h.mBindingPosition < best)) {
                best = h.mBindingPosition;
            }
        }
        return best;
    }

    public int findLastCompletelyVisibleItemPosition() {
        if (mRecyclerView == null) return RecyclerView.NO_POSITION;
        int viewport = mOrientation == VERTICAL ? mRecyclerView.getHeight() : mRecyclerView.getWidth();
        int best = RecyclerView.NO_POSITION;
        for (RecyclerView.ViewHolder h : mRecyclerView.attachedHolders()) {
            View v = h.itemView;
            int start = mOrientation == VERTICAL ? v.getTop() : v.getLeft();
            int end = mOrientation == VERTICAL ? v.getBottom() : v.getRight();
            if (start >= 0 && end <= viewport && h.mBindingPosition > best) {
                best = h.mBindingPosition;
            }
        }
        return best;
    }
}
