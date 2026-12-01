package com.cuscus.ffmpeggui.production

import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.render.EngineRegistry
import com.cuscus.ffmpeggui.core.production.render.FfmpegProductionAdapter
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * The app's entry point for exporting a production: plans the render against the
 * registered engines, queues it, and exposes every job's state for the UI.
 *
 * It lives as long as the app process (AppContainer keeps one), so an export
 * continues while the user moves between screens. Jobs are persisted; a job that
 * was running when the process died is queued again when this is first used.
 */
class ProductionExportController(
    registry: EngineRegistry,
    private val store: RenderJobStore,
) : com.cuscus.ffmpeggui.core.fikrado.engine.FikradoEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = RenderQueue(scope, RenderOrchestrator(registry), store)
    private val submission = ProductionRenderSubmission(RenderPlanner(registry), queue)
    private val restored = scope.async { runCatching { queue.restore() } }

    override val jobs: StateFlow<List<RenderJobSnapshot>> = queue.jobs

    /**
     * Exports the first scene of [project] to [destinationUri] (a document the user
     * chose). The scene's main track is laid end to end first, exactly as edited.
     */
    override suspend fun render(
        project: ProductionProject,
        destinationUri: String,
        options: ProductionExportOptions,
    ): RenderSubmissionResult = export(project, destinationUri, options)

    suspend fun export(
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

    /** Forgets a finished job's stored record (its file stays where it was saved). */
    override suspend fun forget(jobId: RenderJobId) {
        runCatching { store.delete(jobId) }
    }
}
