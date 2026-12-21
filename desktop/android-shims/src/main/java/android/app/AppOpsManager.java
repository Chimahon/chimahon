package android.app;

/** Desktop Android runtime leaf: AppOpsManager permissive stub for PermissionChecker. */
public class AppOpsManager {
    public static final int MODE_ALLOWED = 0;
    public static final int MODE_IGNORED = 1;
    public static final int MODE_ERRORED = 2;
    public static final int MODE_DEFAULT = 3;

    public static String permissionToOp(String permission) {
        return permission;
    }

    public int checkOpNoThrow(String op, int uid, String packageName) {
        return MODE_ALLOWED;
    }

    public int noteOp(String op, int uid, String packageName) {
        return MODE_ALLOWED;
    }

    public int noteOpNoThrow(String op, int uid, String packageName) {
        return MODE_ALLOWED;
    }

    public int noteProxyOp(String op, String proxiedPackageName) {
        return MODE_ALLOWED;
    }

    public int noteProxyOpNoThrow(String op, String proxiedPackageName) {
        return MODE_ALLOWED;
    }
}
