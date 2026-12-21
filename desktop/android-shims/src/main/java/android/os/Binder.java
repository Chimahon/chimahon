package android.os;

/** Desktop Android runtime leaf: Binder caller identity stubs. */
public class Binder {
    public static int getCallingPid() {
        return Process.myPid();
    }

    public static int getCallingUid() {
        return Process.myUid();
    }
}
