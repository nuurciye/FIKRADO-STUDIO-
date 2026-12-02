package com.cuscus.ffmpeggui.core.fikrado

import com.cuscus.ffmpeggui.core.engine.CommandMode
import com.cuscus.ffmpeggui.core.engine.ConversionEvent
import com.cuscus.ffmpeggui.core.engine.ConversionJob
import com.cuscus.ffmpeggui.core.engine.ConversionOutcome
import com.cuscus.ffmpeggui.core.engine.MediaSources
import com.cuscus.ffmpeggui.core.engine.NamedSource
import com.cuscus.ffmpeggui.core.fikrado.engine.DefaultFikradoEngine
import com.cuscus.ffmpeggui.core.model.ConversionRequest
import com.cuscus.ffmpeggui.core.model.OutputFormat
import com.cuscus.ffmpeggui.core.production.model.*
import com.cuscus.ffmpeggui.core.production.render.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FikradoEngineTest {
    private val job = ConversionJob(
        request = ConversionRequest(format = OutputFormat.MP4, inputFileName = "clip.mp4"),
        sources = MediaSources(inputs = listOf(NamedSource("content://clip", "clip.mp4"))),
        mode = CommandMode.Generated,
    )

    private class Adapter : EngineAdapter {
        override val id = FfmpegProductionAdapter.ENGINE_ID
        override fun capabilities() = EngineCapabilities(
            FfmpegProductionAdapter.SUPPORTED_LAYER_KINDS, setOf("h264", "aac"), supportsAudio = true,
        )
        override suspend fun validate(request: EngineRenderRequest) = emptyList<RenderIssue>()
        override suspend fun render(request: EngineRenderRequest, onProgress: (EngineProgress) -> Unit) =
            EngineRenderResult(true, request.output.outputUri)
    }

    private val project = ProductionProject(
        id = ProjectId("p"), name = "Story", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30),
        assets = listOf(ProductionAsset(AssetId("v"), AssetKind.VIDEO, "content://v", "v.mp4", durationMs = 2_000)),
        scenes = listOf(ProductionScene(SceneId("s"), "Scene", 2_000, listOf(
            ProductionLayer(LayerId("l"), LayerKind.VIDEO, 0, 2_000, AssetId("v")),
        ))),
    )

    @Test(timeout = 20_000) fun editorJobsRunThroughTheEngineBackend() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val seen = mutableListOf<ConversionJob>()
            val outcome = ConversionOutcome.Success("/out/clip.mp4")
            val engine = DefaultFikradoEngine(EngineRegistry(listOf(Adapter())), null, scope) { j, onEvent ->
                seen += j
                onEvent(ConversionEvent.Progress(0.5f))
                outcome
            }
            val events = mutableListOf<ConversionEvent>()
            assertSame(outcome, engine.convert(job) { events += it })
            assertEquals(listOf(job), seen)
            assertEquals(1, events.size)
        } finally {
            scope.cancel()
        }
    } }

    @Test(timeout = 20_000) fun productionsArePlannedQueuedAndFinished() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = DefaultFikradoEngine(EngineRegistry(listOf(Adapter())), null, scope) { _, _ -> error("not used") }
            val result = engine.render(project, "content://out/story.mp4")
            assertTrue(result.planning.issues.toString(), result.accepted)
            val id = requireNotNull(result.queuedJob).jobId
            val done = withTimeout(10_000) {
                engine.jobs.first { jobs -> jobs.any { it.jobId == id && it.status == RenderJobStatus.SUCCEEDED } }
            }
            assertEquals("content://out/story.mp4", done.single { it.jobId == id }.outputUri)
        } finally {
            scope.cancel()
        }
    } }
}
