package com.cuscus.ffmpeggui.core.production.migration

import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import com.cuscus.ffmpeggui.core.project.Json
import com.cuscus.ffmpeggui.core.project.JsonText
import com.cuscus.ffmpeggui.core.project.jsonObject
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Where one older document is on its way to becoming canonical. */
enum class MigrationState {
    /** About to write its canonical document; nothing written yet (or interrupted while writing). */
    PENDING,

    /** Canonical document written, not yet read back and checked (or interrupted before the check). */
    WRITTEN,

    /** Canonical document written, read back and checked against the untouched original: the canonical one owns it. */
    VERIFIED,

    /** Could not be migrated; the original is untouched and still opened through the older reader. */
    FAILED,

    /** Both an original and a canonical document claim the id and they disagree; neither is changed. */
    CONFLICT,

    /** The user went back to the original; it is not migrated again until asked. */
    ROLLED_BACK,

    /** The user deleted the project: an original left behind must not bring it back. */
    DELETED,
}

data class MigrationRecord(
    val kind: LegacyProjectKind,
    val id: String,
    val state: MigrationState,
    /** SHA-256 of the original when this record was written. */
    val originalChecksum: String,
    val migratorVersion: Int,
    val attempts: Int = 0,
    val message: String? = null,
    val updatedAtMs: Long = 0L,
) {
    val key: String get() = LegacyRef.key(kind, id)
}

/** The migration's own durable notes: written before and after every step, so an interrupted run can be finished safely. */
interface MigrationJournal {
    suspend fun load(): Map<String, MigrationRecord>
    suspend fun save(records: Map<String, MigrationRecord>)
}

/** Keeps a canonical document set aside (rollback, a superseded migration) instead of deleting it. */
interface RecoveryArea {
    suspend fun keep(name: String, text: String): String
}

class InMemoryMigrationJournal : MigrationJournal {
    var records: Map<String, MigrationRecord> = emptyMap()
    var saves = 0
    override suspend fun load(): Map<String, MigrationRecord> = records
    override suspend fun save(records: Map<String, MigrationRecord>) {
        saves++
        this.records = records
    }
}

/** The journal as one JSON file, replaced atomically on every save. */
class JsonFileMigrationJournal(private val file: File) : MigrationJournal {
    override suspend fun load(): Map<String, MigrationRecord> {
        if (!file.isFile) return emptyMap()
        val root = try {
            JsonText.parse(file.readText(Charsets.UTF_8)) as? Json.Obj
        } catch (e: Exception) {
            // A journal that cannot be read is set aside, never trusted or overwritten blindly:
            // every document is then checked again against what is on disk.
            file.copyTo(File(file.parentFile, "${file.name}.unreadable-${System.currentTimeMillis()}"), overwrite = false)
            null
        } ?: return emptyMap()
        return root.list("records", emptyList()) { value ->
            val o = value as? Json.Obj ?: return@list null
            val kind = LegacyProjectKind.entries.firstOrNull { it.name == o.stringOrNull("kind") } ?: return@list null
            val state = MigrationState.entries.firstOrNull { it.name == o.stringOrNull("state") } ?: return@list null
            MigrationRecord(
                kind = kind,
                id = o.stringOrNull("id") ?: return@list null,
                state = state,
                originalChecksum = o.string("originalChecksum", ""),
                migratorVersion = o.int("migratorVersion", 0),
                attempts = o.int("attempts", 0),
                message = o.stringOrNull("message"),
                updatedAtMs = o.long("updatedAtMs", 0L),
            )
        }.associateBy { it.key }
    }

    override suspend fun save(records: Map<String, MigrationRecord>) {
        val dir = file.parentFile
        if (dir != null && !dir.exists() && !dir.mkdirs()) throw IOException("Could not create $dir")
        val text = JsonText.write(jsonObject {
            put("kind", "FIKRADO migration journal")
            put("version", 1)
            putList("records", records.values.sortedBy { it.key }) { r ->
                jsonObject {
                    put("kind", r.kind.name)
                    put("id", r.id)
                    put("state", r.state.name)
                    put("originalChecksum", r.originalChecksum)
                    put("migratorVersion", r.migratorVersion)
                    put("attempts", r.attempts)
                    put("message", r.message)
                    put("updatedAtMs", r.updatedAtMs)
                }
            }
        }) + "\n"
        atomicWrite(file, text)
    }
}

class DirectoryRecoveryArea(private val directory: File) : RecoveryArea {
    override suspend fun keep(name: String, text: String): String {
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create $directory")
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        var target = File(directory, safe)
        var n = 1
        while (target.exists()) target = File(directory, "${safe.substringBeforeLast('.')}-${n++}.${safe.substringAfterLast('.', "json")}")
        atomicWrite(target, text)
        return target.path
    }
}

class InMemoryRecoveryArea : RecoveryArea {
    val kept = LinkedHashMap<String, String>()
    override suspend fun keep(name: String, text: String): String {
        var key = name
        var n = 1
        while (key in kept) key = "$name-${n++}"
        kept[key] = text
        return key
    }
}

internal fun atomicWrite(target: File, text: String) {
    val temporary = File(target.parentFile, ".${target.name}.part")
    try {
        temporary.writeText(text, Charsets.UTF_8)
        try {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (temporary.exists()) temporary.delete()
    }
}
