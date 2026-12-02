package com.cuscus.ffmpeggui.core.production.render

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RenderJobStatus {
    QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED,

    /**
     * Ended without finishing because the app was stopped (or Android's time limit
     * for background work was reached) while it ran. Never a success: its output may
     * be incomplete. A production render can be retried (it starts again from the
     * beginning); an editor export is exported again from the editor.
     */
    INTERRUPTED,
}

data class RenderJobSnapshot(
    val jobId: RenderJobId,
    val status: RenderJobStatus,
    val engineId: EngineId,
    val progress: EngineProgress? = null,
    val outputUri: String? = null,
    val issues: List<RenderIssue> = emptyList(),
    /** What the job makes: a production render, or an export of the editor. */
    val kind: RenderJobKind = RenderJobKind.PRODUCTION,
    /** What the user sees for it (the project's name); null for older records. */
    val label: String? = null,
    /** 1 for the first run; each retry is a new job with the next number. */
    val attempt: Int = 1,
    /** The failed or cancelled job this one retries. */
    val retryOf: RenderJobId? = null,
    /**
     * Two jobs with the same key may not be queued or running at once (the same
     * output file, the same editor export): a second one is refused, never run twice.
     */
    val dedupeKey: String? = null,
) {
    val isActive: Boolean get() = status == RenderJobStatus.QUEUED || status == RenderJobStatus.RUNNING
}

enum class RenderJobKind { PRODUCTION, EDITOR_EXPORT }

/**
 * Work the queue runs that is not a production plan: an export of the editor.
 * Its [run] exists only in this process; the queue keeps its record (status,
 * progress, errors) like any other job, durable when a store is supplied.
 */
class QueueTask(
    val jobId: RenderJobId,
    val engineId: EngineId,
    val label: String,
    val dedupeKey: String?,
    val run: suspend (onProgress: (EngineProgress) -> Unit) -> RenderExecutionResult,
) {
    fun withJobId(next: RenderJobId): QueueTask = QueueTask(next, engineId, label, dedupeKey, run)
}

/** A job was refused because [existing], with the same dedupe key, is still queued or running. */
class DuplicateRenderJobException(val existing: RenderJobSnapshot) :
    IllegalStateException("Job '${existing.jobId.value}' already makes this (${existing.dedupeKey}); it is ${existing.status.name.lowercase()}.")

/**
 * FIKRADO Studio's one render queue: production renders (RenderPlan) and editor
 * exports (QueueTask) wait in the same line and run one at a time, with one place
 * for status, progress, errors, cancellation and retry.
 *
 * Supply a RenderJobStore to persist plans and snapshots. Call restore() once
 * before accepting new work: production jobs interrupted while RUNNING are
 * re-queued (their plan is stored); editor exports interrupted while queued or
 * running become FAILED "interrupted" (their work cannot outlive the process)
 * and are exported again from the editor.
 */
