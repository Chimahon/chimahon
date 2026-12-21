package android.app.job;

import android.os.PersistableBundle;

/** Desktop Android runtime leaf: JobInfo carrier. */
public class JobInfo {
    private final int id;
    private final PersistableBundle extras = new PersistableBundle();

    public JobInfo(int id) { this.id = id; }

    public int getId() { return id; }
    public PersistableBundle getExtras() { return extras; }
    public long getIntervalMillis() { return 0L; }
    public boolean isPeriodic() { return false; }
    public boolean isPersisted() { return false; }
}
