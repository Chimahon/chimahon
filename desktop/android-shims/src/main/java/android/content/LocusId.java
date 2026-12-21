package android.content;

/** Desktop Android runtime leaf: LocusId used by NotificationCompatBuilder. */
public final class LocusId {
    private final String id;

    public LocusId(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }
}
