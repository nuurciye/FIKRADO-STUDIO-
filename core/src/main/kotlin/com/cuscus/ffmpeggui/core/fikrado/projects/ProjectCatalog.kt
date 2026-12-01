package com.cuscus.ffmpeggui.core.fikrado.projects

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
 * The one project list of FIKRADO Studio. It reads the stores as they are and
 * writes nothing: productions (ProductionProjectRepository), editor projects and
 * SVG drawings (the inherited stores) all appear, newest first. No entry is ever
 * dropped: an entry is only merged with another of the very same key.
 */
object ProjectCatalog {
    fun key(kind: ProjectKind, id: String): String = kind.name.lowercase() + ":" + id

    fun production(project: ProductionProject): CatalogEntry = CatalogEntry(
        kind = ProjectKind.PRODUCTION,
        id = project.id.value,
        name = project.name.ifBlank { "Production" },
        editedAtMs = project.metadata.modifiedAtEpochMs ?: project.metadata.createdAtEpochMs ?: 0L,
        detail = "Production · ${project.settings.width}×${project.settings.height}",
    )

    fun entries(productions: List<ProductionProject>, others: List<CatalogEntry>): List<CatalogEntry> =
        (productions.map(::production) + others)
            .groupBy { it.key }
            .map { (_, same) -> same.maxBy { it.editedAtMs } }
            .sortedWith(compareByDescending<CatalogEntry> { it.editedAtMs }.thenBy { it.name.lowercase() }.thenBy { it.key })
}
