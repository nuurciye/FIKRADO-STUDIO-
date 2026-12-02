package com.cuscus.ffmpeggui.core.production.migration

import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.persistence.ProductionProjectRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** Where a document save went. */
enum class DocumentSaveTarget {
    /** Into its canonical ProductionProject (the normal case). */
    CANONICAL,

    /** Into its original file, because it is not migrated yet (failed, rolled back): it keeps working as before. */
    ORIGINAL,
}

/**
 * The one owner of every project document of FIKRADO Studio.
 *
 * All projects — productions, editor projects, drawings — are canonical
 * [ProductionProject]s in one repository, under their own ids. The editor and the
 * drawing editor keep their own document formats, but read and write them only
 * through [document] and [saveDocument], which keep them inside the canonical
 * project ([ProductionProject.legacySource]). The Studio workspaces save through
 * [saveProduction], which never overwrites a document an editor saved meanwhile.
 * One lock orders all of it together with the [migrator], so a save and a
 * migration of the same project never interleave.
 */
class ProjectDocuments(
    private val repository: ProductionProjectRepository,
    private val originals: LegacyOriginals,
    private val journal: MigrationJournal,
    recovery: RecoveryArea,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val migrator = LegacyProjectMigrator(repository, originals, journal, recovery, clock)

    private val _migration = MutableStateFlow<Map<String, MigrationRecord>>(emptyMap())

    /** The migration journal as last read: failures and conflicts are shown from here. */
    val migration: StateFlow<Map<String, MigrationRecord>> = _migration.asStateFlow()

    private val _unreadable = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Canonical files that could not be read on the last listing (file name to why): shown, never deleted. */
    val unreadable: StateFlow<Map<String, String>> = _unreadable.asStateFlow()

    /** Migrates every older document not migrated yet (see LegacyProjectMigrator). Safe to call at every start. */
    suspend fun migrate(): MigrationReport = lock.withLock {
        try {
            migrator.migrateAll()
        } finally {
            _migration.value = journal.load()
        }
    }

    suspend fun retryMigration(kind: LegacyProjectKind, id: String): MigrationOutcome? = lock.withLock {
        try {
            migrator.retry(kind, id)
        } finally {
            _migration.value = journal.load()
        }
    }

    suspend fun rollbackMigration(kind: LegacyProjectKind, id: String): MigrationOutcome? = lock.withLock {
        try {
            migrator.rollback(kind, id)
        } finally {
            _migration.value = journal.load()
        }
    }

    /** Every canonical project that can be read. */
    suspend fun all(): List<ProductionProject> = lock.withLock {
        val problems = LinkedHashMap<String, String>()
        repository.loadReadable { name, e -> problems[name] = e.message ?: e.toString() }
            .also { _unreadable.value = problems }
    }

    /** The canonical projects whose content is a [kind] document. */
    suspend fun all(kind: LegacyProjectKind): List<ProductionProject> = all().filter { it.legacySource?.kind == kind }

    suspend fun project(id: String): ProductionProject? = lock.withLock { loadOrNull(id) }

    /**
     * The text of [kind] document [id] as its canonical project holds it, or null
     * when no canonical project owns it (then it is read from its original, the
     * older way: not migrated yet, failed, rolled back).
     */
    suspend fun document(kind: LegacyProjectKind, id: String): String? = lock.withLock {
        loadOrNull(id)?.legacySource?.takeIf { it.kind == kind }?.document
    }

    /**
     * Saves [text] as [kind] document [id]: into its canonical project when one owns
     * it; into the original through [writeOriginal] when only an original exists
     * ([originalExists]; not migrated yet); and as a new canonical project when the
     * document is new. Checked before writing: an editor project whose text does not
     * read as one is refused, so a bad save never replaces a good document. A
     * production or a project of another kind with the same id is never overwritten.
     */
    suspend fun saveDocument(
        kind: LegacyProjectKind,
        id: String,
        text: String,
        attributes: Map<String, String> = emptyMap(),
        originalExists: suspend () -> Boolean,
        writeOriginal: suspend () -> Unit,
    ): DocumentSaveTarget = lock.withLock {
        val current = repository.load(ProjectId(id))
        val source = current?.legacySource
        if (current != null && (source == null || source.kind != kind)) {
            throw IllegalStateException("Project '$id' is a ${source?.kind?.name?.lowercase() ?: "production"} project; it is not overwritten.")
        }
        if (current == null && originalExists()) {
            writeOriginal()
            return@withLock DocumentSaveTarget.ORIGINAL
        }
        val projected = LegacyDocumentConverter.toCanonical(
            LegacyDocument(LegacyRef(kind, id, source?.originalLocation ?: ""), text, attributes),
            migratorVersion = source?.migratorVersion ?: LegacyProjectMigrator.VERSION,
            originalChecksum = source?.originalChecksumSha256 ?: "",
            originalLocation = source?.originalLocation ?: "",
        )
        val merged = if (current == null) {
            projected.copy(metadata = projected.metadata.copy(modifiedAtEpochMs = projected.metadata.modifiedAtEpochMs ?: clock()))
        } else {
            // The document is the editor's; what the Studio workspaces chose stays theirs.
            current.copy(
                name = projected.name,
                assets = projected.assets,
                metadata = current.metadata.copy(
                    modifiedAtEpochMs = projected.metadata.modifiedAtEpochMs ?: clock(),
                    createdAtEpochMs = current.metadata.createdAtEpochMs ?: projected.metadata.createdAtEpochMs,
                ),
                legacySource = projected.legacySource!!.copy(attributes = source!!.attributes + projected.legacySource.attributes),
            )
        }
        repository.save(merged)
        DocumentSaveTarget.CANONICAL
    }

    /**
     * Saves [project] as the Studio workspaces changed it. For a project that holds
     * an editor or drawing document, that document and the media read from it are
     * taken from what is stored now: an editor save made meanwhile is never undone.
     */
    suspend fun saveProduction(project: ProductionProject) = lock.withLock {
        val stored = loadOrNull(project.id.value)
        val storedSource = stored?.legacySource
        val toSave = when {
            storedSource != null -> project.copy(legacySource = storedSource, assets = stored.assets)
            project.legacySource != null && stored == null -> project
            else -> project.copy(legacySource = null)
        }
        repository.save(toSave)
    }

    /**
     * Deletes project [id] (the user asked). When it held a [kind] document, the
     * journal notes it, so an original left behind does not bring it back.
     */
    suspend fun delete(id: String, kind: LegacyProjectKind? = null) = lock.withLock {
        val stored = loadOrNull(id)
        val documentKind = kind ?: stored?.legacySource?.kind
        if (documentKind != null) {
            migrator.markDeleted(documentKind, id)
            _migration.value = journal.load()
        }
        repository.delete(ProjectId(id))
    }

    private suspend fun loadOrNull(id: String): ProductionProject? = try {
        repository.load(ProjectId(id))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
