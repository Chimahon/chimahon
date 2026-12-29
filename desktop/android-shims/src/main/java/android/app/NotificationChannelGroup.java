package android.app;

import java.util.Collections;
import java.util.List;

/** Desktop Android runtime leaf: notification channel group value holder. */
public class NotificationChannelGroup {
    private final String id;
    private final CharSequence name;
    private String description;

    public NotificationChannelGroup(String id, CharSequence name) {
        this.id = id;
        this.name = name;
    }

    public String getId() { return id; }
    public CharSequence getName() { return name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public List<NotificationChannel> getChannels() { return Collections.emptyList(); }
    public boolean isBlocked() { return false; }
}
