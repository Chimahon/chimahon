package android.media.session;

/** Desktop Android runtime leaf: PlaybackState + Builder. */
public final class PlaybackState {
    public static final int STATE_NONE = 0;
    public static final int STATE_STOPPED = 1;
    public static final int STATE_PAUSED = 2;
    public static final int STATE_PLAYING = 3;
    public static final long ACTION_STOP = 1L << 0;
    public static final long ACTION_PAUSE = 1L << 1;
    public static final long ACTION_PLAY = 1L << 2;
    public static final long ACTION_REWIND = 1L << 3;
    public static final long ACTION_SKIP_TO_PREVIOUS = 1L << 4;
    public static final long ACTION_SKIP_TO_NEXT = 1L << 5;
    public static final long ACTION_FAST_FORWARD = 1L << 6;
    public static final long ACTION_PLAY_PAUSE = 1L << 9;

    private PlaybackState() { }

    public static final class Builder {
        public Builder() { }
        public Builder setActions(long actions) { return this; }
        public Builder setState(int state, long position, float playbackSpeed) { return this; }
        public PlaybackState build() { return new PlaybackState(); }
    }
}
