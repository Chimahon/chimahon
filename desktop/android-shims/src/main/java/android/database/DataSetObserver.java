package android.database;

/** Desktop shim for android.database.DataSetObserver. */
public abstract class DataSetObserver {
    public void onChanged() {
    }

    public void onInvalidated() {
        onChanged();
    }
}
