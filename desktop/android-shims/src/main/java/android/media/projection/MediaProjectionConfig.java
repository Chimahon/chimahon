package android.media.projection;

/** Desktop Android runtime leaf: MediaProjectionConfig. */
public final class MediaProjectionConfig {
    private MediaProjectionConfig() { }

    public static MediaProjectionConfig createConfigForUserChoice() {
        return new MediaProjectionConfig();
    }

    public static MediaProjectionConfig createConfigForDefaultDisplay() {
        return new MediaProjectionConfig();
    }
}
