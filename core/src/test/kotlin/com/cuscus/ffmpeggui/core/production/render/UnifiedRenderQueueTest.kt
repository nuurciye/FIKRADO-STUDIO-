package com.cuscus.ffmpeggui.core.production.render

import com.cuscus.ffmpeggui.core.engine.CommandMode
import com.cuscus.ffmpeggui.core.engine.ConversionEvent
import com.cuscus.ffmpeggui.core.engine.ConversionJob
import com.cuscus.ffmpeggui.core.engine.ConversionOutcome
import com.cuscus.ffmpeggui.core.engine.FailureReason
import com.cuscus.ffmpeggui.core.engine.MediaSources
import com.cuscus.ffmpeggui.core.engine.NamedSource
import com.cuscus.ffmpeggui.core.fikrado.engine.DefaultFikradoEngine
import com.cuscus.ffmpeggui.core.model.ConversionRequest
import com.cuscus.ffmpeggui.core.model.OutputFormat
import com.cuscus.ffmpeggui.core.production.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.Collections

/**
 * Phase D: one export queue. Production renders and editor exports share one
 * line, one worker, one record of status, progress, errors, cancellation and retry.
 */
class UnifiedRenderQueueTest {
    private val order: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private inner class Adapter(private val gates: Map<String, CompletableDeferred<Unit>> = emptyMap()) : EngineAdapter {
        override val id = EngineId("queue-test")
        override fun capabilities() = EngineCapabilities(setOf(LayerKind.VIDEO), setOf("h264"))
        override suspend fun validate(request: EngineRenderRequest) = emptyList<RenderIssue>()
        override suspend fun render(request: EngineRenderRequest, onProgress: (EngineProgress) -> Unit): EngineRenderResult {
            order += "plan:${request.jobId.value}"
            gates[request.jobId.value]?.await()
            return EngineRenderResult(true, request.output.outputUri)
        }
    }

    private fun plan(id: String, output: String = "output://$id.mp4") = RenderPlan(
        RenderJobId(id),
        EngineId("queue-test"),
        ProductionProject(
            id = ProjectId("p1"), name = "Story", profile = ProductionProfile.DOCUMENTARY,
            settings = ProductionSettings(1280, 720, 30),
            assets = listOf(ProductionAsset(AssetId("a1"), AssetKind.VIDEO, "asset://clip", "clip")),
            scenes = listOf(ProductionScene(SceneId("s1"), "Scene", 1000,
                listOf(ProductionLayer(LayerId("l1"), LayerKind.VIDEO, 0, 1000, AssetId("a1"))))),
        ),
        listOf(SceneId("s1")),
        RenderOutputSpec(1280, 720, 30, 1, "mp4", "h264", outputUri = output),
    )

    private fun task(
        id: String,
        key: String? = "editor:$id",
        body: suspend ((EngineProgress) -> Unit) -> RenderExecutionResult = {
            RenderExecutionResult(EngineId("editor"), EngineRenderResult(true, "/out/$id.mp4"))
        },
    ) = QueueTask(RenderJobId(id), EngineId("editor"), "Edit $id", key) { onProgress ->
        order += "task:$id"
        body(onProgress)
    }

    private fun queue(scope: CoroutineScope, adapter: Adapter = Adapter(), store: RenderJobStore? = null) =
        RenderQueue(scope, RenderOrchestrator(EngineRegistry(listOf(adapter))), store)

    private suspend fun RenderQueue.awaitStatus(id: String, status: RenderJobStatus): RenderJobSnapshot = withTimeout(10_000) {
        jobs.first { list -> list.any { it.jobId.value == id && it.status == status } }.first { it.jobId.value == id }
    }

    private fun scoped(block: suspend (CoroutineScope) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { block(scope) } finally { scope.cancel() }
    }

