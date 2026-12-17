package android.media;

import java.io.FileDescriptor;
import java.io.IOException;

/** Desktop Android runtime leaf: MediaPlayer surface. */
public class MediaPlayer {
    public interface OnPreparedListener {
        void onPrepared(MediaPlayer mp);
    }

    public interface OnCompletionListener {
        void onCompletion(MediaPlayer mp);
    }

    public interface OnErrorListener {
        boolean onError(MediaPlayer mp, int what, int extra);
    }

    private OnPreparedListener preparedListener;
    private OnCompletionListener completionListener;
    private OnErrorListener errorListener;

    public MediaPlayer() { }

    public void setDataSource(String path) throws IOException { }
    public void setDataSource(FileDescriptor fd) throws IOException { }
    public void setOnPreparedListener(OnPreparedListener listener) { this.preparedListener = listener; }
    public void setOnCompletionListener(OnCompletionListener listener) { this.completionListener = listener; }
    public void setOnErrorListener(OnErrorListener listener) { this.errorListener = listener; }
    public void prepareAsync() {
        if (errorListener != null) errorListener.onError(this, 1, 0);
    }
    public void prepare() throws IOException { }
    public void start() { }
    public void pause() { }
    public void stop() { }
    public void reset() { }
    public void release() { }
    public boolean isPlaying() { return false; }
}
