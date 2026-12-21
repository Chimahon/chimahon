package android.widget;

import android.content.Context;
import desktopand.ToastHooks;

/** Desktop Android runtime leaf: Toast message emitter (stderr log plus Compose overlay hook). */
public class Toast {
    public static final int LENGTH_SHORT = 0;
    public static final int LENGTH_LONG = 1;

    private CharSequence text;
    private int duration;

    public Toast(Context context) { }

    private Toast(CharSequence text, int duration) {
        this.text = text;
        this.duration = duration;
    }

    public static Toast makeText(Context context, CharSequence text, int duration) {
        return new Toast(text, duration);
    }

    public static Toast makeText(Context context, int resId, int duration) {
        String s = context != null ? context.getString(resId) : android.content.res.Resources.lookup(resId);
        return new Toast(s, duration);
    }

    public void setText(CharSequence s) { this.text = s; }
    public void setText(int resId) { this.text = android.content.res.Resources.lookup(resId); }
    public void setDuration(int duration) { this.duration = duration; }
    public int getDuration() { return duration; }

    public void show() {
        if (text != null && text.length() > 0) {
            String msg = text.toString();
            System.err.println("[toast] " + msg);
            ToastHooks.post(msg);
        }
    }

    public void cancel() { }
}
