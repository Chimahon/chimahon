package android.view;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

/** Minimal desktop shim for android.view.ContextThemeWrapper. */
public class ContextThemeWrapper extends ContextWrapper {
    private int themeResId;

    public ContextThemeWrapper() {
        super(null);
    }

    public ContextThemeWrapper(Context base, int themeResId) {
        super(base);
        this.themeResId = themeResId;
    }

    public ContextThemeWrapper(Context base, Resources.Theme theme) {
        super(base);
    }

    public void setTheme(int resid) {
        this.themeResId = resid;
    }

    public int getThemeResId() {
        return themeResId;
    }
}
