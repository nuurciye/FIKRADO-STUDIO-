package com.cuscus.ffmpeggui.core.fikrado.engine

import com.cuscus.ffmpeggui.core.engine.ConversionEvent
import com.cuscus.ffmpeggui.core.engine.ConversionJob
import com.cuscus.ffmpeggui.core.engine.ConversionOutcome
import com.cuscus.ffmpeggui.core.engine.FailureReason
import com.cuscus.ffmpeggui.core.production.render.DuplicateRenderJobException
import com.cuscus.ffmpeggui.core.production.render.EngineId
import com.cuscus.ffmpeggui.core.production.render.EngineProgress
import com.cuscus.ffmpeggui.core.production.render.EngineRenderResult
import com.cuscus.ffmpeggui.core.production.render.QueueTask
import com.cuscus.ffmpeggui.core.production.render.RenderExecutionResult
import com.cuscus.ffmpeggui.core.production.render.RenderIssue
import com.cuscus.ffmpeggui.core.production.render.RenderJobStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.render.EngineRegistry
import com.cuscus.ffmpeggui.core.production.render.FfmpegProductionAdapter
import com.cuscus.ffmpeggui.core.production.render.FfmpegProductionRunner
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.render.ProductionRenderSubmission
import com.cuscus.ffmpeggui.core.production.render.RenderJobId
import com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot
import com.cuscus.ffmpeggui.core.production.render.RenderJobStore
import com.cuscus.ffmpeggui.core.production.render.RenderOrchestrator
import com.cuscus.ffmpeggui.core.production.render.RenderOutputSpec
import com.cuscus.ffmpeggui.core.production.render.RenderPlanner
import com.cuscus.ffmpeggui.core.production.render.RenderQueue
import com.cuscus.ffmpeggui.core.production.render.RenderSubmissionResult
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * FIKRADO Engine: the one door through which FIKRADO Studio processes media.
 *
 * - [render] plans a production against the registered backends, then queues it
 *   (durable jobs, progress, cancellation) — scenes, documentaries, stories.
 * - [convert] queues one editor job (a clip, a timeline, a sound, a picture, a GIF,
 *   a command) in the same queue and waits for it — what the editor exports.
 *
 * Both kinds of work go through one RenderQueue: one line, one worker, one list of
 * [jobs] with status, progress and errors, one [cancel] and one [retry]. The same
 * output can never be queued twice at once.
 *
 * Which backend does the work (today FFmpeg, through ConversionEngine and the
 * FFmpeg production adapter) is chosen behind this interface and never shown to
 * the user. Screens and view models depend on this interface only.
 */
interface FikradoEngine {
    /** Every known production render job, newest last. */
    val jobs: StateFlow<List<RenderJobSnapshot>>

    /** Plans and queues the render of [project] to [destinationUri]; issues come back when it cannot be planned. */
    suspend fun render(
        project: ProductionProject,
        destinationUri: String,
        options: ProductionExportOptions = ProductionExportOptions(),
    ): RenderSubmissionResult

    /** Stops a queued or running job (a render or an editor export); false when it had already ended. */
    suspend fun cancel(jobId: RenderJobId): Boolean

    /**
     * Runs failed or cancelled job [jobId] again as a new job; null when it cannot be
     * (still running, succeeded, or an editor export from before the app restarted).
     */
    suspend fun retry(jobId: RenderJobId): RenderJobSnapshot?

    /** Stops running job [jobId] that cannot go on (a time limit): INTERRUPTED with [reason], retryable. */
    suspend fun interrupt(jobId: RenderJobId, reason: String): Boolean

    /** Forgets a finished render's stored record (its file stays where it was saved). */
    suspend fun forget(jobId: RenderJobId)

    /**
     * Queues one editor job in the export queue and waits for its outcome; events
     * reach [onEvent] while it runs. Cancelling the calling coroutine cancels the
     * job. [dedupeKey] names what it makes (e.g. "editor:<project id>"): while a job
     * with that key is queued or running, another is refused with
     * FailureReason.ALREADY_EXPORTING. [label] is what the queue shows.
     */
    suspend fun convert(
        job: ConversionJob,
        label: String = "Editor export",
        dedupeKey: String? = null,
        onEvent: (ConversionEvent) -> Unit = {},
    ): ConversionOutcome
}

/**
 * The engine as the app runs it: one render queue over the registered adapters, and
 * one conversion backend shared with them (the FFmpeg adapter converts through the
 * same [backend]), so there is exactly one rendering system.
 */
