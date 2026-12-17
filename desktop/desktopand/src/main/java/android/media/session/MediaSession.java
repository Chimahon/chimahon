package android.media.session;

import android.content.Context;

/** Desktop Android runtime leaf: MediaSession. */
public final class MediaSession {
    public abstract static class Callback {
        public void onPlay() { }
        public void onPause() { }
        public void onStop() { }
        public void onSkipToNext() { }
        public void onSkipToPrevious() { }
        public void onSeekTo(long pos) { }
    }

    private boolean active;

    public MediaSession(Context context, String tag) { }

    public void setCallback(Callback callback) { }
    public void setActive(boolean active) { this.active = active; }
    public boolean isActive() { return active; }
    public void setPlaybackState(PlaybackState state) { }
    public void release() { active = false; }
}
