package android.service.notification;

import android.app.Notification;

/** Desktop Android runtime leaf: StatusBarNotification carrier for NotificationManagerCompat. */
public class StatusBarNotification {
    public int getId() { return 0; }
    public String getTag() { return null; }
    public String getPackageName() { return "app.chimahon.desktop"; }
    public String getGroupKey() { return null; }
    public Notification getNotification() { return null; }
}