    @Test(timeout = 20_000) fun productionRendersAndEditorExportsShareOneQueueInOrder() = scoped { scope ->
        val gate = CompletableDeferred<Unit>()
        val q = queue(scope, Adapter(mapOf("render-1" to gate)))
        q.enqueue(plan("render-1"))
        q.enqueue(task("edit-1"))
        q.enqueue(plan("render-2"))
        q.awaitStatus("render-1", RenderJobStatus.RUNNING)
        // One worker: the editor export waits behind the running render.
        assertEquals(RenderJobStatus.QUEUED, q.find(RenderJobId("edit-1"))!!.status)
        gate.complete(Unit)
        q.awaitStatus("render-2", RenderJobStatus.SUCCEEDED)
        assertEquals(listOf("plan:render-1", "task:edit-1", "plan:render-2"), order.toList())
        val edit = q.find(RenderJobId("edit-1"))!!
        assertEquals(RenderJobStatus.SUCCEEDED, edit.status)
        assertEquals(RenderJobKind.EDITOR_EXPORT, edit.kind)
        assertEquals("/out/edit-1.mp4", edit.outputUri)
        assertEquals(RenderJobKind.PRODUCTION, q.find(RenderJobId("render-1"))!!.kind)
    }

    @Test(timeout = 20_000) fun editorExportProgressIsPublishedInTheQueue() = scoped { scope ->
        val release = CompletableDeferred<Unit>()
        val q = queue(scope)
        q.enqueue(task("edit") { onProgress ->
            onProgress(EngineProgress(0.4f))
            release.await()
            RenderExecutionResult(EngineId("editor"), EngineRenderResult(true, "/out/edit.mp4"))
        })
        val halfway = withTimeout(10_000) {
            q.jobs.first { list -> list.any { it.jobId.value == "edit" && it.progress?.fraction == 0.4f } }
        }.first { it.jobId.value == "edit" }
        assertEquals(RenderJobStatus.RUNNING, halfway.status)
        release.complete(Unit)
        q.awaitStatus("edit", RenderJobStatus.SUCCEEDED)
    }

    @Test(timeout = 20_000) fun editorExportsCanBeCancelledQueuedOrRunning() = scoped { scope ->
        val gate = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val q = queue(scope, Adapter(mapOf("render" to gate)))
        q.enqueue(plan("render"))
        q.enqueue(task("waiting"))
        q.awaitStatus("render", RenderJobStatus.RUNNING)
        assertTrue(q.cancel(RenderJobId("waiting")))
        assertEquals(RenderJobStatus.CANCELLED, q.find(RenderJobId("waiting"))!!.status)
        gate.complete(Unit)
        q.awaitStatus("render", RenderJobStatus.SUCCEEDED)

        val started = CompletableDeferred<Unit>()
        q.enqueue(task("running") {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        })
        withTimeout(10_000) { started.await() }
        assertTrue(q.cancel(RenderJobId("running")))
        assertEquals(RenderJobStatus.CANCELLED, q.find(RenderJobId("running"))!!.status)
        withTimeout(10_000) { stopped.await() }
        assertFalse("A cancelled job never ran", order.contains("task:waiting"))
        assertFalse(q.cancel(RenderJobId("running")))
    }

    @Test(timeout = 20_000) fun theSameOutputCannotBeQueuedTwice() = scoped { scope ->
        val gate = CompletableDeferred<Unit>()
        val q = queue(scope, Adapter(mapOf("a" to gate)))
        q.enqueue(plan("a", output = "content://movies/story.mp4"))
        val duplicate = runCatching { q.enqueue(plan("b", output = "content://movies/story.mp4")) }.exceptionOrNull()
        assertTrue(duplicate is DuplicateRenderJobException)
        assertEquals("a", (duplicate as DuplicateRenderJobException).existing.jobId.value)

        q.enqueue(task("e1", key = "editor:project-1:MP4"))
        assertTrue(runCatching { q.enqueue(task("e2", key = "editor:project-1:MP4")) }.exceptionOrNull() is DuplicateRenderJobException)

        gate.complete(Unit)
        q.awaitStatus("e1", RenderJobStatus.SUCCEEDED)
        // Once the first has ended, the same output may be made again.
        q.enqueue(plan("c", output = "content://movies/story.mp4"))
        q.enqueue(task("e3", key = "editor:project-1:MP4"))
        q.awaitStatus("e3", RenderJobStatus.SUCCEEDED)
        assertEquals(1, order.count { it == "plan:a" })
        assertFalse(order.contains("plan:b"))
        assertFalse(order.contains("task:e2"))
    }

