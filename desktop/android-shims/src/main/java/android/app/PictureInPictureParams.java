package android.app;

import android.graphics.Rect;
import android.util.Rational;
import java.util.List;

/** Desktop Android runtime leaf: PictureInPictureParams + Builder. */
public final class PictureInPictureParams {
    private PictureInPictureParams() { }

    public static class Builder {
        public Builder() { }
        public Builder setAspectRatio(Rational aspectRatio) { return this; }
        public Builder setActions(List<RemoteAction> actions) { return this; }
        public Builder setSourceRectHint(Rect launchBounds) { return this; }
        public Builder setAutoEnterEnabled(boolean autoEnterEnabled) { return this; }
        public Builder setSeamlessResizeEnabled(boolean seamlessResizeEnabled) { return this; }
        public Builder setTitle(CharSequence title) { return this; }
        public Builder setSubtitle(CharSequence subtitle) { return this; }
        public PictureInPictureParams build() { return new PictureInPictureParams(); }
    }
}
