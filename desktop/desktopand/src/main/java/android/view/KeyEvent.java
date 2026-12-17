package android.view;

/** Desktop shim for android.view.KeyEvent (pager keyboard nav surface). */
public class KeyEvent {
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MULTIPLE = 2;

    public static final int KEYCODE_DPAD_LEFT = 21;
    public static final int KEYCODE_DPAD_RIGHT = 22;
    public static final int KEYCODE_DPAD_UP = 19;
    public static final int KEYCODE_DPAD_DOWN = 20;
    public static final int KEYCODE_PAGE_UP = 92;
    public static final int KEYCODE_PAGE_DOWN = 93;
    public static final int KEYCODE_MOVE_HOME = 122;
    public static final int KEYCODE_MOVE_END = 123;
    public static final int KEYCODE_SPACE = 62;
    public static final int KEYCODE_ESCAPE = 111;

    private final int action;
    private final int code;

    public KeyEvent(int action, int code) {
        this.action = action;
        this.code = code;
    }

    public int getAction() { return action; }
    public int getKeyCode() { return code; }
    private int metaState;
    public KeyEvent(int action, int code, int metaState) {
        this.action = action;
        this.code = code;
        this.metaState = metaState;
    }
    public int getMetaState() { return metaState; }
    public boolean isShiftPressed() { return (metaState & META_SHIFT_ON) != 0; }
    public boolean isCtrlPressed() { return (metaState & META_CTRL_ON) != 0; }
    public boolean isAltPressed() { return (metaState & META_ALT_ON) != 0; }
    public boolean isMetaPressed() { return (metaState & META_META_ON) != 0; }
    public int getRepeatCount() { return 0; }
    public int getUnicodeChar() { return 0; }
    public int getUnicodeChar(int metaState) { return 0; }
    public boolean isPrintingKey() {
        int c = getUnicodeChar();
        return c > 0 && !Character.isISOControl(c);
    }
    public static boolean isModifierKey(int keyCode) {
        return keyCode == KEYCODE_SHIFT_LEFT || keyCode == KEYCODE_SHIFT_RIGHT
                || keyCode == KEYCODE_ALT_LEFT || keyCode == KEYCODE_ALT_RIGHT
                || keyCode == KEYCODE_CTRL_LEFT || keyCode == KEYCODE_CTRL_RIGHT
                || keyCode == KEYCODE_META_LEFT || keyCode == KEYCODE_META_RIGHT
                || keyCode == KEYCODE_SYM || keyCode == KEYCODE_NUM || keyCode == KEYCODE_FUNCTION;
    }
    public static final int KEYCODE_SHIFT_LEFT = 59;
    public static final int KEYCODE_SHIFT_RIGHT = 60;
    public static final int KEYCODE_ALT_LEFT = 57;
    public static final int KEYCODE_ALT_RIGHT = 58;
    public static final int KEYCODE_CTRL_LEFT = 113;
    public static final int KEYCODE_CTRL_RIGHT = 114;
    public static final int KEYCODE_META_LEFT = 117;
    public static final int KEYCODE_META_RIGHT = 118;
    public static final int KEYCODE_SYM = 63;
    public static final int KEYCODE_NUM = 78;
    public static final int KEYCODE_FUNCTION = 119;
    public static final int KEYCODE_VOLUME_UP = 24;
    public static final int KEYCODE_VOLUME_DOWN = 25;
    public static final int KEYCODE_BACK = 4;
    public static final int KEYCODE_ENTER = 66;
    public static final int KEYCODE_DEL = 67;
    public static final int KEYCODE_TAB = 61;
    public static final int KEYCODE_MENU = 82;
    public static final int KEYCODE_N = 42;
    public static final int KEYCODE_P = 44;
    public static final int KEYCODE_DPAD_CENTER = 23;
    public static final int KEYCODE_MEDIA_PLAY_PAUSE = 85;
    public static final int KEYCODE_MEDIA_PLAY = 126;
    public static final int KEYCODE_MEDIA_PAUSE = 127;
    public static final int KEYCODE_MEDIA_STOP = 86;
    public static final int KEYCODE_MEDIA_NEXT = 87;
    public static final int KEYCODE_MEDIA_PREVIOUS = 88;
    public static final int KEYCODE_MEDIA_FAST_FORWARD = 90;
    public static final int KEYCODE_MEDIA_REWIND = 89;
    public static final int META_SHIFT_ON = 0x01;
    public static final int META_ALT_ON = 0x02;
    public static final int META_CTRL_ON = 0x1000;
    public static final int META_SYM_ON = 0x04;
    public static final int META_META_ON = 0x10000;
}
