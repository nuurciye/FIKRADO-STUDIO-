package com.cuscus.ffmpeggui.core.fikrado

import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind
import com.cuscus.ffmpeggui.core.fikrado.workspace.SessionResult
import com.cuscus.ffmpeggui.core.fikrado.workspace.StudioWorkspace
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceAutosave
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties
import com.cuscus.ffmpeggui.core.production.model.ProductionProfile
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionProjectJson
import com.cuscus.ffmpeggui.core.production.model.ProductionScene
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.model.SceneId
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import com.cuscus.ffmpeggui.core.project.Json
import com.cuscus.ffmpeggui.core.project.JsonText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceSessionTest {
    private fun project(id: String) = ProductionProject(
        id = ProjectId(id), name = "Story $id", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30), assets = emptyList(),
        scenes = listOf(ProductionScene(SceneId("s-$id"), "Scene", 0, emptyList())),
    )

    /** Adds a title, as the Typography workspace does. */
    private fun addTitle(p: ProductionProject, text: String) = p.copy(
        scenes = listOf(ProductionStoryTrack.put(p.scenes.single(), ProductionStoryTrack.textLayer("t-$text", text, 0L))),
    )

    @Test fun everyWorkspaceSeesTheSameDocument() {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        // The Typography workspace adds a title...
        session.select(StudioWorkspace.TYPOGRAPHY)
        assertTrue(session.update { addTitle(it, "Su'aal?") })
        // ...the Audio workspace changes something else on the same document...
        session.select(StudioWorkspace.AUDIO)
        session.update { WorkspaceSession.withExportOptions(it, ProductionExportOptions(levelSound = false)) }
        // ...and the Scene workspace reads both changes.
        session.select(StudioWorkspace.SCENE)
        val doc = session.active!!.production!!
        assertEquals("Su'aal?", doc.scenes.single().layers.single { it.kind == LayerKind.TEXT }.properties[ProductionLayerProperties.TEXT])
        assertFalse(WorkspaceSession.exportOptionsOf(doc).levelSound)
        assertEquals(2L, session.active!!.revision)
        assertEquals(StudioWorkspace.SCENE, session.active!!.workspace)
    }

    @Test fun theSelectedWorkspaceSurvivesUntilAnotherProjectOpens() {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        session.select(StudioWorkspace.RENDER)
        // Opening the same project again (coming back from another screen) keeps everything.
        assertEquals(SessionResult.Done, session.openProduction(project("a")))
        assertEquals(StudioWorkspace.RENDER, session.active!!.workspace)
    }

    @Test fun switchingAndClosingAreRefusedWhileChangesAreUnsaved() {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        session.update { addTitle(it, "x") }
        val refused = session.openProduction(project("b"))
        assertTrue(refused is SessionResult.UnsavedChanges)
        assertEquals("a", session.active!!.id)
        assertTrue(session.close() is SessionResult.UnsavedChanges)
        assertTrue(session.openEditorProject(ProjectKind.EDITOR, "e1", "Old edit") is SessionResult.UnsavedChanges)
    }

    @Test fun saveAndThenWritesBeforeSwitching() { runBlocking {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        session.update { addTitle(it, "x") }
        val written = mutableListOf<ProductionProject>()
        val result = session.saveAndThen(save = { written += it }) { session.openProduction(project("b")) }
        assertEquals(SessionResult.Done, result)
        assertEquals(listOf("a"), written.map { it.id.value })
        assertEquals("x", written.single().scenes.single().layers.single().properties[ProductionLayerProperties.TEXT])
        assertEquals("b", session.active!!.id)
    } }

    @Test fun aSaveOnlyAcknowledgesTheRevisionItWrote() {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        session.update { addTitle(it, "1") }
        val (_, revision) = session.pendingSave()!!
        // An edit lands while the save is being written.
        session.update { addTitle(it, "2") }
        session.markSaved("a", revision)
        assertTrue(session.active!!.dirty)
        val (latest, newRevision) = session.pendingSave()!!
        assertEquals(2, latest.scenes.single().layers.size)
        session.markSaved("a", newRevision)
        assertFalse(session.active!!.dirty)
        assertNull(session.pendingSave())
    }

    @Test fun autosaveFailureKeepsTheProjectUnsaved() { runBlocking {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        session.update { addTitle(it, "x") }
        var errors = 0
        val failing = WorkspaceAutosave(session, save = { throw java.io.IOException("disk full") }, onError = { errors++ })
        assertFalse(failing.saveNow())
        assertTrue(session.active!!.dirty)
        assertEquals(1, errors)
        val saved = mutableListOf<ProductionProject>()
        assertTrue(WorkspaceAutosave(session, save = { saved += it }).saveNow())
        assertFalse(session.active!!.dirty)
        assertEquals(SessionResult.Done, session.close())
        assertNull(session.active)
    } }

    @Test fun discardingIsExplicitAndAWorkspaceCannotSwapTheProject() {
        val session = WorkspaceSession()
        session.openProduction(project("a"))
        session.update { addTitle(it, "x") }
        assertEquals(SessionResult.Done, session.openProduction(project("b"), discardUnsaved = true))
        assertEquals("b", session.active!!.id)
        val swapped = runCatching { session.update { project("c") } }
        assertTrue(swapped.isFailure)
        assertEquals("b", session.active!!.id)
    }

    @Test fun editorProjectsShareTheOneSessionWithoutASecondDocument() {
        val session = WorkspaceSession()
        session.openEditorProject(ProjectKind.EDITOR, "e1", "Old edit")
        assertEquals("editor:e1", session.active!!.key)
        assertNull(session.active!!.production)
        assertFalse(session.update { it })
        assertEquals(SessionResult.Done, session.openProduction(project("a")))
        session.forgetIfOpen(ProjectKind.PRODUCTION, "a")
        assertNull(session.active)
    }

    @Test fun projectFilesWithoutPropertiesStillReadAndNewOnesRoundTrip() {
        val withOptions = WorkspaceSession.withExportOptions(project("a"), ProductionExportOptions(fillFrame = false, quality = 0.5f))
        val text = JsonText.write(ProductionProjectJson.write(withOptions))
        val back = ProductionProjectJson.read(JsonText.parse(text) as Json.Obj)
        assertEquals(withOptions, back)
        assertFalse(WorkspaceSession.exportOptionsOf(back).fillFrame)
        // A file written before metadata.properties existed.
        val old = JsonText.write(ProductionProjectJson.write(project("old")))
        assertFalse(old.contains("properties"))
        val oldBack = ProductionProjectJson.read(JsonText.parse(old) as Json.Obj)
        assertEquals(emptyMap<String, String>(), oldBack.metadata.properties)
        assertEquals(ProductionExportOptions(), WorkspaceSession.exportOptionsOf(oldBack))
    }
}
