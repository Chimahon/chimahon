package android.database.sqlite;

/** Desktop Android runtime leaf. */
public class SQLiteException extends android.database.SQLException {
    public SQLiteException() { super(); }
    public SQLiteException(String message) { super(message); }
    public SQLiteException(String message, Throwable cause) { super(message, cause); }
}
