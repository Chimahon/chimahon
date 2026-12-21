package android.app;

/** Single desktop NotificationManager instance. */
public final class NotificationManagerHolder {
    private static final NotificationManager INSTANCE = new NotificationManager();

    private NotificationManagerHolder() { }

    public static NotificationManager get() { return INSTANCE; }
}
