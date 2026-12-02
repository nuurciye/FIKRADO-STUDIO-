package com.cuscus.ffmpeggui.core.fikrado.workspace

import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectCatalog
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The workspaces of FIKRADO Studio's Studio section; all of them edit the one active project. */
enum class StudioWorkspace(val title: String) {
    SCENE("Scene"),
    VIDEO("Video"),
    EFFECTS("Effects"),
    MOTION("Motion"),
    AUDIO("Audio"),
    TYPOGRAPHY("Typography"),
    RENDER("Render"),
}

/**
 * The project open in the Studio.
 *
 * A production's document is held here ([production]); an inherited editor project
 * (or SVG drawing) is held by its editor, which saves it in its own store — the session
 * then records only which project it is, so that both kinds share one notion of
 * "the open project" without a second document model.
 */
data class ActiveProject(
    val kind: ProjectKind,
    val id: String,
    val name: String,
    val production: ProductionProject? = null,
    /** Raised by every change; a save is acknowledged for the revision it wrote. */
    val revision: Long = 0L,
    val savedRevision: Long = 0L,
    val workspace: StudioWorkspace = StudioWorkspace.SCENE,
) {
    val key: String get() = ProjectCatalog.key(kind, id)
    val dirty: Boolean get() = revision != savedRevision
}

/** What happened to a request to open, switch or close. */
sealed interface SessionResult {
    data object Done : SessionResult
    /** The open production has changes not yet saved: save it first (see [WorkspaceSession.saveAndThen]). */
    data class UnsavedChanges(val project: ActiveProject) : SessionResult
}

/**
 * The single source of truth for the Studio's open project. Every workspace reads
 * [state] and writes through [update]; nothing else holds a copy that could drift.
 *
 * Rules:
 * - one project open at a time; opening another, or closing, while the open
 *   production has unsaved changes is refused with [SessionResult.UnsavedChanges]
 *   (unless the caller saves first, or explicitly discards);
 * - every [update] raises the revision; [markSaved] clears "unsaved" only for the
 *   revision that was written, so an edit made during a save is never lost;
 * - the selected workspace belongs to the session, so moving between workspaces or
 *   screens never resets it.
 *
 * Thread-safe; plain Kotlin (no Android), tested on the JVM.
 */
class WorkspaceSession {
    private val lock = Any()
    private val mutableState = MutableStateFlow<ActiveProject?>(null)
    val state: StateFlow<ActiveProject?> = mutableState.asStateFlow()

    val active: ActiveProject? get() = mutableState.value

    /** Opens a production (from the Project Catalog or just created). */
    /**
     * Opens canonical [project]. Its kind comes from its content: a production, or
     * an editor project or drawing whose document it holds (see ProjectDocuments).
     */
    fun openProduction(project: ProductionProject, discardUnsaved: Boolean = false): SessionResult =
        open(ActiveProject(ProjectCatalog.kindOf(project), project.id.value, project.name, production = project), discardUnsaved)

    /**
     * Records that an editor project or drawing is the open project. With its
     * [canonical] project (the normal case since Phase D) every workspace sees the
     * same canonical data; without it (a project whose migration failed and that
     * opens from its original) only its editor holds the document.
     */
    fun openEditorProject(
        kind: ProjectKind,
        id: String,
        name: String,
        discardUnsaved: Boolean = false,
        canonical: ProductionProject? = null,
    ): SessionResult {
        require(kind != ProjectKind.PRODUCTION) { "Productions open with openProduction." }
        require(canonical == null || (canonical.id.value == id && ProjectCatalog.kindOf(canonical) == kind)) {
            "The canonical project must be the same project."
        }
        return open(ActiveProject(kind, id, canonical?.name ?: name, production = canonical), discardUnsaved)
    }

