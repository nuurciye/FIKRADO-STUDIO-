package com.cuscus.ffmpeggui.core.production.migration

import com.cuscus.ffmpeggui.core.fikrado.projects.CatalogEntry
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectCatalog
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession
import com.cuscus.ffmpeggui.core.production.model.*
import com.cuscus.ffmpeggui.core.production.persistence.JsonFileProductionProjectRepository
import com.cuscus.ffmpeggui.core.production.persistence.ProductionProjectRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Phase D: every older project document becomes a canonical ProductionProject,
 * safely. The fixtures under test/resources/legacy-fixtures are files in the exact
 * formats the app wrote: editor projects (full, minimal/older, with a nested edit),
 * an SVG drawing with its name, a half-written project.json and one whose id does
 * not match its folder.
 */
class LegacyProjectMigrationTest {
    private val root: File = Files.createTempDirectory("fikrado-migration").toFile()
    private val files = File(root, "files")
    private val canonicalDir = File(files, "production-projects")
    private val journalFile = File(files, "migration/journal.json")
    private val recoveryDir = File(files, "migration/recovery")

    private val full = "7b1e2c90-0d4f-4a57-9a8e-3f0c11aa0001"
    private val minimal = "5c6d7e8f-1111-4222-8333-944455556666"
    private val nested = "0f0f0f0f-aaaa-4bbb-8ccc-dddddddddddd"
    private val halfWritten = "c0ffee00-0000-4000-8000-000000000bad"
    private val wrongId = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
    private val drawing = "d7a1b2c3-4d5e-4f60-8a1b-2c3d4e5f6a7b"

    init {
        val fixtures = File(requireNotNull(javaClass.getResource("/legacy-fixtures/projects")) { "fixtures missing" }.toURI()).parentFile
        fixtures.copyRecursively(files)
    }

    @After fun cleanUp() { root.deleteRecursively() }

    private fun documents(
        repository: ProductionProjectRepository = JsonFileProductionProjectRepository(canonicalDir),
        originals: LegacyOriginals = FileLegacyOriginals(files),
        journal: MigrationJournal = JsonFileMigrationJournal(journalFile),
    ) = ProjectDocuments(repository, originals, journal, DirectoryRecoveryArea(recoveryDir), clock = { 1_800_000_000_000L })

    /** Every file of the original stores, with a hash of its bytes. */
    private fun originalsSnapshot(): Map<String, String> =
        listOf(File(files, "projects"), File(files, "drawings")).flatMap { dir -> dir.walkTopDown().filter { it.isFile }.toList() }
            .associate { it.relativeTo(files).path to sha(it.readBytes()) }

    private fun canonicalSnapshot(): Map<String, String> =
        canonicalDir.listFiles().orEmpty().filter { it.isFile }.associate { it.name to sha(it.readBytes()) }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun originalText(kind: LegacyProjectKind, id: String) = File(files, FileLegacyOriginals.location(kind, id)).readText()