class DefaultFikradoEngine(
    registry: EngineRegistry,
    private val store: RenderJobStore?,
    scope: CoroutineScope,
    private val backend: FfmpegProductionRunner,
) : FikradoEngine {
    private val queue = RenderQueue(scope, RenderOrchestrator(registry), store)
    private val submission = ProductionRenderSubmission(RenderPlanner(registry), queue)
    // Jobs a previous process left queued or running are taken up again first.
    private val restored = scope.async { runCatching { queue.restore() } }

    override val jobs: StateFlow<List<RenderJobSnapshot>> = queue.jobs

    override suspend fun render(
        project: ProductionProject,
        destinationUri: String,
        options: ProductionExportOptions,
    ): RenderSubmissionResult {
        restored.await()
        val scene = ProductionStoryTrack.normalize(
            project.scenes.firstOrNull() ?: throw IllegalArgumentException("Add clips before exporting.")
        )
        val ready = project.copy(scenes = project.scenes.map { if (it.id == scene.id) scene else it })
        return submission.submit(
            jobId = RenderJobId(UUID.randomUUID().toString()),
            project = ready,
            sceneIds = listOf(scene.id),
            output = RenderOutputSpec(
                width = project.settings.width,
                height = project.settings.height,
                frameRateNumerator = 30,
                frameRateDenominator = 1,
                container = "mp4",
                videoCodec = "h264",
                audioCodec = "aac",
                outputUri = destinationUri,
                options = options.toMap(),
            ),
            preferredEngineId = FfmpegProductionAdapter.ENGINE_ID,
        )
    }

    override suspend fun cancel(jobId: RenderJobId): Boolean = queue.cancel(jobId)

    override suspend fun interrupt(jobId: RenderJobId, reason: String): Boolean = queue.interrupt(jobId, reason)

    override suspend fun retry(jobId: RenderJobId): RenderJobSnapshot? {
        restored.await()
        return try {
            queue.retry(jobId)
        } catch (duplicate: DuplicateRenderJobException) {
            null
        }
    }

    override suspend fun forget(jobId: RenderJobId) {
        runCatching { store?.delete(jobId) }
    }

    override suspend fun convert(
        job: ConversionJob,
        label: String,
        dedupeKey: String?,
        onEvent: (ConversionEvent) -> Unit,
    ): ConversionOutcome {
        restored.await()
        val jobId = RenderJobId(UUID.randomUUID().toString())
        val outcome = CompletableDeferred<ConversionOutcome>()
        val task = QueueTask(jobId, EDITOR_ENGINE_ID, label, dedupeKey ?: "editor-job:${job.hashCode()}") { onProgress ->
            var fraction = 0f
            var stage: String? = null
            val result = try {
                backend.run(job) { event ->
                    // The queue's record carries the stage too, for the notification and the queue list.
                    if (event is ConversionEvent.Progress && event.fraction.isFinite()) {
                        fraction = event.fraction.coerceIn(0f, 1f)
                        onProgress(EngineProgress(fraction, stage))
                    } else if (event is ConversionEvent.StageChanged) {
                        stage = event.stage.name
                        onProgress(EngineProgress(fraction, stage))
                    }
                    onEvent(event)
                }
            } catch (cancelled: CancellationException) {
                outcome.complete(ConversionOutcome.Cancelled)
                throw cancelled
            }
            outcome.complete(result)
            when (result) {
                is ConversionOutcome.Success -> RenderExecutionResult(
                    engineId = EDITOR_ENGINE_ID,
                    renderResult = EngineRenderResult(success = true, outputUri = result.outputPath),
                )
                is ConversionOutcome.Failure -> RenderExecutionResult(
                    engineId = EDITOR_ENGINE_ID,
                    issues = listOf(RenderIssue(result.reason.name.lowercase(), "export", result.detail.ifBlank { result.reason.name })),
                )
                ConversionOutcome.Cancelled -> throw CancellationException("Export cancelled.")
            }
        }
        try {
            queue.enqueue(task)
        } catch (duplicate: DuplicateRenderJobException) {
            return ConversionOutcome.Failure(FailureReason.ALREADY_EXPORTING, duplicate.existing.jobId.value)
        }
        try {
            val ended = queue.jobs
                .mapNotNull { jobs -> jobs.firstOrNull { it.jobId == jobId } }
                .first { !it.isActive }
            if (outcome.isCompleted) return outcome.await()
            return when (ended.status) {
                RenderJobStatus.CANCELLED -> ConversionOutcome.Cancelled
                else -> ConversionOutcome.Failure(
                    FailureReason.QUEUE_FAILED,
                    ended.issues.joinToString("; ") { it.message }.ifBlank { ended.status.name },
                )
            }
        } catch (cancelled: CancellationException) {
            // The caller stopped waiting (the editor's Cancel): the job stops too.
            withContext(NonCancellable) { queue.cancel(jobId) }
            throw cancelled
        }
    }

    companion object {
        /** The queue's engine id of editor exports: the same FFmpeg backend as productions. */
        val EDITOR_ENGINE_ID = EngineId("fikrado.ffmpeg.editor")
    }
}
