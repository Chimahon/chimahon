package android.view;

/** Desktop Android runtime leaf: window identity token. */
public final class WindowId {
    private final String id;

    public WindowId() {
        this.id = "desktop-" + System.identityHashCode(this);
    }

    public WindowId(String id) {
        this.id = id;
    }

    @Override
    public String toString() {
        return id;
    }
}
