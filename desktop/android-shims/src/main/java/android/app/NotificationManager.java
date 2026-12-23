package android.app;

import android.service.notification.StatusBarNotification;
import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: no-op notification manager. */
public class NotificationManager {

    public static final String IMPORTANCE_NONE = "importance_none";
    public static final int IMPORTANCE_UNSPECIFIED = -1000;
    public static final int IMPORTANCE_MIN = 1;
    public static final int IMPORTANCE_LOW = 2;
    public static final int IMPORTANCE_DEFAULT = 3;
    public static final int IMPORTANCE_HIGH = 4;

    public interface Listener {
        void onNotify(int id, Notification notification);
        void onCancel(int id);
    }

    private static volatile Listener listener;

    public static void setListener(Listener l) {
        listener = l;
    }

    private final List<NotificationChannel> channels = new ArrayList<>();
    private final List<NotificationChannelGroup> channelGroups = new ArrayList<>();

    public void notify(int id, Notification notification) {
        Listener l = listener;
        if (l != null && notification != null) {
            l.onNotify(id, notification);
        }
    }

    public void notify(String tag, int id, Notification notification) {
        notify(id, notification);
    }

    public void cancel(int id) {
        Listener l = listener;
        if (l != null) {
            l.onCancel(id);
        }
    }

    public void cancel(String tag, int id) {
        cancel(id);
    }

    public void cancelAll() {
        Listener l = listener;
        if (l != null) {
            l.onCancel(-1);
        }
    }

    public boolean areNotificationsEnabled() { return false; }

    public void createNotificationChannel(NotificationChannel channel) {
        if (channel != null) channels.add(channel);
    }

    public void createNotificationChannels(List<NotificationChannel> channels) {
        if (channels != null) this.channels.addAll(channels);
    }

    public void deleteNotificationChannel(String channelId) { }

    public NotificationChannel getNotificationChannel(String channelId) {
        for (NotificationChannel channel : channels) {
            if (channel.getId().equals(channelId)) return channel;
        }
        return null;
    }

    public List<NotificationChannel> getNotificationChannels() {
        return channels;
    }

    public int getImportance() { return IMPORTANCE_UNSPECIFIED; }

    public int getCurrentInterruptionFilter() { return 1; }

    public void createNotificationChannelGroup(NotificationChannelGroup group) {
        if (group != null) channelGroups.add(group);
    }

    public void createNotificationChannelGroups(List<NotificationChannelGroup> groups) {
        if (groups != null) channelGroups.addAll(groups);
    }

    public void deleteNotificationChannelGroup(String groupId) {
        if (groupId != null) channelGroups.removeIf(g -> groupId.equals(g.getId()));
    }

    public List<NotificationChannelGroup> getNotificationChannelGroups() {
        return channelGroups;
    }

    public StatusBarNotification[] getActiveNotifications() {
        return new StatusBarNotification[0];
    }
}
