package android.database.sqlite;

import android.database.Cursor;

/** Desktop Android runtime leaf: SQLiteDatabase surface (desktop DBs run via JDBC SQLite). */
public class SQLiteDatabase implements java.io.Closeable {
    public static final int OPEN_READWRITE = 0x00000000;
    public static final int OPEN_READONLY = 0x00000001;
    public static final int NO_LOCALIZED_COLLATORS = 0x00000010;
    public static final int CREATE_IF_NECESSARY = 0x10000000;

    public interface CursorFactory { }

    private final String path;
    private boolean open = true;

    private SQLiteDatabase(String path) {
        this.path = path;
    }

    public static SQLiteDatabase openDatabase(String path, CursorFactory factory, int flags) {
        return new SQLiteDatabase(path);
    }

    public Cursor rawQuery(String sql, String[] selectionArgs) {
        return null;
    }

    public String getPath() { return path; }
    public boolean isOpen() { return open; }

    @Override
    public void close() {
        open = false;
    }
}
