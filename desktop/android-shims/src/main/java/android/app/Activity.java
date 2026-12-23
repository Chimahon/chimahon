package android.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * Desktop Android runtime leaf: the Activity surface that library code
 * references (type signatures, lifecycle owners). Real screens are hosted by
 * Compose Desktop; no Android activity lifecycle runs.
 */
public class Activity extends Context {

    public static final int RESULT_CANCELED = 0;
    public static final int RESULT_OK = -1;
    public static final int RESULT_FIRST_USER = 1;
    public static final int OVERRIDE_TRANSITION_OPEN = 0;
    public static final int OVERRIDE_TRANSITION_CLOSE = 1;

    private int requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;

    public Activity() {
        super();
    }

    protected void attachBaseContext(Context newBase) { }

    public void onCreate(Bundle savedInstanceState) { }

    public void onStart() { }

    public void onResume() { }

    public void onPause() { }

    public void onStop() { }

    public void onDestroy() { }

    public void onSaveInstanceState(Bundle outState) { }

    public void onRestoreInstanceState(Bundle savedInstanceState) { }

    public void onBackPressed() { }

    protected void onActivityResult(int requestCode, int resultCode, Intent data) { }

    public void onWindowFocusChanged(boolean hasFocus) { }

    public void recreate() { }

    public boolean dispatchTouchEvent(android.view.MotionEvent ev) { return false; }

    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) { return false; }

    public boolean onKeyUp(int keyCode, android.view.KeyEvent event) { return false; }

    public void onProvideAssistContent(android.app.assist.AssistContent outContent) { }

    public boolean onCreateOptionsMenu(android.view.Menu menu) { return false; }

    public android.view.MenuInflater getMenuInflater() { return new android.view.MenuInflater(this); }

    public void invalidateOptionsMenu() { }

    public android.view.LayoutInflater getLayoutInflater() { return android.view.LayoutInflater.from(this); }

    public android.view.WindowManager getWindowManager() {
        return (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
    }

    public Intent getIntent() {
        return new Intent();
    }

    public void setIntent(Intent intent) { }

    public void setContentView(int layoutResID) { }

    public void setResult(int resultCode) { }

    public void setResult(int resultCode, Intent data) { }

    public void runOnUiThread(Runnable action) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            javax.swing.SwingUtilities.invokeLater(action);
        }
    }

    public void finish() { }

    public void finishAffinity() { }

    public void finishAndRemoveTask() { }

    public boolean moveTaskToBack(boolean nonRoot) { return false; }

    public boolean isTaskRoot() { return true; }

    public boolean isChangingConfigurations() { return false; }

    public boolean isFinishing() {
        return false;
    }

    public boolean isDestroyed() {
        return false;
    }

    public void setFinishOnTouchOutside(boolean finish) { }

    public void overridePendingTransition(int enterAnim, int exitAnim) { }

    public void overrideActivityTransition(int overrideType, int enterAnim, int exitAnim) { }

    public void overrideActivityTransition(int overrideType, int enterAnim, int exitAnim, int backgroundColor) { }

    public int getRequestedOrientation() { return requestedOrientation; }

    public void setRequestedOrientation(int requestedOrientation) { this.requestedOrientation = requestedOrientation; }

    public boolean isInPictureInPictureMode() { return false; }

    public boolean enterPictureInPictureMode(PictureInPictureParams params) { return false; }

    public void setPictureInPictureParams(PictureInPictureParams params) { }

    public android.app.Application getApplication() {
        Context context = getApplicationContext();
        return context instanceof android.app.Application ? (android.app.Application) context : null;
    }

    private final android.view.Window window = new android.view.Window();

    public android.view.Window getWindow() {
        return window;
    }

    public void requestPermissions(String[] permissions, int requestCode) { }
}
