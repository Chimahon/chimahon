package android.app;

import android.content.Context;
import android.content.LocusId;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Bundle;
import android.widget.RemoteViews;

/** Desktop Android runtime leaf: Notification and Builder for NotificationCompat. */
public class Notification {
    public static final int FLAG_ONGOING_EVENT = 0x00000002;
    public static final AudioAttributes AUDIO_ATTRIBUTES_DEFAULT = new AudioAttributes.Builder().build();

    // Declare the nested types so Kotlin can resolve grafted SDK methods.
    public abstract static class Style {}
    public static class MediaStyle extends Style {}

    public static class Action {
        public int icon;
        public CharSequence title;
        public PendingIntent actionIntent;
        public Bundle extras = new Bundle();

        public Action() {}

        public Action(int icon, CharSequence title, PendingIntent intent) {
            this.icon = icon;
            this.title = title;
            this.actionIntent = intent;
        }

        public static class Builder {
            private final Action action = new Action();

            public Builder(int icon, CharSequence title, PendingIntent intent) {
                action.icon = icon;
                action.title = title;
                action.actionIntent = intent;
            }

            public Builder(Icon icon, CharSequence title, PendingIntent intent) {
                action.title = title;
                action.actionIntent = intent;
            }

            public Builder addRemoteInput(RemoteInput remoteInput) { return this; }
            public Builder setAllowGeneratedReplies(boolean allowGeneratedReplies) { return this; }
            public Builder setSemanticAction(int semanticAction) { return this; }
            public Builder setContextual(boolean isContextual) { return this; }
            public Builder setAuthenticationRequired(boolean authenticationRequired) { return this; }
            public Builder addExtras(Bundle extras) {
                if (extras != null) action.extras.putAll(extras);
                return this;
            }
            public Action build() { return action; }
        }
    }

    public static final class BubbleMetadata {
        public static final class Builder {
            public BubbleMetadata build() { return new BubbleMetadata(); }
        }
    }

    public static class BigTextStyle {
        private final Builder builder;

        public BigTextStyle(Builder builder) { this.builder = builder; }

        public BigTextStyle bigText(CharSequence text) {
            builder.n.extras.putCharSequence("android.bigText", text);
            return this;
        }
        public BigTextStyle setBigContentTitle(CharSequence title) { return this; }
        public BigTextStyle setSummaryText(CharSequence text) { return this; }
    }

    public static class BigPictureStyle {
        public BigPictureStyle(Builder builder) { }

        public BigPictureStyle bigPicture(Bitmap picture) { return this; }
        public BigPictureStyle bigPicture(Icon picture) { return this; }
        public BigPictureStyle bigLargeIcon(Bitmap icon) { return this; }
        public BigPictureStyle bigLargeIcon(Icon icon) { return this; }
        public BigPictureStyle setBigContentTitle(CharSequence title) { return this; }
        public BigPictureStyle setSummaryText(CharSequence text) { return this; }
        public BigPictureStyle setContentDescription(CharSequence description) { return this; }
        public BigPictureStyle showBigPictureWhenCollapsed(boolean show) { return this; }
    }

    public int icon;
    public int iconLevel;
    public int number;
    public CharSequence tickerText;
    public long when;
    public int flags;
    public int defaults;
    public int priority;
    public int color;
    public int visibility;
    public int audioStreamType = -1;
    public AudioAttributes audioAttributes;
    public Uri sound;
    public long[] vibrate;
    public int ledARGB;
    public int ledOnMS;
    public int ledOffMS;
    public Bitmap largeIcon;
    public PendingIntent contentIntent;
    public PendingIntent deleteIntent;
    public PendingIntent fullScreenIntent;
    public RemoteViews contentView;
    public RemoteViews bigContentView;
    public RemoteViews headsUpContentView;
    public RemoteViews tickerView;
    public Notification publicVersion;
    public String category;
    public String groupKey;
    public String sortKey;
    public Action[] actions;
    public Bundle extras = new Bundle();

    public String getGroup() { return groupKey; }
    public String getSortKey() { return sortKey; }
    public Icon getSmallIcon() { return null; }
    public Icon getLargeIcon() { return null; }

    public static class Builder {
        private final Notification n = new Notification();
        private final java.util.List<Action> actionList = new java.util.ArrayList<>();

        public Builder(Context context) {}
        public Builder(Context context, String channelId) {}

