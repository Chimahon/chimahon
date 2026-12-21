package android.app;

import android.graphics.drawable.Icon;

/** Desktop Android runtime leaf: RemoteAction carrier. */
public final class RemoteAction {
    private final Icon icon;
    private final CharSequence title;
    private final CharSequence contentDescription;
    private final PendingIntent actionIntent;
    private boolean enabled = true;

    public RemoteAction(Icon icon, CharSequence title, CharSequence contentDescription, PendingIntent intent) {
        this.icon = icon;
        this.title = title;
        this.contentDescription = contentDescription;
        this.actionIntent = intent;
    }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isEnabled() { return enabled; }
    public Icon getIcon() { return icon; }
    public CharSequence getTitle() { return title; }
    public CharSequence getContentDescription() { return contentDescription; }
    public PendingIntent getActionIntent() { return actionIntent; }
}
