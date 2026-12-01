package com.cuscus.ffmpeggui.core.fikrado.engine

import com.cuscus.ffmpeggui.core.engine.ConversionEvent
import com.cuscus.ffmpeggui.core.engine.ConversionJob
import com.cuscus.ffmpeggui.core.engine.ConversionOutcome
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
 * - [convert] runs one editor job (a clip, a timeline, a sound, a picture, a GIF,
 *   a command) to completion, reporting its progress — what the editor exports.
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

    /** Stops a queued or running render; false when it had already ended. */
    suspend fun cancel(jobId: RenderJobId): Boolean

    /** Forgets a finished render's stored record (its file stays where it was saved). */
    suspend fun forget(jobId: RenderJobId)

    /** Runs one editor job; cancelling the calling coroutine stops it. */
    suspend fun convert(job: ConversionJob, onEvent: (ConversionEvent) -> Unit = {}): ConversionOutcome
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

    override suspend fun forget(jobId: RenderJobId) {
        runCatching { store?.delete(jobId) }
    }

    override suspend fun convert(job: ConversionJob, onEvent: (ConversionEvent) -> Unit): ConversionOutcome =
        backend.run(job, onEvent)
}
