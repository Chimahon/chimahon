package android.content;

/** Desktop Android runtime leaf: base class for package/broadcast receivers. */
public abstract class BroadcastReceiver {

    public abstract void onReceive(Context context, Intent intent);

    public PendingResult goAsync() {
        return new PendingResult();
    }

    public boolean isOrderedBroadcast() {
        return false;
    }

    public String getResultData() {
        return null;
    }

    public int getResultCode() {
        return 0;
    }

    public void setResultCode(int code) { }

    public void setResultData(String data) { }

    public void abortBroadcast() { }

    public static class PendingResult {
        public void finish() { }
    }
}
