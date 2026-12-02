package com.cuscus.ffmpeggui.core.production.migration

import com.cuscus.ffmpeggui.core.production.model.AssetId
import com.cuscus.ffmpeggui.core.production.model.AssetKind
import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import com.cuscus.ffmpeggui.core.production.model.LegacyProjectSource
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionProfile
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.model.ProjectMetadata
import com.cuscus.ffmpeggui.core.project.Json
import com.cuscus.ffmpeggui.core.project.JsonText
import java.security.MessageDigest

/** One older project document on disk: which kind, its project id (kept as it is), where it lives. */
data class LegacyRef(
    val kind: LegacyProjectKind,
    val id: String,
    /** Relative to the app's files, e.g. "projects/<id>/project.json". */
    val location: String,
) {
    val key: String get() = key(kind, id)

    companion object {
        fun key(kind: LegacyProjectKind, id: String): String = "${kind.name.lowercase()}:$id"
    }
}

/** An older document as read: its text exactly as stored, and values kept beside it. */
data class LegacyDocument(
    val ref: LegacyRef,
    val text: String,
    /** E.g. a drawing's name (kept in a file of its own) and when it was last changed. */
    val attributes: Map<String, String> = emptyMap(),
)

/**
 * Read-only access to the older documents. Migration never writes, moves or
 * deletes through this interface: the originals stay exactly where they were.
 */
interface LegacyOriginals {
    /** Every older document on disk now. */
    suspend fun list(): List<LegacyRef>

    /** [ref] as it is now, or null when it is gone. */
    suspend fun read(ref: LegacyRef): LegacyDocument?
}

/**
 * Makes the canonical ProductionProject of an older document. Deterministic: the
 * same document always gives the same project (no clock, no random ids), so a
 * migration run twice, or again after an interruption, writes the same bytes.
 *
 * Nothing is dropped: the whole document travels verbatim in
 * [ProductionProject.legacySource]. What the shared workspaces can use directly
 * (its name, times, the media files it uses) is also projected onto the
 * canonical fields.
 */
object LegacyDocumentConverter {
    const val EDITOR_FORMAT = "FFmpeg GUI project"
    const val DRAWING_FORMAT = "svg"
    const val ATTR_NAME = "name"
    const val ATTR_MODIFIED_MS = "modifiedAtMs"
    const val UNTITLED = "Untitled project"
    const val UNTITLED_DRAWING = "drawing"

    /** Why a document cannot become canonical; the original is left as it is. */
    class Unreadable(message: String) : Exception(message)

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * The canonical project of [document]. [migratorVersion] is recorded in it;
     * [originalChecksum] and [originalLocation] name the untouched original (blank
     * when the document was born canonical and never had one).
     */
    fun toCanonical(
        document: LegacyDocument,
        migratorVersion: Int,
        originalChecksum: String = sha256(document.text),
        originalLocation: String = document.ref.location,
    ): ProductionProject = when (document.ref.kind) {
        LegacyProjectKind.EDITOR -> editor(document, migratorVersion, originalChecksum, originalLocation)
        LegacyProjectKind.DRAWING -> drawing(document, migratorVersion, originalChecksum, originalLocation)
    }

    /** The parsed header of an editor project.json, or [Unreadable]. */
    fun editorHeader(text: String, expectedId: String): Json.Obj {
        val root = try {
            JsonText.parse(text) as? Json.Obj
        } catch (e: Exception) {
            throw Unreadable("project.json is not valid JSON: ${e.message}")
        } ?: throw Unreadable("project.json is not a JSON object")
        if (root.string("kind", "") != EDITOR_FORMAT) throw Unreadable("project.json is not an editor project")
        val id = root.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: throw Unreadable("project.json has no id")
        if (id != expectedId) throw Unreadable("project.json id '$id' does not match its folder '$expectedId'")
        if (root.stringOrNull("format") == null) throw Unreadable("project.json has no output format")
        if (root.obj("settings") == null) throw Unreadable("project.json has no editor settings")
        return root
    }