    @Test fun everyLegacyProjectTypeBecomesCanonicalWithItsIdAndContent() = runBlocking {
        val docs = documents()
        val report = docs.migrate()
        val states = report.outcomes.associate { it.ref.key to it.state }
        assertEquals(MigrationState.VERIFIED, states["editor:$full"])
        assertEquals(MigrationState.VERIFIED, states["editor:$minimal"])
        assertEquals(MigrationState.VERIFIED, states["editor:$nested"])
        assertEquals(MigrationState.VERIFIED, states["drawing:$drawing"])
        assertEquals(MigrationState.FAILED, states["editor:$halfWritten"])
        assertEquals(MigrationState.FAILED, states["editor:$wrongId"])
        assertEquals(2, report.problems.size)

        val beach = requireNotNull(docs.project(full))
        assertEquals(ProjectId(full), beach.id)
        assertEquals("beach-day.mp4", beach.name)
        assertEquals(1761984000000L, beach.metadata.createdAtEpochMs)
        assertEquals(1762070400000L, beach.metadata.modifiedAtEpochMs)
        val source = requireNotNull(beach.legacySource)
        assertEquals(LegacyProjectKind.EDITOR, source.kind)
        assertEquals("FFmpeg GUI project", source.format)
        assertEquals(1, source.formatVersion)
        assertEquals("projects/$full/project.json", source.originalLocation)
        // Verbatim: every field, including ones this version does not know ("futureField").
        assertEquals(originalText(LegacyProjectKind.EDITOR, full), source.document)
        assertTrue(source.document.contains("\"futureField\""))
        assertEquals(LegacyDocumentConverter.sha256(source.document), source.originalChecksumSha256)
        assertEquals(
            listOf(AssetKind.VIDEO to "beach-day.mp4", AssetKind.IMAGE to "still-0001.jpg", AssetKind.AUDIO to "waves.m4a", AssetKind.IMAGE to "logo.png"),
            beach.assets.map { it.kind to it.displayName },
        )
        assertEquals(18400L, beach.assets.first().durationMs)

        val voice = requireNotNull(docs.project(minimal))
        assertEquals("A blank name still makes a valid project", LegacyDocumentConverter.UNTITLED, voice.name)
        assertEquals(AssetKind.AUDIO, voice.assets.single().kind)
        assertEquals(originalText(LegacyProjectKind.EDITOR, minimal), voice.legacySource!!.document)

        val interview = requireNotNull(docs.project(nested))
        assertTrue("Nested edits travel with the document", interview.legacySource!!.document.contains("\"nested\": { \"kind\": \"TIMELINE\""))

        val art = requireNotNull(docs.project(drawing))
        assertEquals("Bandhig – Ember dot", art.name)
        assertEquals(LegacyProjectKind.DRAWING, art.legacySource!!.kind)
        assertEquals(originalText(LegacyProjectKind.DRAWING, drawing), art.legacySource!!.document)

        // Failures are visible, with the reason, and leave no canonical copy behind.
        val journal = docs.migration.value
        assertTrue(journal.getValue("editor:$halfWritten").message!!.contains("not valid JSON"))
        assertTrue(journal.getValue("editor:$wrongId").message!!.contains("does not match"))
        assertNull(docs.project(halfWritten))
        assertNull(docs.project(wrongId))
    }

    @Test fun originalsAreNeverChangedMovedOrDeleted() = runBlocking {
        val before = originalsSnapshot()
        val docs = documents()
        docs.migrate()
        docs.migrate()
        // Edits after migration go to the canonical project, never to the original.
        val edited = originalText(LegacyProjectKind.EDITOR, full).replace("\"qualityLevel\": 2", "\"qualityLevel\": 3")
        val target = docs.saveDocument(LegacyProjectKind.EDITOR, full, edited, originalExists = { true }, writeOriginal = { fail("original written") })
        assertEquals(DocumentSaveTarget.CANONICAL, target)
        docs.rollbackMigration(LegacyProjectKind.EDITOR, full)
        assertEquals(before, originalsSnapshot())
    }

    @Test fun migrationIsDeterministicAndIdempotent() = runBlocking {
        val docs = documents()
        docs.migrate()
        val first = canonicalSnapshot()
        val journalAfterFirst = journalFile.readText()

        val second = docs.migrate()
        assertTrue("Nothing is written again", second.outcomes.none { it.changed })
        assertEquals(first, canonicalSnapshot())
        assertEquals("The journal is not rewritten for verified documents", 0,
            second.outcomes.count { it.state == MigrationState.VERIFIED && it.changed })

        // The same originals give byte-identical canonical documents in a fresh store.
        val otherDir = File(root, "other")
        documents(
            repository = JsonFileProductionProjectRepository(otherDir),
            journal = InMemoryMigrationJournal(),
        ).migrate()
        assertEquals(first, otherDir.listFiles()!!.associate { it.name to sha(it.readBytes()) })
        assertTrue(journalAfterFirst.isNotEmpty())
    }

    @Test fun aRunInterruptedAfterWritingIsVerifiedByTheNextRun() = runBlocking {
        // The process dies right after the canonical document is written, before the journal says so.
        val crashing = object : MigrationJournal {
            val real = JsonFileMigrationJournal(journalFile)
            override suspend fun load() = real.load()
            override suspend fun save(records: Map<String, MigrationRecord>) {
                if (records.values.any { it.state == MigrationState.WRITTEN }) throw IllegalStateException("process died")
                real.save(records)
            }
        }
        val crash = runCatching { documents(journal = crashing).migrate() }.exceptionOrNull()
        assertEquals("process died", crash?.message)
        assertEquals(MigrationState.PENDING, JsonFileMigrationJournal(journalFile).load().values.single().state)

        // The first document (the drawing, in key order) was written, but never recorded as written.
        assertNotNull(documents().project(drawing))
        val report = documents().migrate()
        val resumed = report.outcomes.first { it.ref.id == drawing }
        assertEquals(MigrationState.VERIFIED, resumed.state)
        assertTrue(resumed.changed)
        assertEquals(originalText(LegacyProjectKind.DRAWING, drawing), documents().project(drawing)!!.legacySource!!.document)
        assertEquals(MigrationState.VERIFIED, report.outcomes.first { it.ref.id == full }.state)
        assertTrue(JsonFileMigrationJournal(journalFile).load().values.none { it.state == MigrationState.PENDING || it.state == MigrationState.WRITTEN })
    }

