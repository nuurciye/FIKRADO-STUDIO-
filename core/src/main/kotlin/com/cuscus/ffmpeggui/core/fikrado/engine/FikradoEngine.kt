package com.cuscus.ffmpeggui.core.fikrado.engine

import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.render.RenderJobId
import com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot
import com.cuscus.ffmpeggui.core.production.render.RenderSubmissionResult
import kotlinx.coroutines.flow.StateFlow

/**
 * FIKRADO Engine: the one door the studio's screens use to render. Which backend
 * does the work (today the FFmpeg adapter, see FfmpegProductionAdapter) is chosen
 * behind it by capability planning and never shown to the user.
 *
 * Jobs are durable and observable: every screen (studio, editor, notifications)
 * reads the same [jobs].
 */
interface FikradoEngine {
    /** Every known render job, newest last. */
    val jobs: StateFlow<List<RenderJobSnapshot>>

    /** Plans and queues the render of [project] to [destinationUri]; issues come back when it cannot be planned. */
    suspend fun render(
        project: ProductionProject,
        destinationUri: String,
        options: ProductionExportOptions = ProductionExportOptions(),
    ): RenderSubmissionResult

    /** Stops a queued or running job; false when it had already ended. */
    suspend fun cancel(jobId: RenderJobId): Boolean

    /** Forgets a finished job's stored record (its file stays where it was saved). */
    suspend fun forget(jobId: RenderJobId)
}
