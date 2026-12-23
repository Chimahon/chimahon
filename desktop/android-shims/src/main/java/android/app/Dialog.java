package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.view.Window;

/** Desktop Android runtime leaf: Dialog base class (supertype of AlertDialog). */
public class Dialog implements DialogInterface {
    private final Context context;
    private final Window window = new Window();
    private boolean showing;
    private OnCancelListener cancelListener;
    private OnDismissListener dismissListener;
    private OnShowListener showListener;

    public Dialog(Context context) {
        this.context = context;
    }

    public Dialog(Context context, int themeResId) {
        this.context = context;
    }

    public Context getContext() { return context; }
    public Window getWindow() { return window; }
    public boolean isShowing() { return showing; }

    public void show() {
        showing = true;
        if (showListener != null) showListener.onShow(this);
    }

    @Override
    public void dismiss() {
        showing = false;
        if (dismissListener != null) dismissListener.onDismiss(this);
    }

    @Override
    public void cancel() {
        showing = false;
        if (cancelListener != null) cancelListener.onCancel(this);
        if (dismissListener != null) dismissListener.onDismiss(this);
    }

    public void setContentView(View view) { }
    public void setContentView(int layoutResID) { }
    public void setTitle(CharSequence title) { }
    public void setTitle(int titleId) { }
    public void setCancelable(boolean flag) { }
    public void setCanceledOnTouchOutside(boolean cancel) { }
    public void setOnCancelListener(OnCancelListener listener) { this.cancelListener = listener; }
    public void setOnDismissListener(OnDismissListener listener) { this.dismissListener = listener; }
    public void setOnShowListener(OnShowListener listener) { this.showListener = listener; }
    public void setOnKeyListener(OnKeyListener listener) { }
}
