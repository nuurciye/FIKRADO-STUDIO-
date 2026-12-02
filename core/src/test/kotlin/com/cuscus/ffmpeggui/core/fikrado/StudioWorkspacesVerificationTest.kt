package com.cuscus.ffmpeggui.core.fikrado

import com.cuscus.ffmpeggui.core.fikrado.engine.DefaultFikradoEngine
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind
import com.cuscus.ffmpeggui.core.fikrado.workspace.SessionResult
import com.cuscus.ffmpeggui.core.fikrado.workspace.StudioWorkspace
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceAutosave
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession
import com.cuscus.ffmpeggui.core.production.migration.DirectoryRecoveryArea
import com.cuscus.ffmpeggui.core.production.migration.FileLegacyOriginals
import com.cuscus.ffmpeggui.core.production.migration.JsonFileMigrationJournal
import com.cuscus.ffmpeggui.core.production.migration.ProjectDocuments
import com.cuscus.ffmpeggui.core.production.model.*
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties as Props
import com.cuscus.ffmpeggui.core.production.persistence.JsonFileProductionProjectRepository
import com.cuscus.ffmpeggui.core.production.render.*
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Phase E: the seven Studio workspaces are views of one open project. Each
 * workspace's edit below is the exact operation its screen performs
 * (fikrado/StudioWorkspaces.kt), applied through the one session; the next
 * workspace sees it, the autosave writes it through the one document owner, and
 * reopening from disk — as after a rotation-free process restart — gives it back.
 */
class StudioWorkspacesVerificationTest {
    private val root: File = Files.createTempDirectory("fikrado-workspaces").toFile()
    private fun documents() = ProjectDocuments(
        JsonFileProductionProjectRepository(File(root, "production-projects")),
        FileLegacyOriginals(root),
        JsonFileMigrationJournal(File(root, "fikrado-migration/journal.json")),
        DirectoryRecoveryArea(File(root, "fikrado-migration/recovery")),
    )

    @After fun cleanUp() { root.deleteRecursively() }

