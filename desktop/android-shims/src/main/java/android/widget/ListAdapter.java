package android.widget;

/** Minimal desktop shim for android.widget.ListAdapter. */
public interface ListAdapter {
    int getCount();
    Object getItem(int position);
    long getItemId(int position);
    boolean isEmpty();
}