    private fun open(next: ActiveProject, discardUnsaved: Boolean): SessionResult = synchronized(lock) {
        val current = mutableState.value
        if (current != null && current.key == next.key) {
            // The same project again: keep the session (and its unsaved edits and workspace).
            // Only its canonical data is attached when it was opened without it.
            if (current.production == null && next.production != null) {
                mutableState.value = current.copy(production = next.production, name = next.name)
            }
            return SessionResult.Done
        }
        if (current != null && current.dirty && !discardUnsaved) return SessionResult.UnsavedChanges(current)
        mutableState.value = next
        SessionResult.Done
    }

    /**
     * Changes the open production. [transform] receives the current document and
     * returns the new one; it must keep the project's id.
     */
    fun update(transform: (ProductionProject) -> ProductionProject): Boolean = synchronized(lock) {
        val current = mutableState.value ?: return false
        val production = current.production ?: return false
        val changed = transform(production)
        require(changed.id == production.id) { "A workspace cannot replace the open project with another one." }
        if (changed == production) return true
        mutableState.value = current.copy(production = changed, name = changed.name, revision = current.revision + 1)
        true
    }

    /** Selects the workspace shown for the open project. */
    fun select(workspace: StudioWorkspace) = synchronized(lock) {
        val current = mutableState.value ?: return@synchronized
        if (current.workspace != workspace) mutableState.value = current.copy(workspace = workspace)
    }

    /** The open production and its revision, to be written; null when there is nothing to save. */
    fun pendingSave(): Pair<ProductionProject, Long>? = synchronized(lock) {
        val current = mutableState.value ?: return null
        val production = current.production ?: return null
        if (!current.dirty) null else production to current.revision
    }

    /** Acknowledges that [revision] of project [projectId] was written. Later edits stay unsaved. */
    fun markSaved(projectId: String, revision: Long) = synchronized(lock) {
        val current = mutableState.value ?: return@synchronized
        if (current.id != projectId || current.kind != ProjectKind.PRODUCTION) return@synchronized
        if (revision > current.savedRevision && revision <= current.revision) {
            mutableState.value = current.copy(savedRevision = revision)
        }
    }

    /** Closes the open project; refused while it has unsaved changes unless [discardUnsaved]. */
    fun close(discardUnsaved: Boolean = false): SessionResult = synchronized(lock) {
        val current = mutableState.value ?: return SessionResult.Done
        if (current.dirty && !discardUnsaved) return SessionResult.UnsavedChanges(current)
        mutableState.value = null
        SessionResult.Done
    }

    /** Writes the open production if it has unsaved changes (with [save]), then runs [then]. */
    suspend fun saveAndThen(save: suspend (ProductionProject) -> Unit, then: () -> SessionResult): SessionResult {
        val pending = pendingSave()
        if (pending != null) {
            save(pending.first)
            markSaved(pending.first.id.value, pending.second)
        }
        return then()
    }

    /** A project of the catalog was deleted from its store: if it is the open one, the session lets go of it. */
    fun forgetIfOpen(kind: ProjectKind, id: String) = synchronized(lock) {
        val current = mutableState.value ?: return@synchronized
        if (current.kind == kind && current.id == id) mutableState.value = null
    }

    companion object {
        private const val EXPORT_PREFIX = "export."

        /** The finishing choices the Effects and Render workspaces keep in the project. */
        fun exportOptionsOf(project: ProductionProject): ProductionExportOptions =
            ProductionExportOptions.from(
                project.metadata.properties
                    .filterKeys { it.startsWith(EXPORT_PREFIX) }
                    .mapKeys { it.key.removePrefix(EXPORT_PREFIX) },
            )

        fun withExportOptions(project: ProductionProject, options: ProductionExportOptions): ProductionProject =
            project.copy(
                metadata = project.metadata.copy(
                    properties = project.metadata.properties.filterKeys { !it.startsWith(EXPORT_PREFIX) } +
                        options.toMap().mapKeys { EXPORT_PREFIX + it.key },
                ),
            )
    }
}
