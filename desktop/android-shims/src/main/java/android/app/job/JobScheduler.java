package android.app.job;

import java.util.Collections;
import java.util.List;

/** Desktop Android runtime leaf: JobScheduler (WorkManager runs jobs on desktop). */
public class JobScheduler {
    public List<JobInfo> getAllPendingJobs() { return Collections.emptyList(); }
    public void cancel(int jobId) { }
    public void cancelAll() { }
}
