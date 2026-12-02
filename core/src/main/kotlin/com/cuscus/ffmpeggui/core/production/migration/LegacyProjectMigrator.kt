package com.cuscus.ffmpeggui.core.production.migration

import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionProjectJson
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.persistence.ProductionProjectRepository
import kotlin.coroutines.cancellation.CancellationException

/** What happened to one older document in a migration run. */
data class MigrationOutcome(
    val ref: LegacyRef,
    val state: MigrationState,
    /** True when this run wrote or removed something for it. */
    val changed: Boolean,
    val message: String? = null,
)

data class MigrationReport(val outcomes: List<MigrationOutcome>) {
    val migrated: List<MigrationOutcome> get() = outcomes.filter { it.changed && it.state == MigrationState.VERIFIED }
    val problems: List<MigrationOutcome> get() = outcomes.filter { it.state == MigrationState.FAILED || it.state == MigrationState.CONFLICT }
}

/**
 * Makes every older project document (editor projects, drawings) a canonical
 * [ProductionProject], keeping its id. Versioned ([VERSION]), deterministic and
 * idempotent: running it again changes nothing that is already migrated.
 *
 * Safety:
 *  - the originals are only read, never written, moved or deleted;
 *  - each step is noted in the [journal] first (PENDING, WRITTEN, VERIFIED), so a
 *    run interrupted at any point is finished or redone by the next one;
 *  - a canonical document counts only once it has been read back and checked
 *    against the original (same id, kind, checksum, verbatim content) and the
 *    original was not changed meanwhile;
 *  - a failed check removes only the canonical copy this run wrote, and the
 *    project keeps opening from its original through the older reader;
 *  - nothing that is already there is overwritten: an id used by another project,
 *    or an original changed after its canonical copy was edited, is a CONFLICT;
 *  - [rollback] sets the canonical document aside in the [recovery] area (it is
 *    not deleted) and the original is used again.
 *
 * Not thread-safe by itself: ProjectDocuments runs it under the same lock as saves.
 */
