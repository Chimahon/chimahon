package desktop.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.ProgressUpdater
import androidx.work.WorkContinuation
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkRequest
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import desktopand.DesktopApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.minutes

/**
 * In-process JVM [WorkManager] runtime so real Mihon jobs (`DownloadJob`,
 * `LibraryUpdateJob`, `OcrJob`, etc.) execute directly on desktop without
 * Android's `WorkManagerInitializer`, Room, or `JobScheduler`.
 */
class DesktopWorkManager private constructor(
    private val appContext: Context,
) : DesktopWorkManagerBase() {

    private data class WorkEntry(
        val id: UUID,
        val workerClassName: String,
        val uniqueName: String?,
        val tags: Set<String>,
        val input: Data,
        val constraints: androidx.work.Constraints,
        val state: WorkInfo.State,
        val output: Data = Data.EMPTY,
        val progress: Data = Data.EMPTY,
        val job: Job? = null,
    ) {
        fun toWorkInfo(): WorkInfo = WorkInfo(
            id = id,
            state = state,
            tags = tags,
            outputData = output,
            progress = progress,
            runAttemptCount = 0,
            generation = 0,
            constraints = constraints,
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bgExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "desktop-work").apply { isDaemon = true }
    }
    private val taskExecutor = WorkManagerTaskExecutor(bgExecutor)
    private val workerFactory = object : WorkerFactory() {
        override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
        ): ListenableWorker? = null
    }
    private val entries = ConcurrentHashMap<UUID, WorkEntry>()
    private val stateVersion = MutableStateFlow(0L)
    private val lastCancelAll = MutableLiveData(0L)

    /** Last run of each unique periodic work, so that intervals continue after a restart. */
    private val periodicRuns = appContext.getSharedPreferences("periodic_work", Context.MODE_PRIVATE)

    private fun notifyChanged() {
        stateVersion.value = stateVersion.value + 1L
    }
    override val configuration: Configuration by lazy { Configuration.Builder().build() }

    override fun enqueue(requests: List<WorkRequest>): Operation {
        requests.forEach { launchRequest(it, uniqueName = null) }
        return completedOperation()
    }

    override fun beginWith(requests: List<OneTimeWorkRequest>): WorkContinuation =
        DesktopWorkContinuation(requests, uniqueName = null, policy = ExistingWorkPolicy.KEEP)

    override fun beginUniqueWork(
        uniqueWorkName: String,
        existingWorkPolicy: ExistingWorkPolicy,
        requests: List<OneTimeWorkRequest>,
    ): WorkContinuation = DesktopWorkContinuation(requests, uniqueWorkName, existingWorkPolicy)

    override fun enqueueUniqueWork(
        uniqueWorkName: String,
        existingWorkPolicy: ExistingWorkPolicy,
        requests: List<OneTimeWorkRequest>,
    ): Operation {
        if (existingWorkPolicy == ExistingWorkPolicy.KEEP &&
            entries.values.any { it.uniqueName == uniqueWorkName && !it.state.isFinished }
        ) {
            return completedOperation()
        }
        if (existingWorkPolicy == ExistingWorkPolicy.REPLACE) {
            cancelUniqueInternal(uniqueWorkName)
        }
        requests.forEach { launchRequest(it, uniqueName = uniqueWorkName) }
        return completedOperation()
    }

    override fun enqueueUniquePeriodicWork(
        uniqueWorkName: String,
        existingPeriodicWorkPolicy: ExistingPeriodicWorkPolicy,
        request: PeriodicWorkRequest,
    ): Operation {
        if (existingPeriodicWorkPolicy == ExistingPeriodicWorkPolicy.KEEP &&
            entries.values.any { it.uniqueName == uniqueWorkName && !it.state.isFinished }
        ) {
            return completedOperation()
        }
        cancelUniqueInternal(uniqueWorkName)
        launchWork(request, uniqueWorkName, WorkInfo.State.ENQUEUED) {
            if (uniqueWorkName !in periodicRuns) {
                periodicRuns.edit { putLong(uniqueWorkName, System.currentTimeMillis()) }
            }
            while (true) {
                val nextRun = periodicRuns.getLong(uniqueWorkName, 0L) + request.workSpec.intervalDuration
                // By wall clock, since a delay does not advance while the computer sleeps.
                while (System.currentTimeMillis() < nextRun) delay(1.minutes)
                periodicRuns.edit { putLong(uniqueWorkName, System.currentTimeMillis()) }
                setState(request.id, WorkInfo.State.RUNNING)
                runWorker(request)
                ensureActive()
                setState(request.id, WorkInfo.State.ENQUEUED)
            }
        }
        return completedOperation()
    }

    override fun cancelWorkById(id: UUID): Operation {
        entries[id]?.let { entry ->
            entry.job?.cancel()
            entries[id] = entry.copy(state = WorkInfo.State.CANCELLED, job = null)
            notifyChanged()
        }
        return completedOperation()
    }

    override fun cancelAllWorkByTag(tag: String): Operation {
        var changed = false
        entries.values.filter { tag in it.tags && !it.state.isFinished }.forEach { entry ->
            entry.job?.cancel()
            entries[entry.id] = entry.copy(state = WorkInfo.State.CANCELLED, job = null)
            changed = true
        }
        if (changed) notifyChanged()
        return completedOperation()
    }

    override fun cancelUniqueWork(uniqueWorkName: String): Operation {
        cancelUniqueInternal(uniqueWorkName)
        periodicRuns.edit { remove(uniqueWorkName) }
        return completedOperation()
    }

    override fun cancelAllWork(): Operation {
        entries.values.filter { !it.state.isFinished }.forEach { entry ->
            entry.job?.cancel()
            entries[entry.id] = entry.copy(state = WorkInfo.State.CANCELLED, job = null)
        }
        lastCancelAll.postValue(System.currentTimeMillis())
        notifyChanged()
        return completedOperation()
    }

    override fun createCancelPendingIntent(id: UUID): PendingIntent =
        PendingIntent.getBroadcast(appContext, id.hashCode(), Intent("desktop.work.CANCEL"), 0)

    override fun pruneWork(): Operation {
        var changed = false
        entries.values.filter { it.state.isFinished }.forEach {
            if (entries.remove(it.id) != null) changed = true
        }
        if (changed) notifyChanged()
        return completedOperation()
    }

    override fun getLastCancelAllTimeMillisLiveData(): LiveData<Long> = lastCancelAll

    override fun getLastCancelAllTimeMillis(): ListenableFuture<Long> =
        Futures.immediateFuture(lastCancelAll.value ?: 0L)

    override fun getWorkInfoByIdLiveData(id: UUID): LiveData<WorkInfo?> =
        flowToLiveData(getWorkInfoByIdFlow(id), entries[id]?.toWorkInfo())

    override fun getWorkInfoByIdFlow(id: UUID): Flow<WorkInfo?> =
        stateVersion.map { entries[id]?.toWorkInfo() }

    override fun getWorkInfoById(id: UUID): ListenableFuture<WorkInfo?> =
        Futures.immediateFuture(entries[id]?.toWorkInfo())

    override fun getWorkInfosByTagLiveData(tag: String): LiveData<List<WorkInfo>> =
        flowToLiveData(getWorkInfosByTagFlow(tag), snapshotByTag(tag))

    override fun getWorkInfosByTagFlow(tag: String): Flow<List<WorkInfo>> =
        stateVersion.map { snapshotByTag(tag) }

    override fun getWorkInfosByTag(tag: String): ListenableFuture<List<WorkInfo>> =
        Futures.immediateFuture(snapshotByTag(tag))

    override fun getWorkInfosForUniqueWorkLiveData(uniqueWorkName: String): LiveData<List<WorkInfo>> =
        flowToLiveData(getWorkInfosForUniqueWorkFlow(uniqueWorkName), snapshotByUnique(uniqueWorkName))

    override fun getWorkInfosForUniqueWorkFlow(uniqueWorkName: String): Flow<List<WorkInfo>> =
        stateVersion.map { snapshotByUnique(uniqueWorkName) }

    override fun getWorkInfosForUniqueWork(uniqueWorkName: String): ListenableFuture<List<WorkInfo>> =
        Futures.immediateFuture(snapshotByUnique(uniqueWorkName))

    override fun getWorkInfosLiveData(workQuery: WorkQuery): LiveData<List<WorkInfo>> =
        flowToLiveData(getWorkInfosFlow(workQuery), snapshotByQuery(workQuery))

    override fun getWorkInfosFlow(workQuery: WorkQuery): Flow<List<WorkInfo>> =
        stateVersion.map { snapshotByQuery(workQuery) }

    override fun getWorkInfos(workQuery: WorkQuery): ListenableFuture<List<WorkInfo>> =
        Futures.immediateFuture(snapshotByQuery(workQuery))

    override fun updateWork(request: WorkRequest): ListenableFuture<UpdateResult> =
        Futures.immediateFuture(UpdateResult.NOT_APPLIED)

    private fun cancelUniqueInternal(uniqueWorkName: String) {
        var changed = false
        entries.values.filter { it.uniqueName == uniqueWorkName && !it.state.isFinished }.forEach { entry ->
            entry.job?.cancel()
            entries[entry.id] = entry.copy(state = WorkInfo.State.CANCELLED, job = null)
            changed = true
        }
        if (changed) notifyChanged()
    }

    private fun setState(id: UUID, state: WorkInfo.State) {
        entries[id]?.let { entries[id] = it.copy(state = state) }
        notifyChanged()
    }

    private fun launchRequest(request: WorkRequest, uniqueName: String?) =
        launchWork(request, uniqueName, WorkInfo.State.RUNNING) { runWorker(request) }

    private fun launchWork(
        request: WorkRequest,
        uniqueName: String?,
        state: WorkInfo.State,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        val spec = request.workSpec
        val id = request.id
        entries[id] = WorkEntry(
            id = id,
            workerClassName = spec.workerClassName,
            uniqueName = uniqueName,
            tags = request.tags,
            input = spec.input,
            constraints = spec.constraints,
            state = state,
        )
        notifyChanged()

        val job = scope.launch(block = block)
        entries[id]?.let { cur ->
            if (!cur.state.isFinished) {
                entries[id] = cur.copy(job = job)
            }
        }
    }

    private suspend fun runWorker(request: WorkRequest) {
        val spec = request.workSpec
        val id = request.id
        val progressUpdater = ProgressUpdater { _, workId, data ->
            entries[workId]?.let { cur ->
                entries[workId] = cur.copy(progress = data)
                notifyChanged()
            }
            Futures.immediateFuture<Void?>(null)
        }
        val foregroundUpdater = ForegroundUpdater { _, _, _: ForegroundInfo ->
            Futures.immediateFuture<Void?>(null)
        }
        val params = WorkerParameters(
            id,
            spec.input,
            request.tags,
            WorkerParameters.RuntimeExtras(),
            0,
            0,
            bgExecutor,
            Dispatchers.IO,
            taskExecutor,
            workerFactory,
            progressUpdater,
            foregroundUpdater,
        )
        var worker: ListenableWorker? = null
        try {
            worker = workerFactory.createWorkerWithDefaultFallback(appContext, spec.workerClassName, params)
            val result = if (worker is androidx.work.CoroutineWorker) {
                worker.doWork()
            } else {
                worker.startWork().get()
            }
            val current = entries[id] ?: return
            if (!current.state.isFinished) {
                val finalState = when (result) {
                    is ListenableWorker.Result.Success -> WorkInfo.State.SUCCEEDED
                    is ListenableWorker.Result.Failure -> WorkInfo.State.FAILED
                    else -> WorkInfo.State.CANCELLED
                }
                entries[id] = current.copy(
                    state = finalState,
                    output = result.outputData,
                )
                notifyChanged()
            }
        } catch (_: CancellationException) {
            worker?.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP)
            entries[id]?.let { cur ->
                if (!cur.state.isFinished) {
                    entries[id] = cur.copy(state = WorkInfo.State.CANCELLED, job = null)
                    notifyChanged()
                }
            }
        } catch (t: Throwable) {
            logcat(LogPriority.ERROR, t) { "DesktopWorkManager worker failed: ${spec.workerClassName}" }
            entries[id]?.let { cur ->
                entries[id] = cur.copy(state = WorkInfo.State.FAILED)
                notifyChanged()
            }
        }
    }

    private fun snapshotByTag(tag: String): List<WorkInfo> =
        entries.values.filter { tag in it.tags }.map { it.toWorkInfo() }

    private fun snapshotByUnique(uniqueWorkName: String): List<WorkInfo> =
        entries.values.filter { it.uniqueName == uniqueWorkName }.map { it.toWorkInfo() }

    private fun snapshotByQuery(query: WorkQuery): List<WorkInfo> =
        entries.values.filter { e ->
            (query.ids.isEmpty() || e.id in query.ids) &&
                (query.uniqueWorkNames.isEmpty() || e.uniqueName in query.uniqueWorkNames) &&
                (query.tags.isEmpty() || query.tags.any { it in e.tags }) &&
                (query.states.isEmpty() || e.state in query.states)
        }.map { it.toWorkInfo() }

    private fun <T> flowToLiveData(flow: Flow<T>, initial: T): LiveData<T> {
        val live = MutableLiveData<T>(initial)
        scope.launch {
            flow.collect { value -> live.postValue(value) }
        }
        return live
    }

    private fun completedOperation(): Operation = object : Operation {
        private val live = MutableLiveData<Operation.State>(Operation.SUCCESS)
        override fun getState(): LiveData<Operation.State> = live
        override fun getResult(): ListenableFuture<Operation.State.SUCCESS> =
            Futures.immediateFuture(Operation.SUCCESS)
    }

    private inner class DesktopWorkContinuation(
        private val requests: List<OneTimeWorkRequest>,
        private val uniqueName: String?,
        private val policy: ExistingWorkPolicy,
    ) : WorkContinuation() {
        override fun then(work: List<OneTimeWorkRequest>): WorkContinuation =
            DesktopWorkContinuation(requests + work, uniqueName, policy)

        override fun getWorkInfosLiveData(): LiveData<List<WorkInfo>> =
            MutableLiveData(requests.map { it.id }.mapNotNull { entries[it]?.toWorkInfo() })

        override fun getWorkInfos(): ListenableFuture<List<WorkInfo>> =
            Futures.immediateFuture(requests.map { it.id }.mapNotNull { entries[it]?.toWorkInfo() })

        override fun enqueue(): Operation = if (uniqueName != null) {
            enqueueUniqueWork(uniqueName, policy, requests)
        } else {
            enqueue(requests)
        }

        override fun combineInternal(continuations: List<WorkContinuation>): WorkContinuation = this
    }

    companion object {
        @Volatile
        private var instance: DesktopWorkManager? = null

        @JvmStatic
        fun getInstance(context: Context?): WorkManager {
            val existing = instance
            if (existing != null) return existing
            return synchronized(this) {
                instance ?: DesktopWorkManager(context?.applicationContext ?: DesktopApplication()).also {
                    instance = it
                }
            }
        }
    }
}