    @Test fun aRunInterruptedBeforeWritingStartsAgainCleanly() = runBlocking {
        val dying = object : ProductionProjectRepository by JsonFileProductionProjectRepository(canonicalDir) {
            override suspend fun save(project: ProductionProject) = throw IllegalStateException("disk unavailable")
        }
        val report = documents(repository = dying).migrate()
        assertTrue(report.outcomes.filter { it.ref.id != halfWritten && it.ref.id != wrongId }.all { it.state == MigrationState.FAILED })
        assertTrue(canonicalSnapshot().isEmpty())
        // Next start, storage works again: everything migrates.
        val retried = documents().migrate()
        assertEquals(4, retried.outcomes.count { it.state == MigrationState.VERIFIED })
    }

    @Test fun anOriginalChangingDuringMigrationFailsSafelyAndIsRetried() = runBlocking {
        var reads = 0
        val changing = object : LegacyOriginals {
            val real = FileLegacyOriginals(files)
            override suspend fun list() = real.list().filter { it.id == full }
            override suspend fun read(ref: LegacyRef): LegacyDocument? {
                val doc = real.read(ref) ?: return null
                return if (++reads == 2) doc.copy(text = doc.text + " ") else doc
            }
        }
        val first = documents(originals = changing).migrate().outcomes.single()
        assertEquals(MigrationState.FAILED, first.state)
        assertEquals("The original changed during migration.", first.message)
        assertNull("The unverified copy is removed", documents().project(full))
        assertEquals(1, JsonFileMigrationJournal(journalFile).load().getValue("editor:$full").attempts)

        val second = documents(originals = changing).migrate().outcomes.single()
        assertEquals(MigrationState.VERIFIED, second.state)
    }

    @Test fun failedProjectsStayReadableThroughTheirOriginalAndStopRetryingAutomatically() = runBlocking {
        val docs = documents()
        repeat(4) { docs.migrate() }
        val record = docs.migration.value.getValue("editor:$halfWritten")
        assertEquals(MigrationState.FAILED, record.state)
        assertEquals(3, record.attempts)
        // Unmigrated: no canonical document, so the app reads the original exactly as before.
        assertNull(docs.document(LegacyProjectKind.EDITOR, halfWritten))
        assertTrue(File(files, "projects/$halfWritten/project.json").isFile)
        // A save of it still goes to the original (the older path), so it keeps working.
        var wrote = false
        val target = docs.saveDocument(LegacyProjectKind.EDITOR, halfWritten, "{}", originalExists = { true }, writeOriginal = { wrote = true })
        assertEquals(DocumentSaveTarget.ORIGINAL, target)
        assertTrue(wrote)
        // A manual retry is always possible.
        assertEquals(MigrationState.FAILED, docs.retryMigration(LegacyProjectKind.EDITOR, halfWritten)!!.state)
        assertEquals(4, docs.migration.value.getValue("editor:$halfWritten").attempts)
        // Once its editor saves it whole again (the old way), it migrates by itself at the next start.
        File(files, "projects/$halfWritten/project.json").writeText(
            """{"kind": "FFmpeg GUI project", "version": 1, "id": "$halfWritten", "name": "half-written.mp4", "format": "MP4", "settings": {"sources": []}}""",
        )
        assertEquals(MigrationState.VERIFIED, docs.migrate().outcomes.first { it.ref.id == halfWritten }.state)
        assertEquals("half-written.mp4", docs.project(halfWritten)!!.name)
    }

