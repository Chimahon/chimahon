package android.view;

import android.graphics.Rect;

/** Desktop Android runtime leaf: ActionMode surface. */
public abstract class ActionMode {
    public static final int TYPE_PRIMARY = 0;
    public static final int TYPE_FLOATING = 1;
    public static final int DEFAULT_HIDE_DURATION = -1;

    public interface Callback {
        boolean onCreateActionMode(ActionMode mode, Menu menu);
        boolean onPrepareActionMode(ActionMode mode, Menu menu);
        boolean onActionItemClicked(ActionMode mode, MenuItem item);
        void onDestroyActionMode(ActionMode mode);
    }

    public abstract static class Callback2 implements Callback {
        public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
            if (outRect != null && view != null) {
                outRect.set(0, 0, view.getWidth(), view.getHeight());
            }
        }
    }

    public void finish() { }
    public void invalidate() { }
    public void invalidateContentRect() { }
    public void hide(long duration) { }
    public Menu getMenu() { return null; }
    public MenuInflater getMenuInflater() { return new MenuInflater(null); }
    public void setTitle(CharSequence title) { }
    public void setTitle(int resId) { }
    public void setSubtitle(CharSequence subtitle) { }
    public void setSubtitle(int resId) { }
    public CharSequence getTitle() { return null; }
    public CharSequence getSubtitle() { return null; }
    public void setCustomView(View view) { }
    public View getCustomView() { return null; }
}
