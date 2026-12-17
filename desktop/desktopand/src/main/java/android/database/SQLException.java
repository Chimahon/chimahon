package android.database;

/** Desktop Android runtime leaf. */
public class SQLException extends RuntimeException {
    public SQLException() { super(); }
    public SQLException(String message) { super(message); }
    public SQLException(String message, Throwable cause) { super(message, cause); }
}