class RenderQueue(
    private val scope: CoroutineScope,
    private val orchestrator: RenderOrchestrator,
    private val store: RenderJobStore? = null,
) {
    private sealed interface Work { val jobId: RenderJobId }
    private class PlanWork(val plan: RenderPlan) : Work { override val jobId: RenderJobId get() = plan.jobId }
    private class TaskWork(val task: QueueTask) : Work { override val jobId: RenderJobId get() = task.jobId }

    private val mutex = Mutex()
    private val mutableJobs = MutableStateFlow<List<RenderJobSnapshot>>(emptyList())
    private val workerJobs = mutableMapOf<RenderJobId, Job>()
    private val pending = ArrayDeque<Work>()
    /** The work of every job known in this process: what persist and retry need. */
    private val known = mutableMapOf<RenderJobId, Work>()
    private var workerRunning = false

    val jobs: StateFlow<List<RenderJobSnapshot>> = mutableJobs.asStateFlow()

    /**
     * Restores persisted jobs before accepting new work. A job that was RUNNING when
     * the process died is INTERRUPTED: FFmpeg cannot continue a half-written file, so
     * it is never resumed or reported as done; production renders can be retried (from
     * the beginning). Production renders still QUEUED were never started and run again.
     * Editor exports that were queued or running are INTERRUPTED (their work lived
     * only in the stopped process).
     */
    suspend fun restore() {
        mutex.withLock {
            require(mutableJobs.value.isEmpty()) { "Queue restore must run before enqueueing jobs." }
            val restored = store?.loadAll().orEmpty()
            restored.forEach { stored ->
                require(restored.count { it.plan.jobId == stored.plan.jobId } == 1) {
                    "Persistent store contains duplicate job ID '${stored.plan.jobId.value}'."
                }
                val recoveredSnapshot = if (stored.snapshot.status == RenderJobStatus.RUNNING) {
                    stored.snapshot.copy(
                        status = RenderJobStatus.INTERRUPTED,
                        issues = listOf(RenderIssue(
                            INTERRUPTED, "job",
                            "The app was stopped while this render ran. Its file may be incomplete: retry to render it again from the beginning.",
                        )),
                    )
                } else stored.snapshot
                mutableJobs.value = mutableJobs.value + recoveredSnapshot
                known[stored.plan.jobId] = PlanWork(stored.plan)
                if (recoveredSnapshot.status == RenderJobStatus.QUEUED) {
                    pending.addLast(PlanWork(stored.plan))
                }
                if (recoveredSnapshot != stored.snapshot) {
                    store?.save(stored.copy(snapshot = recoveredSnapshot))
                }
            }
            store?.loadTasks().orEmpty()
                .filter { task -> mutableJobs.value.none { it.jobId == task.jobId } }
                .forEach { task ->
                    val recovered = if (task.isActive) {
                        task.copy(
                            status = RenderJobStatus.INTERRUPTED,
                            issues = listOf(RenderIssue(INTERRUPTED, "job", "The app stopped before this export finished. Export it again.")),
                        )
                    } else task
                    mutableJobs.value = mutableJobs.value + recovered
                    if (recovered != task) store?.saveTask(recovered)
                }
            if (pending.isNotEmpty()) startWorkerIfNeeded()
        }
    }

    suspend fun enqueue(plan: RenderPlan): RenderJobSnapshot = enqueue(
        PlanWork(plan),
        RenderJobSnapshot(
            jobId = plan.jobId,
            status = RenderJobStatus.QUEUED,
            engineId = plan.engineId,
            kind = RenderJobKind.PRODUCTION,
            label = plan.project.name,
            dedupeKey = outputKey(plan.output.outputUri),
        ),
    )

    /** Queues an editor export behind whatever is already queued. */
    suspend fun enqueue(task: QueueTask): RenderJobSnapshot = enqueue(
        TaskWork(task),
        RenderJobSnapshot(
            jobId = task.jobId,
            status = RenderJobStatus.QUEUED,
            engineId = task.engineId,
            kind = RenderJobKind.EDITOR_EXPORT,
            label = task.label,
            dedupeKey = task.dedupeKey,
        ),
    )

    private suspend fun enqueue(work: Work, snapshot: RenderJobSnapshot): RenderJobSnapshot {
        mutex.withLock {
            require(mutableJobs.value.none { it.jobId == work.jobId }) {
                "Render job '${work.jobId.value}' is already known to this queue."
            }
            refuseDuplicate(snapshot.dedupeKey)
            known[work.jobId] = work
            save(work, snapshot)
            pending.addLast(work)
            mutableJobs.value = mutableJobs.value + snapshot
            startWorkerIfNeeded()
        }
        return snapshot
    }

    /**
     * Runs failed or cancelled job [jobId] again, as a new job (next [RenderJobSnapshot.attempt],
     * [RenderJobSnapshot.retryOf] set) so the record of the first run stays. Null when it
     * cannot be retried: unknown, not ended in failure or cancellation, or an editor
     * export from an earlier run of the app (its work is gone; export it again).
     */
    suspend fun retry(jobId: RenderJobId): RenderJobSnapshot? {
        mutex.withLock {
            val current = mutableJobs.value.firstOrNull { it.jobId == jobId } ?: return null
            if (current.status != RenderJobStatus.FAILED && current.status != RenderJobStatus.CANCELLED &&
                current.status != RenderJobStatus.INTERRUPTED
            ) return null
            val work = known[jobId] ?: return null
            refuseDuplicate(current.dedupeKey)
            val attempt = current.attempt + 1
            val base = (current.retryOf ?: jobId).value.substringBefore(RETRY_MARK)
            var nextId = RenderJobId("$base$RETRY_MARK$attempt")
            var n = attempt
            while (mutableJobs.value.any { it.jobId == nextId }) nextId = RenderJobId("$base$RETRY_MARK${++n}")
            val next: Work = when (work) {
                is PlanWork -> PlanWork(work.plan.copy(jobId = nextId))
                is TaskWork -> TaskWork(work.task.withJobId(nextId))
            }
            val snapshot = current.copy(
                jobId = nextId,
                status = RenderJobStatus.QUEUED,
                progress = null,
                outputUri = null,
                issues = emptyList(),
                attempt = attempt,
                retryOf = jobId,
            )
            known[nextId] = next
            save(next, snapshot)
            pending.addLast(next)
            mutableJobs.value = mutableJobs.value + snapshot
            startWorkerIfNeeded()
            return snapshot
        }
    }

    suspend fun cancel(jobId: RenderJobId): Boolean {
        val worker: Job?
        mutex.withLock {
            val current = mutableJobs.value.firstOrNull { it.jobId == jobId } ?: return false
            when (current.status) {
                RenderJobStatus.QUEUED -> {
                    pending.removeAll { it.jobId == jobId }
                    update(jobId) { it.copy(status = RenderJobStatus.CANCELLED) }
                    persist(jobId)
                    return true
                }
                RenderJobStatus.RUNNING -> {
                    val candidate = workerJobs[jobId]
                    // Publish the terminal state while holding the queue mutex.
                    // Do not rely on the worker's cancellation handler to make this
                    // observable: a lazy worker may not have entered its body yet,
                    // and cancellation completion can be delayed by adapter cleanup.
                    candidate?.cancel(CancellationException("Render cancelled by request."))
                    update(jobId) { it.copy(status = RenderJobStatus.CANCELLED) }
                    persist(jobId)
                    worker = null
                }
                RenderJobStatus.SUCCEEDED,
                RenderJobStatus.FAILED,
                RenderJobStatus.CANCELLED,
                RenderJobStatus.INTERRUPTED -> return false
            }
        }
        worker?.cancel(CancellationException("Render cancelled by request."))
        return true
    }

    /**
     * Stops running job [jobId] because it cannot go on (Android's time limit for
     * background work): INTERRUPTED with [reason], retryable, never a success.
     * False when it is not running.
     */
    suspend fun interrupt(jobId: RenderJobId, reason: String): Boolean {
        mutex.withLock {
            val current = mutableJobs.value.firstOrNull { it.jobId == jobId } ?: return false
            if (current.status != RenderJobStatus.RUNNING) return false
            workerJobs[jobId]?.cancel(CancellationException(reason))
            update(jobId) { it.copy(status = RenderJobStatus.INTERRUPTED, issues = listOf(RenderIssue(INTERRUPTED, "job", reason))) }
            persist(jobId)
            return true
        }
    }

    suspend fun find(jobId: RenderJobId): RenderJobSnapshot? =
        mutex.withLock { mutableJobs.value.firstOrNull { it.jobId == jobId } }

    private fun refuseDuplicate(key: String?) {
        if (key == null) return
        mutableJobs.value.firstOrNull { it.isActive && it.dedupeKey == key }?.let { throw DuplicateRenderJobException(it) }
    }

    private fun startWorkerIfNeeded() {
        if (workerRunning) return
        workerRunning = true
        scope.launch { drainQueue() }
    }

    private suspend fun execute(work: Work, onProgress: (EngineProgress) -> Unit): RenderExecutionResult = when (work) {
        is PlanWork -> orchestrator.execute(work.plan, onProgress)
        is TaskWork -> try {
            work.task.run(onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RenderExecutionResult(
                engineId = work.task.engineId,
                issues = listOf(RenderIssue("engine_execution_failed", "engineId", failure.message ?: failure.toString())),
            )
        }
    }

    private suspend fun drainQueue() {
        try {
            while (true) {
                val work = mutex.withLock {
                    if (pending.isEmpty()) {
                        workerRunning = false
                        return
                    }
                    pending.removeFirst()
                }

                // Register the lazy job before exposing RUNNING, so cancel()
                // can never observe a running item without its worker handle.
                val worker = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        val result = execute(work) { progress ->
                            scope.launch {
                                mutex.withLock {
                                    val current = mutableJobs.value.firstOrNull { it.jobId == work.jobId }
                                    // A late report never reopens a job that has already ended.
                                    if (current?.status == RenderJobStatus.RUNNING) {
                                        update(work.jobId) { it.copy(progress = progress) }
                                        persist(work.jobId)
                                    }
                                }
                            }
                        }
                        mutex.withLock {
                            val current = mutableJobs.value.first { it.jobId == work.jobId }
                            if (current.status == RenderJobStatus.CANCELLED || current.status == RenderJobStatus.INTERRUPTED) return@withLock
                            val terminal = if (result.isSuccess) {
                                current.copy(
                                    status = RenderJobStatus.SUCCEEDED,
                                    outputUri = result.renderResult?.outputUri,
                                    issues = emptyList(),
                                )
                            } else {
                                current.copy(
                                    status = RenderJobStatus.FAILED,
                                    issues = result.issues.ifEmpty {
                                        listOf(RenderIssue(
                                            result.renderResult?.errorCode ?: "render_failed",
                                            "render",
                                            result.renderResult?.errorMessage ?: "Render did not complete successfully."
                                        ))
                                    },
                                )
                            }
                            // Save the terminal snapshot before StateFlow publishes it to collectors.
                            save(work, terminal)
                            update(work.jobId) { terminal }
                        }
                    } catch (cancelled: CancellationException) {
                        withContext(NonCancellable) {
                            mutex.withLock {
                                val current = mutableJobs.value.firstOrNull { it.jobId == work.jobId }
                                if (current != null && current.status != RenderJobStatus.CANCELLED && current.status != RenderJobStatus.INTERRUPTED) {
                                    update(work.jobId) { it.copy(status = RenderJobStatus.CANCELLED) }
                                    persist(work.jobId)
                                }
                            }
                        }
                        throw cancelled
                    }
                }
                mutex.withLock {
                    workerJobs[work.jobId] = worker
                    update(work.jobId) { it.copy(status = RenderJobStatus.RUNNING) }
                    persist(work.jobId)
                }
                worker.start()
                try {
                    worker.join()
                } finally {
                    mutex.withLock { workerJobs.remove(work.jobId) }
                }
            }
        } finally {
            mutex.withLock {
                workerRunning = false
                if (pending.isNotEmpty()) startWorkerIfNeeded()
            }
        }
    }

    private suspend fun persist(jobId: RenderJobId) {
        val snapshot = mutableJobs.value.firstOrNull { it.jobId == jobId } ?: return
        val work = known[jobId] ?: return
        save(work, snapshot)
    }

    private suspend fun save(work: Work, snapshot: RenderJobSnapshot) {
        val persistence = store ?: return
        when (work) {
            is PlanWork -> persistence.save(StoredRenderJob(work.plan, snapshot))
            is TaskWork -> persistence.saveTask(snapshot)
        }
    }

    private fun update(jobId: RenderJobId, transform: (RenderJobSnapshot) -> RenderJobSnapshot) {
        mutableJobs.value = mutableJobs.value.map { if (it.jobId == jobId) transform(it) else it }
    }

    companion object {
        /** The issue code of an editor export the app was stopped in the middle of. */
        const val INTERRUPTED = "interrupted"
        private const val RETRY_MARK = "~retry"

        fun outputKey(outputUri: String): String = "output:$outputUri"
    }
}
