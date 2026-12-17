package android.widget;

/** Desktop Android runtime leaf: checkable widget contract. */
public interface Checkable {
    void setChecked(boolean checked);
    boolean isChecked();
    void toggle();
}
