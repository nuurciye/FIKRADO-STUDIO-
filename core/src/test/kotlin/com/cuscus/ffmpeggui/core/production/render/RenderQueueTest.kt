package com.cuscus.ffmpeggui.core.production.render

import com.cuscus.ffmpeggui.core.production.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.nio.file.Files

class RenderQueueTest {
    private class QueueAdapter(
        private val gate: CompletableDeferred<Unit>? = null,
    ) : EngineAdapter {
        override val id = EngineId("queue-test")
        val calls = AtomicInteger(0)

        override fun capabilities() = EngineCapabilities(setOf(LayerKind.VIDEO), setOf("h264"))
        override suspend fun validate(request: EngineRenderRequest) = emptyList<RenderIssue>()
        override suspend fun render(
            request: EngineRenderRequest,
            onProgress: (EngineProgress) -> Unit,
        ): EngineRenderResult {
            calls.incrementAndGet()
            onProgress(EngineProgress(0.5f, "Halfway"))
            gate?.await()
            return EngineRenderResult(true, request.output.outputUri)
        }
    }

    private fun plan(id: String) = RenderPlan(
        RenderJobId(id),
        EngineId("queue-test"),
        ProductionProject(
            id = ProjectId("p1"), name = "Queue project", profile = ProductionProfile.DOCUMENTARY,
            settings = ProductionSettings(1280, 720, 30),
            assets = listOf(ProductionAsset(AssetId("a1"), AssetKind.VIDEO, "asset://clip", "clip")),
            scenes = listOf(ProductionScene(
                SceneId("s1"), "Scene", 1000,
                listOf(ProductionLayer(LayerId("l1"), LayerKind.VIDEO, 0, 1000, AssetId("a1")))
            ))
        ),
        listOf(SceneId("s1")),
        RenderOutputSpec(1280, 720, 30, 1, "mp4", "h264", outputUri = "output://$id.mp4"),
    )

    @Test(timeout = 20_000) fun queueExecutesJobsSequentiallyAndPublishesSuccess() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val adapter = QueueAdapter()
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(adapter))))
            queue.enqueue(plan("job-1"))
            queue.enqueue(plan("job-2"))

            val completed = queue.jobs.first { jobs ->
                jobs.size == 2 && jobs.all { it.status == RenderJobStatus.SUCCEEDED }
            }

            assertEquals(2, adapter.calls.get())
            assertEquals(listOf("job-1", "job-2"), completed.map { it.jobId.value })
            assertTrue(completed.all { it.outputUri != null })
        } finally {
            scope.cancel()
        }
    } }

    @Test(timeout = 20_000) fun queueRejectsDuplicateJobIds() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(QueueAdapter()))))
            queue.enqueue(plan("same"))
            try {
                queue.enqueue(plan("same"))
                fail("Duplicate job ID should be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        } finally {
            scope.cancel()
        }
    } }

    @Test(timeout = 20_000) fun queuedJobCanBeCancelledBeforeExecution() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val gate = CompletableDeferred<Unit>()
            val adapter = QueueAdapter(gate)
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(adapter))))
            queue.enqueue(plan("active"))
            queue.jobs.first { it.firstOrNull()?.status == RenderJobStatus.RUNNING }
            queue.enqueue(plan("waiting"))
            assertTrue(queue.cancel(RenderJobId("waiting")))

            val waiting = queue.find(RenderJobId("waiting"))
            assertEquals(RenderJobStatus.CANCELLED, waiting?.status)
            gate.complete(Unit)
        } finally {
            scope.cancel()
        }
    } }

    @Test(timeout = 20_000) fun runningJobCancellationIsObservable() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val gate = CompletableDeferred<Unit>()
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(QueueAdapter(gate)))))
            queue.enqueue(plan("cancel-running"))
            queue.jobs.first { it.firstOrNull()?.status == RenderJobStatus.RUNNING }
            assertTrue(queue.cancel(RenderJobId("cancel-running")))
            val cancelled = queue.jobs.first { jobs -> jobs.firstOrNull()?.status == RenderJobStatus.CANCELLED }
            assertEquals(RenderJobStatus.CANCELLED, cancelled.single().status)
        } finally {
            scope.cancel()
        }
    } }

    @Test(timeout = 20_000) fun unknownAndTerminalJobsCannotBeCancelled() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(QueueAdapter()))))
            assertFalse(queue.cancel(RenderJobId("missing")))
            queue.enqueue(plan("done"))
            queue.jobs.first { it.firstOrNull()?.status == RenderJobStatus.SUCCEEDED }
            assertFalse(queue.cancel(RenderJobId("done")))
        } finally {
            scope.cancel()
        }
    } }
    @Test(timeout = 20_000) fun queuePersistsEnqueuedAndCompletedJobs() { runBlocking {
        val directory = Files.createTempDirectory("fikrado-queue-persistence").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = JsonFileRenderJobStore(directory)
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(QueueAdapter()))), store)
            queue.enqueue(plan("persisted"))
            queue.jobs.first { it.singleOrNull()?.status == RenderJobStatus.SUCCEEDED }

            val restored = store.loadAll().single()
            assertEquals(RenderJobStatus.SUCCEEDED, restored.snapshot.status)
            assertEquals("output://persisted.mp4", restored.snapshot.outputUri)
            assertEquals("persisted", restored.plan.jobId.value)
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    } }

    @Test(timeout = 20_000) fun restoreMarksJobsRunningAtProcessDeathInterruptedAndRetryRendersThemAgain() { runBlocking {
        val directory = Files.createTempDirectory("fikrado-queue-recovery").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = JsonFileRenderJobStore(directory)
            val interrupted = plan("interrupted")
            val waiting = plan("waiting")
            store.save(StoredRenderJob(
                interrupted,
                RenderJobSnapshot(interrupted.jobId, RenderJobStatus.RUNNING, interrupted.engineId, EngineProgress(0.6f))
            ))
            store.save(StoredRenderJob(waiting, RenderJobSnapshot(waiting.jobId, RenderJobStatus.QUEUED, waiting.engineId)))
            val queue = RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(QueueAdapter()))), store)
            queue.restore()

            // Phase F: a render cut off mid-file is never resumed or shown as done.
            val cut = queue.find(interrupted.jobId)!!
            assertEquals(RenderJobStatus.INTERRUPTED, cut.status)
            assertEquals(RenderQueue.INTERRUPTED, cut.issues.single().code)
            assertEquals(RenderJobStatus.INTERRUPTED, store.loadAll().first { it.plan.jobId == interrupted.jobId }.snapshot.status)
            // A render that had not started yet runs.
            val ran = queue.jobs.first { jobs -> jobs.any { it.jobId == waiting.jobId && !it.isActive } }
            assertEquals(RenderJobStatus.SUCCEEDED, ran.first { it.jobId == waiting.jobId }.status)
            // Retry renders the interrupted one again, from the beginning, as a new attempt.
            val retry = requireNotNull(queue.retry(interrupted.jobId))
            assertEquals(2, retry.attempt)
            val done = queue.jobs.first { jobs -> jobs.any { it.jobId == retry.jobId && !it.isActive } }.first { it.jobId == retry.jobId }
            assertEquals(RenderJobStatus.SUCCEEDED, done.status)
            assertEquals(RenderJobStatus.INTERRUPTED, queue.find(interrupted.jobId)!!.status)
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    } }

}
