package android.view;

import android.content.Context;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: SurfaceView base class (supertype of BaseMPVView/AniyomiMPVView). */
public class SurfaceView extends View {
    private final SurfaceHolder holder = new SurfaceHolder() {
        private final Surface surface = new Surface();
        @Override public void addCallback(Callback callback) { }
        @Override public void removeCallback(Callback callback) { }
        @Override public Surface getSurface() { return surface; }
        @Override public boolean isCreating() { return false; }
        @Override public void setKeepScreenOn(boolean screenOn) { SurfaceView.this.setKeepScreenOn(screenOn); }
    };

    public SurfaceView(Context context) { super(context); }
    public SurfaceView(Context context, AttributeSet attrs) { super(context, attrs); }
    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public SurfaceHolder getHolder() { return holder; }
    public void setZOrderOnTop(boolean onTop) { }
    public void setZOrderMediaOverlay(boolean isMediaOverlay) { }
}
