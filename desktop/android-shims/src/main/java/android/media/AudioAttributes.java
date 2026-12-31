package android.media;

/** Desktop Android runtime leaf. */
public class AudioAttributes {
    public static final int USAGE_NOTIFICATION = 5;
    public static final int CONTENT_TYPE_SONIFICATION = 4;

    public static class Builder {
        public Builder setUsage(int usage) { return this; }
        public Builder setContentType(int contentType) { return this; }
        public AudioAttributes build() { return new AudioAttributes(); }
    }
}
