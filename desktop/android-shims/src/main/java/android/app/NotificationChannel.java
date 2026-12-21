package android.app;

/** Desktop Android runtime leaf: notification channel description. */
public class NotificationChannel {
    private final String id;
    private final CharSequence name;
    private final int importance;
    private String description;
    private String group;
    private boolean showBadge = true;

    public NotificationChannel(String id, CharSequence name, int importance) {
        this.id = id;
        this.name = name;
        this.importance = importance;
    }

    public String getId() { return id; }
    public CharSequence getName() { return name; }
    public int getImportance() { return importance; }
    public void setDescription(String description) { this.description = description; }
    public String getDescription() { return description; }
    public void setGroup(String groupId) { this.group = groupId; }
    public String getGroup() { return group; }
    public void setShowBadge(boolean showBadge) { this.showBadge = showBadge; }
    public boolean canShowBadge() { return showBadge; }
    public void enableVibration(boolean vibration) { }
    public void setSound(android.net.Uri sound, android.media.AudioAttributes audioAttributes) { }
    public void setLights(int color, int onMs, int offMs) { }
    public void setBypassDnd(boolean bypassDnd) { }
    public void setLockscreenVisibility(int lockscreenVisibility) { }
}