    private fun editor(document: LegacyDocument, version: Int, checksum: String, location: String): ProductionProject {
        val root = editorHeader(document.text, document.ref.id)
        val created = root.long("createdAtMs", 0L)
        val edited = root.long("editedAtMs", created)
        val settings = root.obj("settings")!!
        return ProductionProject(
            id = ProjectId(document.ref.id),
            name = root.string("name", "").ifBlank { UNTITLED },
            profile = ProductionProfile.CUSTOM,
            settings = ProductionSettings(width = 1080, height = 1920, frameRateNumerator = 30),
            scenes = emptyList(),
            assets = editorAssets(settings),
            metadata = ProjectMetadata(
                createdAtEpochMs = created.takeIf { it > 0L },
                modifiedAtEpochMs = edited.takeIf { it > 0L },
                description = root.stringOrNull("format")?.let { "Editor project ($it)" },
            ),
            legacySource = LegacyProjectSource(
                kind = LegacyProjectKind.EDITOR,
                format = EDITOR_FORMAT,
                formatVersion = root.intOrNull("version"),
                originalLocation = location,
                originalChecksumSha256 = checksum,
                migratorVersion = version,
                document = document.text,
            ),
        )
    }

    /** The media an editor project uses, as canonical assets (same order as written, each file once). */
    fun editorAssets(settings: Json.Obj): List<ProductionAsset> {
        val seen = HashSet<String>()
        val out = ArrayList<ProductionAsset>()
        fun add(prefix: String, o: Json.Obj, nameKey: String) {
            val uri = o.stringOrNull("uri")?.takeIf { it.isNotBlank() } ?: return
            if (!seen.add(uri)) return
            val name = o.stringOrNull(nameKey)?.takeIf { it.isNotBlank() } ?: uri.substringAfterLast('/').ifBlank { "media" }
            val info = o.obj("info")
            val kind = when {
                prefix == "sound" -> AssetKind.AUDIO
                prefix == "overlay" -> AssetKind.IMAGE
                info?.bool("isStill", false) == true -> AssetKind.IMAGE
                info != null && !info.bool("isVideo", true) && info.bool("hasAudio", false) -> AssetKind.AUDIO
                else -> kindOf(name)
            }
            val ownId = o.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: "${out.size}"
            var id = "legacy-$prefix-$ownId"
            while (out.any { it.id.value == id }) id += "_"
            out += ProductionAsset(
                id = AssetId(id),
                kind = kind,
                uri = uri,
                displayName = name,
                durationMs = info?.longOrNull("durationMs")?.takeIf { it >= 0L },
            )
        }
        settings.list("sources", emptyList()) { it as? Json.Obj }.forEach { add("source", it, "fileName") }
        settings.list("audioClips", emptyList()) { it as? Json.Obj }.forEach { add("sound", it, "name") }
        settings.list("imageOverlays", emptyList()) { it as? Json.Obj }.forEach { add("overlay", it, "fileName") }
        return out
    }

    private fun kindOf(name: String): AssetKind = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif" -> AssetKind.IMAGE
        "mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr" -> AssetKind.AUDIO
        "svg" -> AssetKind.VECTOR
        else -> AssetKind.VIDEO
    }

    private fun drawing(document: LegacyDocument, version: Int, checksum: String, location: String): ProductionProject {
        val text = document.text
        if (!text.contains("<svg")) throw Unreadable("drawing.svg holds no SVG")
        val modified = document.attributes[ATTR_MODIFIED_MS]?.toLongOrNull()?.takeIf { it > 0L }
        val name = document.attributes[ATTR_NAME]?.takeIf { it.isNotBlank() } ?: UNTITLED_DRAWING
        return ProductionProject(
            id = ProjectId(document.ref.id),
            name = name,
            profile = ProductionProfile.CUSTOM,
            settings = ProductionSettings(width = 1080, height = 1080, frameRateNumerator = 30),
            scenes = emptyList(),
            assets = emptyList(),
            metadata = ProjectMetadata(
                createdAtEpochMs = modified,
                modifiedAtEpochMs = modified,
                description = "Drawing",
            ),
            legacySource = LegacyProjectSource(
                kind = LegacyProjectKind.DRAWING,
                format = DRAWING_FORMAT,
                formatVersion = null,
                originalLocation = location,
                originalChecksumSha256 = checksum,
                migratorVersion = version,
                document = text,
                attributes = document.attributes.filterKeys { it == ATTR_NAME },
            ),
        )
    }
}
