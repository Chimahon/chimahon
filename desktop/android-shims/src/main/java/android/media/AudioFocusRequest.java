package android.media;

/** Desktop Android runtime leaf: audio focus request data holder. */
public final class AudioFocusRequest {
    private AudioFocusRequest() { }

    public static final class Builder {
        public Builder(int focusGain) { }
        public Builder setAudioAttributes(AudioAttributes attributes) { return this; }
        public Builder setWillPauseWhenDucked(boolean pauseOnDuck) { return this; }
        public Builder setAcceptsDelayedFocusGain(boolean acceptsDelayedFocusGain) { return this; }
        public Builder setOnAudioFocusChangeListener(AudioManager.OnAudioFocusChangeListener listener) { return this; }
        public Builder setOnAudioFocusChangeListener(AudioManager.OnAudioFocusChangeListener listener, android.os.Handler handler) { return this; }
        public AudioFocusRequest build() { return new AudioFocusRequest(); }
    }
}
