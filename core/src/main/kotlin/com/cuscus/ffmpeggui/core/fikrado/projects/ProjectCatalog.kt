package com.cuscus.ffmpeggui.core.fikrado.projects

import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import com.cuscus.ffmpeggui.core.production.model.ProductionProject

/** Where a project lives: each kind keeps its own file format and store. */
enum class ProjectKind { PRODUCTION, EDITOR, DRAWING }

/**
 * One line of FIKRADO Studio's single project list.
 *
 * [key] is unique across every store ("production:<id>", "editor:<id>",
 * "drawing:<id>"), so two stores may use the same id without one hiding the other.
 */
data class CatalogEntry(
    val kind: ProjectKind,
    val id: String,
    val name: String,
    val editedAtMs: Long,
    val detail: String,
) {
    val key: String get() = ProjectCatalog.key(kind, id)
}

/**
 * The one project list of FIKRADO Studio. It writes nothing. Since Phase D every
 * project is a canonical ProductionProject (ProjectDocuments); entries the older
 * readers still list (projects whose migration failed or was rolled back) appear too. No entry is ever
 * dropped: an entry is only merged with another of the very same key.
 */
object ProjectCatalog {
    fun key(kind: ProjectKind, id: String): String = kind.name.lowercase() + ":" + id

    /** The kind of a canonical project: what its content is (a production, or an editor or drawing document it holds). */
    fun kindOf(project: ProductionProject): ProjectKind = when (project.legacySource?.kind) {
        null -> ProjectKind.PRODUCTION
        LegacyProjectKind.EDITOR -> ProjectKind.EDITOR
        LegacyProjectKind.DRAWING -> ProjectKind.DRAWING
    }

    fun production(project: ProductionProject): CatalogEntry {
        val kind = kindOf(project)
        return CatalogEntry(
            kind = kind,
            id = project.id.value,
            name = project.name.ifBlank { if (kind == ProjectKind.PRODUCTION) "Production" else "Project" },
            editedAtMs = project.metadata.modifiedAtEpochMs ?: project.metadata.createdAtEpochMs ?: 0L,
            detail = when (kind) {
                ProjectKind.PRODUCTION -> "Production · ${project.settings.width}×${project.settings.height}"
                ProjectKind.EDITOR -> "Editor project · ${project.assets.size} media"
                ProjectKind.DRAWING -> "Drawing"
            },
        )
    }

    /**
     * [canonical] are the canonical projects (every kind); [others] what the older
     * readers list (editor projects and drawings not migrated yet, cards with their
     * thumbnails). An older entry with the same key as a canonical one is the same
     * project and is shown once, with the canonical data — keys did not change when
     * projects were migrated, so nothing is listed twice and nothing disappears.
     */
    fun entries(canonical: List<ProductionProject>, others: List<CatalogEntry>): List<CatalogEntry> {
        val owned = canonical.map(::production).associateBy { it.key }
        val older = others.filter { it.key !in owned }
            .groupBy { it.key }
            .map { (_, same) -> same.maxBy { it.editedAtMs } }
        return (owned.values + older)
            .sortedWith(compareByDescending<CatalogEntry> { it.editedAtMs }.thenBy { it.name.lowercase() }.thenBy { it.key })
    }
}