class LegacyProjectMigrator(
    private val repository: ProductionProjectRepository,
    private val originals: LegacyOriginals,
    private val journal: MigrationJournal,
    private val recovery: RecoveryArea,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxAutomaticAttempts: Int = 3,
) {
    companion object {
        /** Raised whenever what a migration writes changes; recorded in every canonical document. */
        const val VERSION = 1
    }

    suspend fun migrateAll(): MigrationReport {
        val records = journal.load().toMutableMap()
        val outcomes = originals.list().sortedBy { it.key }.mapNotNull { ref -> migrate(ref, records, manual = false) }
        return MigrationReport(outcomes)
    }

    /** Tries [kind]/[id] again now, even after failures or a rollback. */
    suspend fun retry(kind: LegacyProjectKind, id: String): MigrationOutcome? {
        val records = journal.load().toMutableMap()
        val ref = originals.list().firstOrNull { it.kind == kind && it.id == id } ?: return null
        return migrate(ref, records, manual = true)
    }

    /**
     * Goes back to the original of [kind]/[id]: its canonical document is set
     * aside (kept, with every edit made since, in the recovery area) and the
     * original, which was never changed, is what opens again.
     */
    suspend fun rollback(kind: LegacyProjectKind, id: String): MigrationOutcome? {
        val records = journal.load().toMutableMap()
        val ref = originals.list().firstOrNull { it.kind == kind && it.id == id } ?: return null
        originals.read(ref) ?: return null
        val canonical = loadOrNull(id) ?: return null
        val source = canonical.legacySource ?: return null
        if (source.kind != kind || source.originalLocation.isBlank()) return null
        val kept = recovery.keep("${ref.key}-${clock()}.json", ProductionProjectJson.encode(canonical))
        repository.delete(ProjectId(id))
        note(records, ref, MigrationState.ROLLED_BACK, source.originalChecksumSha256, "Canonical copy kept at $kept")
        return MigrationOutcome(ref, MigrationState.ROLLED_BACK, changed = true, message = kept)
    }

    /** The user deleted [kind]/[id]: an original left on disk must not bring it back. */
    suspend fun markDeleted(kind: LegacyProjectKind, id: String) {
        val records = journal.load().toMutableMap()
        val ref = LegacyRef(kind, id, "")
        note(records, ref, MigrationState.DELETED, records[ref.key]?.originalChecksum ?: "", null)
    }

    private suspend fun migrate(ref: LegacyRef, records: MutableMap<String, MigrationRecord>, manual: Boolean): MigrationOutcome? {
        val record = records[ref.key]
        when {
            record?.state == MigrationState.DELETED -> return null
            record?.state == MigrationState.ROLLED_BACK && !manual ->
                return MigrationOutcome(ref, MigrationState.ROLLED_BACK, changed = false, message = record.message)
        }
        val document = originals.read(ref) ?: return null
        val checksum = LegacyDocumentConverter.sha256(document.text)
        // Tried often enough: not again by itself, unless the original has changed since (saved again the old way).
        if (record?.state == MigrationState.FAILED && !manual && record.attempts >= maxAutomaticAttempts && record.originalChecksum == checksum) {
            return MigrationOutcome(ref, MigrationState.FAILED, changed = false, message = record.message)
        }

        val existing = try {
            repository.load(ProjectId(ref.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return conflict(records, ref, checksum, "The canonical document of this id cannot be read (${e.message}); both files are left as they are.")
        }

        if (existing != null) {
            val source = existing.legacySource
                ?: return conflict(records, ref, checksum, "A production project already uses this id; the original is left as it is.")
            if (source.kind != ref.kind) {
                return conflict(records, ref, checksum, "A ${source.kind.name.lowercase()} project already uses this id.")
            }
            if (source.originalChecksumSha256 == checksum) {
                // Written by an earlier run: verified already (idempotent), or interrupted before the check.
                if (record?.state == MigrationState.VERIFIED && record.originalChecksum == checksum) {
                    return MigrationOutcome(ref, MigrationState.VERIFIED, changed = false)
                }
                val problem = verify(ref, checksum, expectedDocument = null)
                return if (problem == null) {
                    note(records, ref, MigrationState.VERIFIED, checksum, null)
                    MigrationOutcome(ref, MigrationState.VERIFIED, changed = true)
                } else {
                    fail(records, ref, checksum, record, problem)
                }
            }
            // The original changed after it was migrated (an older version of the app wrote it).
            val pristine = LegacyDocumentConverter.sha256(source.document) == source.originalChecksumSha256
            if (!pristine) {
                return conflict(
                    records, ref, checksum,
                    "The original changed after migration and the project was also edited here; the edited project is kept and the original is left as it is.",
                )
            }
            recovery.keep("${ref.key}-superseded-${clock()}.json", ProductionProjectJson.encode(existing))
            return write(ref, document, checksum, records, record, wroteBefore = true)
        }
        return write(ref, document, checksum, records, record, wroteBefore = false)
    }

    private suspend fun write(
        ref: LegacyRef,
        document: LegacyDocument,
        checksum: String,
        records: MutableMap<String, MigrationRecord>,
        record: MigrationRecord?,
        wroteBefore: Boolean,
    ): MigrationOutcome {
        val canonical = try {
            LegacyDocumentConverter.toCanonical(document, VERSION, checksum)
        } catch (e: LegacyDocumentConverter.Unreadable) {
            return fail(records, ref, checksum, record, e.message ?: "Unreadable document")
        }
        note(records, ref, MigrationState.PENDING, checksum, null, attempts = (record?.attempts ?: 0))
        try {
            repository.save(canonical)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            removeOwnCopy(ref, checksum, document.text)
            return fail(records, ref, checksum, record, "Could not write the canonical document: ${e.message}")
        }
        note(records, ref, MigrationState.WRITTEN, checksum, null, attempts = (record?.attempts ?: 0))
        val problem = verify(ref, checksum, expectedDocument = document.text)
        if (problem != null) {
            removeOwnCopy(ref, checksum, document.text)
            return fail(records, ref, checksum, record, problem)
        }
        note(records, ref, MigrationState.VERIFIED, checksum, if (wroteBefore) "Migrated again: the original had changed" else null)
        return MigrationOutcome(ref, MigrationState.VERIFIED, changed = true)
    }

    /** Null when the canonical document of [ref] reads back as it should and the original is unchanged; else why not. */
    private suspend fun verify(ref: LegacyRef, checksum: String, expectedDocument: String?): String? {
        val back = try {
            repository.load(ProjectId(ref.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "The canonical document does not read back: ${e.message}"
        } ?: return "The canonical document is missing after it was written."
        val source = back.legacySource ?: return "The canonical document lost its legacy source."
        if (back.id.value != ref.id) return "The canonical document has another id."
        if (source.kind != ref.kind) return "The canonical document is of another kind."
        if (source.originalChecksumSha256 != checksum) return "The canonical document names another original."
        if (expectedDocument != null && source.document != expectedDocument) return "The canonical document's content differs from the original."
        val again = originals.read(ref) ?: return "The original disappeared during migration."
        if (LegacyDocumentConverter.sha256(again.text) != checksum) return "The original changed during migration."
        return null
    }

    /** Removes the canonical copy of [ref] only when it is exactly the one this run wrote. */
    private suspend fun removeOwnCopy(ref: LegacyRef, checksum: String, text: String) {
        val stored = loadOrNull(ref.id) ?: return
        val source = stored.legacySource ?: return
        if (source.kind == ref.kind && source.originalChecksumSha256 == checksum && source.document == text) {
            runCatching { repository.delete(ProjectId(ref.id)) }
        }
    }

    private suspend fun loadOrNull(id: String): ProductionProject? = try {
        repository.load(ProjectId(id))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun fail(
        records: MutableMap<String, MigrationRecord>,
        ref: LegacyRef,
        checksum: String,
        record: MigrationRecord?,
        message: String,
    ): MigrationOutcome {
        note(records, ref, MigrationState.FAILED, checksum, message, attempts = (record?.attempts ?: 0) + 1)
        return MigrationOutcome(ref, MigrationState.FAILED, changed = false, message = message)
    }

    private suspend fun conflict(
        records: MutableMap<String, MigrationRecord>,
        ref: LegacyRef,
        checksum: String,
        message: String,
    ): MigrationOutcome {
        note(records, ref, MigrationState.CONFLICT, checksum, message)
        return MigrationOutcome(ref, MigrationState.CONFLICT, changed = false, message = message)
    }

    private suspend fun note(
        records: MutableMap<String, MigrationRecord>,
        ref: LegacyRef,
        state: MigrationState,
        checksum: String,
        message: String?,
        attempts: Int = 0,
    ) {
        records[ref.key] = MigrationRecord(ref.kind, ref.id, state, checksum, VERSION, attempts, message, clock())
        journal.save(records.toMap())
    }
}
