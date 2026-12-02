package com.cuscus.ffmpeggui.core.fikrado

import com.cuscus.ffmpeggui.core.fikrado.projects.CatalogEntry
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectCatalog
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind
import com.cuscus.ffmpeggui.core.production.model.ProductionProfile
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.model.ProjectMetadata
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectCatalogTest {
    private fun production(id: String, edited: Long?, created: Long? = null) = ProductionProject(
        id = ProjectId(id), name = "P $id", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30), scenes = emptyList(), assets = emptyList(),
        metadata = ProjectMetadata(createdAtEpochMs = created, modifiedAtEpochMs = edited),
    )

    private fun editor(id: String, edited: Long, kind: ProjectKind = ProjectKind.EDITOR) =
        CatalogEntry(kind, id, "E $id", edited, "Editor")

    @Test fun everyProjectOfEveryStoreIsListedNewestFirst() {
        val productions = listOf(production("a", 300), production("b", null, created = 100), production("c", null))
        val others = listOf(editor("x", 200), editor("y", 400), editor("d1", 50, ProjectKind.DRAWING))
        val list = ProjectCatalog.entries(productions, others)
        assertEquals(productions.size + others.size, list.size)
        assertEquals(
            listOf("editor:y", "production:a", "editor:x", "production:b", "drawing:d1", "production:c"),
            list.map { it.key },
        )
    }

    @Test fun theSameIdInTwoStoresKeepsBothProjects() {
        val list = ProjectCatalog.entries(
            listOf(production("same", 10)),
            listOf(editor("same", 20), editor("same", 30, ProjectKind.DRAWING)),
        )
        assertEquals(3, list.size)
        assertEquals(setOf("production:same", "editor:same", "drawing:same"), list.map { it.key }.toSet())
    }

    @Test fun anEntryListedTwiceByItsStoreAppearsOnce() {
        val list = ProjectCatalog.entries(emptyList(), listOf(editor("x", 10), editor("x", 20)))
        assertEquals(1, list.size)
        assertEquals(20L, list.single().editedAtMs)
    }

    @Test fun readingTheStoresChangesNothing() {
        val productions = listOf(production("a", 1))
        val before = productions.toList()
        ProjectCatalog.entries(productions, emptyList())
        assertEquals(before, productions)
    }
}