    private val story = ProductionProject(
        id = ProjectId("story-1"), name = "Taariikhda", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30),
        assets = listOf(
            ProductionAsset(AssetId("v1"), AssetKind.VIDEO, "content://media/v1", "v1.mp4", durationMs = 6_000),
            ProductionAsset(AssetId("v2"), AssetKind.VIDEO, "content://media/v2", "v2.mp4", durationMs = 4_000),
            ProductionAsset(AssetId("vo"), AssetKind.AUDIO, "content://media/vo", "vo.m4a", durationMs = 9_000),
        ),
        scenes = listOf(ProductionScene(SceneId("s"), "Scene", 10_000, listOf(
            ProductionLayer(LayerId("l1"), LayerKind.VIDEO, 0, 6_000, AssetId("v1")),
            ProductionLayer(LayerId("l2"), LayerKind.VIDEO, 6_000, 4_000, AssetId("v2")),
            ProductionLayer(LayerId("a1"), LayerKind.AUDIO, 0, 9_000, AssetId("vo"), zIndex = 1),
        ))),
        metadata = ProjectMetadata(createdAtEpochMs = 1L, modifiedAtEpochMs = 1L),
    )

    /** What every workspace does: change the first scene of the open project (StudioWorkspaces.updateScene). */
    private fun WorkspaceSession.updateScene(change: (ProductionScene) -> ProductionScene) = update { current ->
        val first = current.scenes.first()
        current.copy(scenes = current.scenes.map { if (it.id == first.id) change(it) else it })
    }

    private fun WorkspaceSession.scene() = active!!.production!!.scenes.first()
    private fun WorkspaceSession.layer(id: String) = scene().layers.first { it.id.value == id }

    @Test fun everyWorkspaceEditsTheSameProjectAndTheOthersSeeIt() = runBlocking {
        val docs = documents()
        docs.saveProduction(story)
        val session = WorkspaceSession()
        val autosave = WorkspaceAutosave(session, save = { docs.saveProduction(it) })
        session.openProduction(docs.project("story-1")!!)

        // VIDEO: reorder, lengthen, split, mute the clip's own sound.
        session.select(StudioWorkspace.VIDEO)
        session.updateScene { ProductionStoryTrack.reorder(it, "l2", -1) }
        session.updateScene { ProductionStoryTrack.resize(it, session.active!!.production!!.assets, "l2", -500) }
        session.updateScene { ProductionStoryTrack.splitInHalf(it, "l1", "l1b") }
        session.updateScene { s -> ProductionStoryTrack.put(s, session.layer("l2").let { it.copy(properties = it.properties + (Props.MUTED to "true")) }) }
        assertEquals(listOf("l2", "l1", "l1b"), ProductionStoryTrack.mainTrack(session.scene()).map { it.id.value })

        // EFFECTS: finishing options kept in the project.
        session.select(StudioWorkspace.EFFECTS)
        session.update { WorkspaceSession.withExportOptions(it, WorkspaceSession.exportOptionsOf(it).copy(fillFrame = false, fades = false)) }

        // MOTION: next motion on a clip.
        session.select(StudioWorkspace.MOTION)
        val nextMotion = Props.nextMotion(Props.motionOf(session.layer("l1")))
        session.updateScene { s -> ProductionStoryTrack.put(s, session.layer("l1").let { it.copy(properties = it.properties + (Props.MOTION to Props.nextMotion(Props.motionOf(it)))) }) }

        // AUDIO: louder voice-over, shifted, faded.
        session.select(StudioWorkspace.AUDIO)
        session.updateScene { s -> ProductionStoryTrack.put(s, session.layer("a1").let { it.copy(properties = it.properties + (Props.VOLUME to "1.3")) }) }
        session.updateScene { ProductionStoryTrack.shift(it, "a1", 500) }
        session.updateScene { s -> ProductionStoryTrack.put(s, session.layer("a1").let { it.copy(properties = it.properties + mapOf(Props.FADE_IN_MS to "600", Props.FADE_OUT_MS to "600")) }) }

        // TYPOGRAPHY: a caption, its text and its place.
        session.select(StudioWorkspace.TYPOGRAPHY)
        session.updateScene { ProductionStoryTrack.put(it, ProductionStoryTrack.textLayer("t1", "Qoraal cusub", 0L)) }
        session.updateScene { s -> ProductionStoryTrack.put(s, session.layer("t1").let { it.copy(properties = it.properties + mapOf(Props.TEXT to "Ma ogtahay?", Props.TEXT_POSITION to Props.POSITION_TOP)) }) }

        // SCENE and RENDER see everything the others did.
        session.select(StudioWorkspace.SCENE)
        val seen = session.active!!.production!!
        assertEquals(StudioWorkspace.SCENE, session.active!!.workspace)
        assertEquals("true", seen.scenes.first().layers.first { it.id.value == "l2" }.properties[Props.MUTED])
        assertEquals(nextMotion, Props.motionOf(seen.scenes.first().layers.first { it.id.value == "l1" }))
        assertEquals(1.3f, Props.volumeOf(seen.scenes.first().layers.first { it.id.value == "a1" }), 0.001f)
        assertEquals(500L, seen.scenes.first().layers.first { it.id.value == "a1" }.startMs)
        assertEquals("Ma ogtahay?", seen.scenes.first().layers.first { it.id.value == "t1" }.properties[Props.TEXT])
        session.select(StudioWorkspace.RENDER)
        val options = WorkspaceSession.exportOptionsOf(session.active!!.production!!)
        assertFalse(options.fillFrame)
        assertFalse(options.fades)
        assertTrue(session.active!!.dirty)

        // Autosave writes it; the document read back from disk is the session's.
        assertTrue(autosave.saveNow())
        assertFalse(session.active!!.dirty)
        assertEquals(session.active!!.production, docs.project("story-1"))

        // Close, then reopen as after the process was restarted: nothing lost.
        assertEquals(SessionResult.Done, session.close())
        val reopened = WorkspaceSession()
        reopened.openProduction(documents().project("story-1")!!)
        assertEquals(seen, reopened.active!!.production)
        assertEquals(ProjectKind.PRODUCTION, reopened.active!!.kind)
    }

    @Test fun switchingProjectsNeverLosesUnsavedWork() = runBlocking {
        val docs = documents()
        docs.saveProduction(story)
        val other = story.copy(id = ProjectId("story-2"), name = "Kale")
        docs.saveProduction(other)
        val session = WorkspaceSession()
        session.openProduction(docs.project("story-1")!!)
        session.updateScene { ProductionStoryTrack.remove(it, "l2") }

        // Switching without saving is refused while there are unsaved changes...
        assertTrue(session.openProduction(docs.project("story-2")!!) is SessionResult.UnsavedChanges)
        assertEquals("story-1", session.active!!.id)
        // ...and the safe switch saves first, then opens the other.
        session.saveAndThen(save = { docs.saveProduction(it) }) { session.openProduction(other) }
        assertEquals("story-2", session.active!!.id)
        assertTrue(docs.project("story-1")!!.scenes.first().layers.none { it.id.value == "l2" })

        // A failed save switches nothing.
        session.updateScene { ProductionStoryTrack.remove(it, "l1") }
        val failure = runCatching {
            session.saveAndThen(save = { error("disk full") }) { session.openProduction(story) }
        }.exceptionOrNull()
        assertEquals("disk full", failure?.message)
        assertEquals("story-2", session.active!!.id)
        assertTrue(session.active!!.dirty)
    }

    private class Adapter(private val outputs: MutableList<ProductionProject>) : EngineAdapter {
        override val id = FfmpegProductionAdapter.ENGINE_ID
        override fun capabilities() = EngineCapabilities(FfmpegProductionAdapter.SUPPORTED_LAYER_KINDS, setOf("h264", "aac"), supportsAudio = true)
        override suspend fun validate(request: EngineRenderRequest) = emptyList<RenderIssue>()
        override suspend fun render(request: EngineRenderRequest, onProgress: (EngineProgress) -> Unit): EngineRenderResult {
            outputs += request.project
            return EngineRenderResult(true, request.output.outputUri)
        }
    }

    @Test fun theRenderWorkspaceRendersExactlyWhatTheOtherWorkspacesMade() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val rendered = mutableListOf<ProductionProject>()
            val engine = DefaultFikradoEngine(EngineRegistry(listOf(Adapter(rendered))), null, scope) { _, _ -> error("unused") }
            val session = WorkspaceSession()
            session.openProduction(story)
            session.updateScene { ProductionStoryTrack.put(it, ProductionStoryTrack.textLayer("t1", "Cinwaan", 0L)) }
            session.update { WorkspaceSession.withExportOptions(it, WorkspaceSession.exportOptionsOf(it).copy(levelSound = false)) }
            val project = session.active!!.production!!
            val result = engine.render(project, "content://out/a.mp4", WorkspaceSession.exportOptionsOf(project))
            assertTrue(result.planning.issues.toString(), result.accepted)
            withTimeout(10_000) { engine.jobs.first { jobs -> jobs.any { it.status == RenderJobStatus.SUCCEEDED } } }
            val sent = rendered.single()
            assertTrue(sent.scenes.first().layers.any { it.id.value == "t1" && it.properties[Props.TEXT] == "Cinwaan" })
            assertFalse(WorkspaceSession.exportOptionsOf(sent).levelSound)
        } finally {
            scope.cancel()
        }
    }
}