    @Test fun rollbackKeepsTheCanonicalCopyAndReturnsToTheOriginal() = runBlocking {
        val docs = documents()
        docs.migrate()
        val edited = originalText(LegacyProjectKind.EDITOR, full).replace("beach-day.mp4\",\n  \"format\"", "beach-day-2.mp4\",\n  \"format\"")
        docs.saveDocument(LegacyProjectKind.EDITOR, full, edited, originalExists = { true }, writeOriginal = { fail() })
        assertEquals("beach-day-2.mp4", docs.project(full)!!.name)

        val rolled = requireNotNull(docs.rollbackMigration(LegacyProjectKind.EDITOR, full))
        assertEquals(MigrationState.ROLLED_BACK, rolled.state)
        assertNull(docs.project(full))
        assertNull(docs.document(LegacyProjectKind.EDITOR, full))
        val kept = recoveryDir.listFiles()!!.single()
        assertTrue("The edits made since migration are kept, not deleted", ProductionProjectJson.decode(kept.readText()).legacySource!!.document == edited)

        assertTrue("Not migrated again by itself", docs.migrate().outcomes.none { it.ref.id == full && it.changed })
        assertEquals(MigrationState.VERIFIED, docs.retryMigration(LegacyProjectKind.EDITOR, full)!!.state)
        assertEquals(originalText(LegacyProjectKind.EDITOR, full), docs.document(LegacyProjectKind.EDITOR, full))
    }

    @Test fun anIdAlreadyUsedByAProductionIsAConflictAndNothingIsOverwritten() = runBlocking {
        val repository = JsonFileProductionProjectRepository(canonicalDir)
        val production = ProductionProject(
            id = ProjectId(full), name = "My production", profile = ProductionProfile.DOCUMENTARY,
            settings = ProductionSettings(1080, 1920, 30), scenes = emptyList(), assets = emptyList(),
        )
        repository.save(production)
        val outcome = documents(repository).migrate().outcomes.first { it.ref.id == full }
        assertEquals(MigrationState.CONFLICT, outcome.state)
        assertEquals(production, repository.load(ProjectId(full)))
        val refused = runCatching {
            documents(repository).saveDocument(LegacyProjectKind.EDITOR, full, "{}", originalExists = { true }, writeOriginal = {})
        }.exceptionOrNull()
        assertTrue(refused is IllegalStateException)
        assertEquals(production, repository.load(ProjectId(full)))
    }

    @Test fun editorSavesAndStudioSavesShareOneDocumentWithoutUndoingEachOther() = runBlocking {
        val docs = documents()
        docs.migrate()
        val inStudio = requireNotNull(docs.project(full))
        // The editor saves a change while the Studio holds an older copy...
        val edited = originalText(LegacyProjectKind.EDITOR, full).replace("\"stabilize\": true", "\"stabilize\": false")
        docs.saveDocument(LegacyProjectKind.EDITOR, full, edited, originalExists = { true }, writeOriginal = { fail() })
        // ...then the Studio saves its own change (export options) from that older copy.
        docs.saveProduction(inStudio.copy(metadata = inStudio.metadata.copy(properties = mapOf("export.fillFrame" to "true"))))
        val stored = requireNotNull(docs.project(full))
        assertEquals("The editor's save is kept", edited, stored.legacySource!!.document)
        assertEquals("The Studio's save is kept", "true", stored.metadata.properties["export.fillFrame"])
        // And the editor's next save keeps the Studio's choice.
        docs.saveDocument(LegacyProjectKind.EDITOR, full, edited, originalExists = { true }, writeOriginal = { fail() })
        assertEquals("true", docs.project(full)!!.metadata.properties["export.fillFrame"])
    }

    @Test fun newDocumentsAreBornCanonicalAndBadSavesAreRefused() = runBlocking {
        val docs = documents()
        val id = "99999999-0000-4000-8000-000000000001"
        val text = """{"kind": "FFmpeg GUI project", "version": 1, "id": "$id", "name": "new.mp4", "format": "MP4", "createdAtMs": 5, "editedAtMs": 6, "settings": {"sources": []}}"""
        assertEquals(DocumentSaveTarget.CANONICAL, docs.saveDocument(LegacyProjectKind.EDITOR, id, text, originalExists = { false }, writeOriginal = { fail() }))
        val born = requireNotNull(docs.project(id))
        assertEquals("", born.legacySource!!.originalLocation)
        assertEquals(text, docs.document(LegacyProjectKind.EDITOR, id))
        // A document that does not read as an editor project never replaces a good one.
        val bad = runCatching { docs.saveDocument(LegacyProjectKind.EDITOR, id, "{ truncated", originalExists = { false }, writeOriginal = {}) }
        assertTrue(bad.exceptionOrNull() is LegacyDocumentConverter.Unreadable)
        assertEquals(text, docs.document(LegacyProjectKind.EDITOR, id))
        // A born-canonical project has no original to roll back to.
        assertNull(docs.rollbackMigration(LegacyProjectKind.EDITOR, id))
    }

