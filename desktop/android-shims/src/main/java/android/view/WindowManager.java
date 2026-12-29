package android.view;

import android.graphics.PixelFormat;
import android.graphics.Rect;

/** Desktop Android runtime leaf: WindowManager interface and LayoutParams. */
public interface WindowManager {
    Display getDefaultDisplay();
    WindowMetrics getCurrentWindowMetrics();
    default WindowMetrics getMaximumWindowMetrics() { return getCurrentWindowMetrics(); }
    void addView(View view, ViewGroup.LayoutParams params);
    void updateViewLayout(View view, ViewGroup.LayoutParams params);
    void removeView(View view);
    default void removeViewImmediate(View view) { removeView(view); }

    class LayoutParams extends ViewGroup.LayoutParams {
        public static final int FLAG_KEEP_SCREEN_ON = 0x00000080;
        public static final int FLAG_SECURE = 0x00002000;
        public static final int FLAG_NOT_FOCUSABLE = 0x00000008;
        public static final int FLAG_NOT_TOUCHABLE = 0x00000010;
        public static final int FLAG_NOT_TOUCH_MODAL = 0x00000020;
        public static final int FLAG_LAYOUT_IN_SCREEN = 0x00000100;
        public static final int FLAG_LAYOUT_NO_LIMITS = 0x00000200;
        public static final int FLAG_FULLSCREEN = 0x00000400;
        public static final int FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS = 0x80000000;
        public static final int FLAG_DIM_BEHIND = 0x00000002;
        public static final int TYPE_APPLICATION = 2;
        public static final int TYPE_APPLICATION_OVERLAY = 2038;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT = 0;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES = 1;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER = 2;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS = 3;
        public static final float BRIGHTNESS_OVERRIDE_NONE = -1.0f;
        public static final float BRIGHTNESS_OVERRIDE_OFF = 0.0f;
        public static final float BRIGHTNESS_OVERRIDE_FULL = 1.0f;
        public static final int SOFT_INPUT_ADJUST_RESIZE = 0x10;
        public static final int SOFT_INPUT_ADJUST_PAN = 0x20;
        public static final int SOFT_INPUT_STATE_VISIBLE = 4;
        public static final int SOFT_INPUT_STATE_ALWAYS_VISIBLE = 5;

        public float alpha = 1.0f;
        public int x;
        public int y;
        public int type = TYPE_APPLICATION;
        public int flags;
        public int format = PixelFormat.TRANSLUCENT;
        public int gravity;
        public float screenBrightness = BRIGHTNESS_OVERRIDE_NONE;
        public float dimAmount = 1.0f;
        public int layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        public int softInputMode;
        private int fitInsetsTypes;

        public LayoutParams() {
            super(MATCH_PARENT, MATCH_PARENT);
        }

        public LayoutParams(int w, int h) {
            super(w, h);
        }

        public LayoutParams(int w, int h, int type, int flags, int format) {
            super(w, h);
            this.type = type;
            this.flags = flags;
            this.format = format;
        }

        public LayoutParams(int w, int h, int xpos, int ypos, int type, int flags, int format) {
            this(w, h, type, flags, format);
            this.x = xpos;
            this.y = ypos;
        }

        public void setFitInsetsTypes(int types) { this.fitInsetsTypes = types; }
        public int getFitInsetsTypes() { return fitInsetsTypes; }
    }

    /** Default desktop implementation backed by the host display. */
    class DesktopWindowManager implements WindowManager {
        private final Display defaultDisplay = new Display();

        @Override
        public Display getDefaultDisplay() { return defaultDisplay; }

        @Override
        public WindowMetrics getCurrentWindowMetrics() {
            android.util.DisplayMetrics dm = android.content.res.Resources.getSystem().getDisplayMetrics();
            int w = (dm != null && dm.widthPixels > 0) ? dm.widthPixels : defaultDisplay.getWidth();
            int h = (dm != null && dm.heightPixels > 0) ? dm.heightPixels : defaultDisplay.getHeight();
            return new WindowMetrics(new Rect(0, 0, w, h), new WindowInsets());
        }

        @Override
        public void addView(View view, ViewGroup.LayoutParams params) { }

        @Override
        public void updateViewLayout(View view, ViewGroup.LayoutParams params) { }

        @Override
        public void removeView(View view) { }
    }
}
