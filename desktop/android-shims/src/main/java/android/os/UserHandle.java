package android.os;

/** Desktop Android runtime leaf: UserHandle identifier. */
public final class UserHandle {
    private final int identifier;

    public UserHandle(int identifier) {
        this.identifier = identifier;
    }

    public int getIdentifier() { return identifier; }
}