    @Test fun aDeletedProjectIsNotBroughtBackByAnOriginalLeftBehind() = runBlocking {
        val docs = documents()
        docs.migrate()
        docs.delete(full, LegacyProjectKind.EDITOR)
        assertNull(docs.project(full))
        // Say the folder could not be removed: the next start must not resurrect the project.
        assertTrue(File(files, "projects/$full/project.json").isFile)
        assertTrue(docs.migrate().outcomes.none { it.ref.id == full })
        assertNull(docs.project(full))
    }

    @Test fun migratedAndUnmigratedProjectsOpenAndAreListedOnce() = runBlocking {
        val docs = documents()
        docs.migrate()
        val canonical = docs.all()
        assertEquals(4, canonical.size)
        assertEquals(3, docs.all(LegacyProjectKind.EDITOR).size)
        // What the older readers list: every folder, including the ones that failed to migrate.
        val olderCards = listOf(full, minimal, nested, halfWritten).map { CatalogEntry(ProjectKind.EDITOR, it, "card $it", 1L, "older reader") } +
            CatalogEntry(ProjectKind.DRAWING, drawing, "card", 1L, "older reader")
        val entries = ProjectCatalog.entries(canonical, olderCards)
        assertEquals("Each project once", 5, entries.size)
        assertEquals(entries.map { it.key }.toSet().size, entries.size)
        assertEquals("Migrated entries show canonical data", "beach-day.mp4", entries.first { it.id == full }.name)
        assertEquals("An unmigrated project is still listed from its original", "card $halfWritten", entries.first { it.id == halfWritten }.name)

        // Opening a migrated editor project gives every workspace the same canonical data.
        val session = WorkspaceSession()
        val beach = canonical.first { it.id.value == full }
        session.openEditorProject(ProjectKind.EDITOR, full, "ignored", canonical = beach)
        assertEquals(beach, session.active!!.production)
        assertEquals(ProjectKind.EDITOR, session.active!!.kind)
        session.openProduction(beach, discardUnsaved = true)
        assertEquals("Its kind comes from its content", ProjectKind.EDITOR, session.active!!.kind)
        // Opened first without its canonical data (from the tools page): attached once read, same session.
        val later = WorkspaceSession()
        later.openEditorProject(ProjectKind.EDITOR, full, "beach-day.mp4")
        assertNull(later.active!!.production)
        later.openEditorProject(ProjectKind.EDITOR, full, "beach-day.mp4", canonical = beach)
        assertEquals(beach, later.active!!.production)
        // An unmigrated project still opens (through its editor, from the original).
        session.openEditorProject(ProjectKind.EDITOR, halfWritten, "half-written.mp4", discardUnsaved = true)
        assertNull(session.active!!.production)
    }

    @Test fun productionFilesWrittenBeforePhaseDStillRead() {
        val before = """
            {"schemaVersion": 1, "id": "p", "name": "Old", "profile": "DOCUMENTARY",
             "settings": {"width": 1080, "height": 1920, "frameRateNumerator": 30, "frameRateDenominator": 1, "backgroundColorArgb": null},
             "metadata": {"createdAtEpochMs": 1, "modifiedAtEpochMs": 2, "description": null},
             "assets": [], "scenes": []}
        """.trimIndent()
        val old = ProductionProjectJson.decode(before)
        assertNull(old.legacySource)
        assertFalse("Nothing new is written for a production", ProductionProjectJson.encode(old).contains("legacySource"))
        val withSource = old.copy(legacySource = LegacyProjectSource(
            LegacyProjectKind.DRAWING, "svg", null, "drawings/x/drawing.svg", "abc", 1, "<svg/>", mapOf("name" to "x"),
        ))
        assertEquals(withSource, ProductionProjectJson.decode(ProductionProjectJson.encode(withSource)))
    }
}
