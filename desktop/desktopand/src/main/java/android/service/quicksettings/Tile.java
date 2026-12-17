package android.service.quicksettings;

/** Desktop Android runtime leaf: Quick Settings Tile. */
public final class Tile {
    public static final int STATE_UNAVAILABLE = 0;
    public static final int STATE_INACTIVE = 1;
    public static final int STATE_ACTIVE = 2;

    private int state = STATE_INACTIVE;
    private CharSequence label = "";

    public int getState() { return state; }
    public void setState(int state) { this.state = state; }
    public CharSequence getLabel() { return label; }
    public void setLabel(CharSequence label) { this.label = label; }
    public void updateTile() { }
}
