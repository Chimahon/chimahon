package android.widget;

/** Desktop Android runtime leaf: popup window API used by AppCompat menus. */
public class PopupWindow {
    public interface OnDismissListener {
        void onDismiss();
    }

    private boolean showing;

    public PopupWindow() { }
    public PopupWindow(android.view.View contentView) { }
    public PopupWindow(int width, int height) { }
    public PopupWindow(android.view.View contentView, int width, int height) { }
    public PopupWindow(android.view.View contentView, int width, int height, boolean focusable) { }

    public void showAsDropDown(android.view.View anchor) { showing = true; }
    public void showAsDropDown(android.view.View anchor, int xoff, int yoff) { showing = true; }
    public void showAtLocation(android.view.View parent, int gravity, int x, int y) { showing = true; }
    public void dismiss() { showing = false; }
    public boolean isShowing() { return showing; }
    public void setOnDismissListener(OnDismissListener listener) { }
}
