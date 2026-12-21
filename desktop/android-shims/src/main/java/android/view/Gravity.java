package android.view;

/** Desktop Android runtime leaf: Gravity alignment constants. */
public class Gravity {
    public static final int NO_GRAVITY = 0x0000;
    public static final int TOP = 0x0030;
    public static final int BOTTOM = 0x0050;
    public static final int LEFT = 0x0003;
    public static final int RIGHT = 0x0005;
    public static final int CENTER_VERTICAL = 0x0010;
    public static final int FILL_VERTICAL = 0x0070;
    public static final int CENTER_HORIZONTAL = 0x0001;
    public static final int FILL_HORIZONTAL = 0x0007;
    public static final int CENTER = CENTER_VERTICAL | CENTER_HORIZONTAL;
    public static final int FILL = FILL_VERTICAL | FILL_HORIZONTAL;
    public static final int START = 0x00800003;
    public static final int END = 0x00800005;
}