    @Test(timeout = 20_000) fun failedJobsAreRetriedAsNewAttempts() = scoped { scope ->
        var runs = 0
        val q = queue(scope)
        q.enqueue(task("edit") {
            runs++
            if (runs == 1) RenderExecutionResult(EngineId("editor"), issues = listOf(RenderIssue("encoding_failed", "export", "x264 stopped")))
            else RenderExecutionResult(EngineId("editor"), EngineRenderResult(true, "/out/edit.mp4"))
        })
        val failed = q.awaitStatus("edit", RenderJobStatus.FAILED)
        assertEquals("x264 stopped", failed.issues.single().message)
        assertNull("Only ended jobs are retried", q.retry(RenderJobId("unknown")))

        val retry = requireNotNull(q.retry(RenderJobId("edit")))
        assertEquals(2, retry.attempt)
        assertEquals(RenderJobId("edit"), retry.retryOf)
        val done = q.awaitStatus(retry.jobId.value, RenderJobStatus.SUCCEEDED)
        assertEquals("/out/edit.mp4", done.outputUri)
        assertEquals("The first attempt's record stays", RenderJobStatus.FAILED, q.find(RenderJobId("edit"))!!.status)
        assertNull("A succeeded job is not retried", q.retry(done.jobId))

        q.enqueue(plan("render"))
        q.awaitStatus("render", RenderJobStatus.SUCCEEDED)
        assertNull(q.retry(RenderJobId("render")))
    }

    @Test(timeout = 20_000) fun cancelledProductionRendersCanBeRetried() = scoped { scope ->
        val gate = CompletableDeferred<Unit>()
        val q = queue(scope, Adapter(mapOf("render" to gate)))
        q.enqueue(plan("render"))
        q.awaitStatus("render", RenderJobStatus.RUNNING)
        q.cancel(RenderJobId("render"))
        gate.complete(Unit)
        val retry = requireNotNull(q.retry(RenderJobId("render")))
        q.awaitStatus(retry.jobId.value, RenderJobStatus.SUCCEEDED)
        assertEquals(RenderJobStatus.CANCELLED, q.find(RenderJobId("render"))!!.status)
    }

