package android.content.pm;

import android.content.IntentSender;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Desktop Android runtime leaf: PackageInstaller surface (no-op on desktop). */
public class PackageInstaller {
    public static final String EXTRA_STATUS = "android.content.pm.extra.STATUS";
    public static final String EXTRA_STATUS_MESSAGE = "android.content.pm.extra.STATUS_MESSAGE";
    public static final String EXTRA_SESSION_ID = "android.content.pm.extra.SESSION_ID";
    public static final String EXTRA_PACKAGE_NAME = "android.content.pm.extra.PACKAGE_NAME";
    public static final int STATUS_PENDING_USER_ACTION = -1;
    public static final int STATUS_SUCCESS = 0;
    public static final int STATUS_FAILURE = 1;
    public static final int STATUS_FAILURE_BLOCKED = 2;
    public static final int STATUS_FAILURE_ABORTED = 3;
    public static final int STATUS_FAILURE_INVALID = 4;
    public static final int STATUS_FAILURE_CONFLICT = 5;
    public static final int STATUS_FAILURE_STORAGE = 6;
    public static final int STATUS_FAILURE_INCOMPATIBLE = 7;
    public static final int PACKAGE_SOURCE_OTHER = 1;
    public static final int PACKAGE_SOURCE_STORE = 2;
    public static final int PACKAGE_SOURCE_LOCAL_FILE = 3;
    public static final int PACKAGE_SOURCE_DOWNLOADED_FILE = 4;

    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    public int createSession(SessionParams params) throws IOException {
        return NEXT_ID.getAndIncrement();
    }

    public Session openSession(int sessionId) throws IOException {
        return new Session(sessionId);
    }

    public void abandonSession(int sessionId) { }

    public SessionInfo getSessionInfo(int sessionId) { return null; }

    public List<SessionInfo> getMySessions() { return Collections.emptyList(); }

    public void uninstall(String packageName, IntentSender statusReceiver) { }

    public static class SessionParams {
        public static final int MODE_FULL_INSTALL = 1;
        public static final int MODE_INHERIT_EXISTING = 2;
        public static final int USER_ACTION_UNSPECIFIED = 0;
        public static final int USER_ACTION_REQUIRED = 1;
        public static final int USER_ACTION_NOT_REQUIRED = 2;

        public SessionParams(int mode) { }
        public void setAppPackageName(String appPackageName) { }
        public void setSize(long sizeBytes) { }
        public void setInstallerPackageName(String installerPackageName) { }
        public void setRequireUserAction(int requireUserAction) { }
        public void setPackageSource(int packageSource) { }
    }

    public static class SessionInfo {
        public int getSessionId() { return 0; }
        public String getAppPackageName() { return null; }
    }

    public static class Session implements Closeable {
        private final int id;

        Session(int id) { this.id = id; }

        public OutputStream openWrite(String name, long offsetBytes, long lengthBytes) throws IOException {
            return new ByteArrayOutputStream();
        }

        public void fsync(OutputStream out) throws IOException {
            if (out != null) out.flush();
        }

        public void commit(IntentSender statusReceiver) { }

        public void abandon() { }

        @Override
        public void close() { }
    }
}