        public Builder setWhen(long when) { n.when = when; return this; }
        public Builder setShowWhen(boolean show) { return this; }
        public Builder setUsesChronometer(boolean b) { return this; }
        public Builder setSmallIcon(int icon) { n.icon = icon; return this; }
        public Builder setSmallIcon(int icon, int level) { n.icon = icon; n.iconLevel = level; return this; }
        public Builder setSmallIcon(Icon icon) { return this; }
        public Builder setContentTitle(CharSequence title) { n.extras.putCharSequence("android.title", title); return this; }
        public Builder setContentText(CharSequence text) { n.extras.putCharSequence("android.text", text); return this; }
        public Builder setSubText(CharSequence text) { n.extras.putCharSequence("android.subText", text); return this; }
        public Builder setSettingsText(CharSequence text) { return this; }
        public Builder setContentInfo(CharSequence info) { return this; }
        public Builder setRemoteInputHistory(CharSequence[] text) { return this; }
        public Builder setNumber(int number) { n.number = number; return this; }
        public Builder setProgress(int max, int progress, boolean indeterminate) {
            n.extras.putInt("android.progressMax", max);
            n.extras.putInt("android.progress", progress);
            n.extras.putBoolean("android.progressIndeterminate", indeterminate);
            return this;
        }
        public Builder setContent(RemoteViews views) { n.contentView = views; return this; }
        public Builder setCustomContentView(RemoteViews views) { n.contentView = views; return this; }
        public Builder setCustomBigContentView(RemoteViews views) { n.bigContentView = views; return this; }
        public Builder setCustomHeadsUpContentView(RemoteViews views) { n.headsUpContentView = views; return this; }
        public Builder setContentIntent(PendingIntent intent) { n.contentIntent = intent; return this; }
        public Builder setDeleteIntent(PendingIntent intent) { n.deleteIntent = intent; return this; }
        public Builder setFullScreenIntent(PendingIntent intent, boolean highPriority) { n.fullScreenIntent = intent; return this; }
        public Builder setTicker(CharSequence tickerText) { n.tickerText = tickerText; return this; }
        public Builder setTicker(CharSequence tickerText, RemoteViews views) { n.tickerText = tickerText; n.tickerView = views; return this; }
        public Builder setLargeIcon(Bitmap b) { n.largeIcon = b; return this; }
        public Builder setLargeIcon(Icon icon) { return this; }
        public Builder setSound(Uri sound) { n.sound = sound; return this; }
        public Builder setSound(Uri sound, AudioAttributes audioAttributes) { n.sound = sound; n.audioAttributes = audioAttributes; return this; }
        public Builder setVibrate(long[] pattern) { n.vibrate = pattern; return this; }
        public Builder setLights(int argb, int onMs, int offMs) { n.ledARGB = argb; n.ledOnMS = onMs; n.ledOffMS = offMs; return this; }
        public Builder setOngoing(boolean ongoing) {
            if (ongoing) n.flags |= FLAG_ONGOING_EVENT;
            else n.flags &= ~FLAG_ONGOING_EVENT;
            return this;
        }
        public Builder setColorized(boolean colorized) { return this; }
        public Builder setOnlyAlertOnce(boolean onlyAlertOnce) { return this; }
        public Builder setAutoCancel(boolean autoCancel) { return this; }
        public Builder setLocalOnly(boolean b) { return this; }
        public Builder setDefaults(int defaults) { n.defaults = defaults; return this; }
        public Builder setPriority(int pri) { n.priority = pri; return this; }
        public Builder setCategory(String category) { n.category = category; return this; }
        public Builder addPerson(String uri) { return this; }
        public Builder addPerson(Person person) { return this; }
        public Builder setGroup(String groupKey) { n.groupKey = groupKey; return this; }
        public Builder setGroupSummary(boolean isGroupSummary) { return this; }
        public Builder setSortKey(String sortKey) { n.sortKey = sortKey; return this; }
        public Builder setExtras(Bundle extras) { if (extras != null) n.extras.putAll(extras); return this; }
        public Builder addAction(Action action) { if (action != null) actionList.add(action); return this; }
        public Builder setColor(int argb) { n.color = argb; return this; }
        public Builder setVisibility(int visibility) { n.visibility = visibility; return this; }
        public Builder setPublicVersion(Notification publicVersion) { n.publicVersion = publicVersion; return this; }
        public Builder setChannelId(String channelId) { return this; }
        public Builder setShortcutId(String shortcutId) { return this; }
        public Builder setLocusId(LocusId locusId) { return this; }
        public Builder setTimeoutAfter(long durationMs) { return this; }
        public Builder setBadgeIconType(int icon) { return this; }
        public Builder setGroupAlertBehavior(int groupAlertBehavior) { return this; }
        public Builder setAllowSystemGeneratedContextualActions(boolean allowed) { return this; }
        public Builder setBubbleMetadata(BubbleMetadata data) { return this; }
        public Builder setForegroundServiceBehavior(int behavior) { return this; }
        public Builder setShortCriticalText(String text) { return this; }

        public Notification build() {
            if (!actionList.isEmpty()) {
                n.actions = actionList.toArray(new Action[0]);
            }
            return n;
        }
    }
}