    @Test(timeout = 20_000) fun anExportInterruptedByTheAppStoppingIsShownAsInterruptedNotRunning() = scoped { scope ->
        val dir = Files.createTempDirectory("unified-queue").toFile()
        try {
            val store = JsonFileRenderJobStore(dir)
            store.saveTask(RenderJobSnapshot(RenderJobId("edit"), RenderJobStatus.RUNNING, EngineId("editor"),
                progress = EngineProgress(0.7f), kind = RenderJobKind.EDITOR_EXPORT, label = "beach.mp4", dedupeKey = "editor:p:MP4"))
            store.saveTask(RenderJobSnapshot(RenderJobId("done"), RenderJobStatus.SUCCEEDED, EngineId("editor"),
                outputUri = "/out/done.mp4", kind = RenderJobKind.EDITOR_EXPORT, label = "done.mp4"))

            val q = queue(scope, store = store)
            q.restore()
            val interrupted = q.find(RenderJobId("edit"))!!
            assertEquals(RenderJobStatus.INTERRUPTED, interrupted.status)
            assertEquals(RenderQueue.INTERRUPTED, interrupted.issues.single().code)
            assertEquals("beach.mp4", interrupted.label)
            assertNull("Its work did not survive the process: it is exported again from the editor", q.retry(RenderJobId("edit")))
            assertEquals(RenderJobStatus.SUCCEEDED, q.find(RenderJobId("done"))!!.status)
            // The interrupted state is durable, and does not block a new export of the same thing.
            assertEquals(RenderJobStatus.INTERRUPTED, store.loadTasks().first { it.jobId.value == "edit" }.status)
            q.enqueue(task("again", key = "editor:p:MP4"))
            q.awaitStatus("again", RenderJobStatus.SUCCEEDED)
            assertTrue(store.loadTasks().any { it.jobId.value == "again" && it.status == RenderJobStatus.SUCCEEDED })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test(timeout = 20_000) fun aRunningJobCanBeInterruptedByATimeLimitAndRetried() = scoped { scope ->
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        var runs = 0
        val q = queue(scope)
        q.enqueue(task("long") {
            runs++
            if (runs == 1) {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
            RenderExecutionResult(EngineId("editor"), EngineRenderResult(true, "/out/long.mp4"))
        })
        withTimeout(10_000) { started.await() }
        assertTrue(q.interrupt(RenderJobId("long"), "time limit"))
        withTimeout(10_000) { stopped.await() }
        val cut = q.find(RenderJobId("long"))!!
        assertEquals(RenderJobStatus.INTERRUPTED, cut.status)
        assertEquals("time limit", cut.issues.single().message)
        assertNull("Never reported as done", cut.outputUri)
        assertFalse("Only a running job is interrupted", q.interrupt(RenderJobId("long"), "again"))
        assertFalse("An ended job is not cancelled", q.cancel(RenderJobId("long")))
        val retry = requireNotNull(q.retry(RenderJobId("long")))
        assertEquals(RenderJobStatus.SUCCEEDED, q.awaitStatus(retry.jobId.value, RenderJobStatus.SUCCEEDED).status)
        assertEquals(2, runs)
    }

    @Test(timeout = 20_000) fun olderStoredJobsStillReadWithDefaults() = scoped { scope ->
        val dir = Files.createTempDirectory("unified-queue-old").toFile()
        try {
            val store = JsonFileRenderJobStore(dir)
            store.save(StoredRenderJob(plan("old"), RenderJobSnapshot(RenderJobId("old"), RenderJobStatus.SUCCEEDED, EngineId("queue-test"), outputUri = "output://old.mp4")))
            // Strip what Phase D added, as a file written before it would be.
            val file = dir.listFiles()!!.single { it.name.endsWith(".render.json") }
            val text = file.readText()
            val stripped = text.lines().filterNot { line -> listOf("\"kind\": \"PRODUCTION\"", "\"label\"", "\"attempt\"", "\"retryOf\"", "\"dedupeKey\"").any { line.contains(it) } }
                .joinToString("\n").replace(Regex(",\\s*\\n(\\s*)}"), "\n$1}")
            file.writeText(stripped)
            val q = queue(scope, store = store)
            q.restore()
            val old = q.find(RenderJobId("old"))!!
            assertEquals(RenderJobStatus.SUCCEEDED, old.status)
            assertEquals(RenderJobKind.PRODUCTION, old.kind)
            assertEquals(1, old.attempt)
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- Through the FIKRADO Engine: editor exports and production renders use the same queue ---

    private val job = ConversionJob(
        request = ConversionRequest(format = OutputFormat.MP4, inputFileName = "clip.mp4"),
        sources = MediaSources(inputs = listOf(NamedSource("content://clip", "clip.mp4"))),
        mode = CommandMode.Generated,
    )

    private class EngineAdapterStub(private val gate: CompletableDeferred<Unit>) : EngineAdapter {
        override val id = FfmpegProductionAdapter.ENGINE_ID
        override fun capabilities() = EngineCapabilities(FfmpegProductionAdapter.SUPPORTED_LAYER_KINDS, setOf("h264", "aac"), supportsAudio = true)
        override suspend fun validate(request: EngineRenderRequest) = emptyList<RenderIssue>()
        override suspend fun render(request: EngineRenderRequest, onProgress: (EngineProgress) -> Unit): EngineRenderResult {
            gate.await()
            return EngineRenderResult(true, request.output.outputUri)
        }
    }

    private val story = ProductionProject(
        id = ProjectId("p"), name = "Story", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30),
        assets = listOf(ProductionAsset(AssetId("v"), AssetKind.VIDEO, "content://v", "v.mp4", durationMs = 2_000)),
        scenes = listOf(ProductionScene(SceneId("s"), "Scene", 2_000, listOf(ProductionLayer(LayerId("l"), LayerKind.VIDEO, 0, 2_000, AssetId("v"))))),
    )

    @Test(timeout = 20_000) fun editorExportsWaitInTheEngineQueueBehindProductionRenders() = scoped { scope ->
        val gate = CompletableDeferred<Unit>()
        val backendStarted = CompletableDeferred<Unit>()
        val engine = DefaultFikradoEngine(EngineRegistry(listOf(EngineAdapterStub(gate))), null, scope) { _, onEvent ->
            backendStarted.complete(Unit)
            onEvent(ConversionEvent.Progress(0.5f))
            ConversionOutcome.Success("/out/clip.mp4")
        }
        val render = engine.render(story, "content://out/story.mp4")
        assertTrue(render.accepted)
        val export = scope.async { engine.convert(job, label = "clip.mp4", dedupeKey = "editor:p:MP4") }
        withTimeout(10_000) { engine.jobs.first { jobs -> jobs.any { it.kind == RenderJobKind.EDITOR_EXPORT } } }
        assertFalse("The editor export waits for the render ahead of it", backendStarted.isCompleted)

        // The same editor export cannot be queued twice.
        val second = engine.convert(job, label = "clip.mp4", dedupeKey = "editor:p:MP4")
        assertEquals(FailureReason.ALREADY_EXPORTING, (second as ConversionOutcome.Failure).reason)
        // The same production output cannot be queued twice either.
        val again = engine.render(story, "content://out/story.mp4")
        assertFalse(again.accepted)
        assertEquals("duplicate_job", again.planning.issues.single().code)

        gate.complete(Unit)
        assertEquals(ConversionOutcome.Success("/out/clip.mp4"), withTimeout(10_000) { export.await() })
        val records = engine.jobs.value
        assertEquals(listOf(RenderJobKind.PRODUCTION, RenderJobKind.EDITOR_EXPORT), records.map { it.kind })
        assertTrue(records.all { it.status == RenderJobStatus.SUCCEEDED })
        assertEquals("clip.mp4", records.last().label)
    }

    @Test(timeout = 20_000) fun cancellingTheEditorCancelsItsQueuedJob() = scoped { scope ->
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val engine = DefaultFikradoEngine(EngineRegistry(listOf(EngineAdapterStub(CompletableDeferred(Unit)))), null, scope) { _, _ ->
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
        val export = scope.async { engine.convert(job, dedupeKey = "editor:x") }
        withTimeout(10_000) { started.await() }
        export.cancelAndJoin()
        withTimeout(10_000) { stopped.await() }
        val record = withTimeout(10_000) {
            engine.jobs.first { jobs -> jobs.any { it.status == RenderJobStatus.CANCELLED } }
        }.single()
        assertEquals(RenderJobKind.EDITOR_EXPORT, record.kind)
        // Cancelled, so it can be retried from the queue.
        val retried = requireNotNull(engine.retry(record.jobId))
        assertEquals(2, retried.attempt)
    }

    @Test(timeout = 20_000) fun editorFailuresAreRecordedInTheQueue() = scoped { scope ->
        val engine = DefaultFikradoEngine(EngineRegistry(listOf(EngineAdapterStub(CompletableDeferred(Unit)))), null, scope) { _, _ ->
            ConversionOutcome.Failure(FailureReason.ENCODING_FAILED, "encoder error")
        }
        val outcome = engine.convert(job, dedupeKey = "editor:f")
        assertEquals(ConversionOutcome.Failure(FailureReason.ENCODING_FAILED, "encoder error"), outcome)
        val record = engine.jobs.value.single()
        assertEquals(RenderJobStatus.FAILED, record.status)
        assertEquals("encoding_failed", record.issues.single().code)
        assertEquals("encoder error", record.issues.single().message)
    }
}
