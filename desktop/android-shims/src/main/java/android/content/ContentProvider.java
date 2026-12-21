package android.content;

import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.FileNotFoundException;

/** Desktop Android runtime leaf: ContentProvider base class (supertype of FileProvider). */
public abstract class ContentProvider implements ComponentCallbacks {
    private Context context;

    public Context getContext() { return context; }
    public abstract boolean onCreate();
    public abstract Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder);
    public abstract String getType(Uri uri);
    public abstract Uri insert(Uri uri, ContentValues values);
    public abstract int delete(Uri uri, String selection, String[] selectionArgs);
    public abstract int update(Uri uri, ContentValues values, String selection, String[] selectionArgs);
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        throw new FileNotFoundException("Not supported");
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) { }
    @Override public void onLowMemory() { }
}
