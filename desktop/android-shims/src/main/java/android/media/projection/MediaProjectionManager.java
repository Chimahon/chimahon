package android.media.projection;

import android.content.Intent;

/** Desktop Android runtime leaf: MediaProjectionManager. */
public final class MediaProjectionManager {
    public Intent createScreenCaptureIntent() { return new Intent(); }
    public Intent createScreenCaptureIntent(MediaProjectionConfig config) { return new Intent(); }
    public MediaProjection getMediaProjection(int resultCode, Intent resultData) { return null; }
}
