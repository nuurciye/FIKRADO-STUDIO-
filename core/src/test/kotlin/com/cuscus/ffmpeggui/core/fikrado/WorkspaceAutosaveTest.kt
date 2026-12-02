package com.cuscus.ffmpeggui.core.fikrado

import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceAutosave
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession
import com.cuscus.ffmpeggui.core.production.model.ProductionProfile
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Collections

class WorkspaceAutosaveTest {
    private val project = ProductionProject(
        id = ProjectId("p"), name = "Story", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30), scenes = emptyList(), assets = emptyList(),
    )

    @Test(timeout = 20_000) fun changesAreSavedAfterTheyStopAndTheLastOneWins() { runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = WorkspaceSession()
            val saved = Collections.synchronizedList(mutableListOf<String>())
            WorkspaceAutosave(session, save = { saved += it.name }).start(scope, delayMs = 100)
            session.openProduction(project)
            session.update { it.copy(name = "One") }
            session.update { it.copy(name = "Two") }
            withTimeout(10_000) { session.state.first { it != null && !it.dirty } }
            // The burst of edits is written once, with its last state.
            assertEquals("Two", saved.last())
            assertEquals(1, saved.size)
        } finally {
            scope.cancel()
        }
    } }
}
