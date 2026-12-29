package android.app;

import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

/** Desktop Android runtime leaf: Service surface referenced by app classes. */
public abstract class Service extends Context {

    public static final int START_STICKY = 1;
    public static final int START_NOT_STICKY = 2;
    public static final int START_REDELIVER_INTENT = 3;
    public static final int STOP_FOREGROUND_REMOVE = 1;
    public static final int STOP_FOREGROUND_DETACH = 2;

    public Service() { super(); }

    public void onCreate() { }

    public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }

    public void onDestroy() { }

    public void onTimeout(int startId) { }

    public void onTimeout(int startId, int fgsType) { }

    public IBinder onBind(Intent intent) { return null; }

    public boolean onUnbind(Intent intent) { return false; }

    public void onRebind(Intent intent) { }

    public final Application getApplication() {
        Context context = getApplicationContext();
        return context instanceof Application ? (Application) context : null;
    }

    public void startForeground(int id, Notification notification) { }

    public void startForeground(int id, Notification notification, int foregroundServiceType) { }

    public void stopForeground(boolean removeNotification) { }

    public void stopForeground(int notificationBehavior) { }

    public void stopSelf() { }

    public void stopSelf(int startId) { }
}
