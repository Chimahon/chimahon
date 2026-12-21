package android.view.inputmethod;

import android.os.IBinder;
import android.view.View;

/** Desktop Android runtime leaf: InputMethodManager (desktop uses hardware keyboard). */
public class InputMethodManager {
    public static final int SHOW_IMPLICIT = 0x0001;
    public static final int SHOW_FORCED = 0x0002;
    public static final int HIDE_IMPLICIT_ONLY = 0x0001;
    public static final int HIDE_NOT_ALWAYS = 0x0002;

    public boolean isActive() { return false; }
    public boolean isActive(View view) { return false; }
    public boolean showSoftInput(View view, int flags) { return false; }
    public boolean hideSoftInputFromWindow(IBinder windowToken, int flags) { return false; }
    public void toggleSoftInput(int showFlags, int hideFlags) { }
}
