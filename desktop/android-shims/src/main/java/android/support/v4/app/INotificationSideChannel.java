package android.support.v4.app;

import android.app.Notification;
import android.os.Binder;
import android.os.IBinder;

public interface INotificationSideChannel {
    void notify(String packageName, int id, String tag, Notification notification);
    void cancel(String packageName, int id, String tag);
    void cancelAll(String packageName);

    abstract class Stub extends Binder implements INotificationSideChannel {
        public static INotificationSideChannel asInterface(IBinder obj) {
            return null;
        }
    }
}
