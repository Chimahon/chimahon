package android.content;

import android.os.IBinder;

/** Desktop Android runtime leaf: ServiceConnection interface. */
public interface ServiceConnection {
    void onServiceConnected(ComponentName name, IBinder service);
    void onServiceDisconnected(ComponentName name);
    default void onBindingDied(ComponentName name) { }
    default void onNullBinding(ComponentName name) { }
}
