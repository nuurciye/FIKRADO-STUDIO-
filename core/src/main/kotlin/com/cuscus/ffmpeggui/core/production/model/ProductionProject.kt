package com.cuscus.ffmpeggui.core.production.model

@JvmInline value class ProjectId(val value: String)
@JvmInline value class SceneId(val value: String)
@JvmInline value class LayerId(val value: String)
@JvmInline value class AssetId(val value: String)

enum class ProductionProfile {
    DOCUMENTARY, ADVERTISING, SOCIAL_MEDIA, THREE_D, CORPORATE,
    EDUCATION, REAL_ESTATE, E_COMMERCE, GAMING, EVENTS, NEWS, CUSTOM
}

enum class AssetKind { VIDEO, IMAGE, AUDIO, FONT, MODEL_3D, TEXTURE, VECTOR, OTHER }
enum class LayerKind { VIDEO, IMAGE, AUDIO, TEXT, SHAPE, THREE_D, COMPOSITION }

data class ProductionSettings(
    val width: Int,
    val height: Int,
    val frameRateNumerator: Int,
    val frameRateDenominator: Int = 1,
    val backgroundColorArgb: Long? = null,
)

data class ProjectMetadata(
    val createdAtEpochMs: Long? = null,
    val modifiedAtEpochMs: Long? = null,
    val description: String? = null,
    /**
     * Project-wide choices of the studio's workspaces (e.g. the Effects and Render
     * workspaces' finishing options, "export.*"). Optional in JSON: files written
     * before it existed read as empty, and it is written only when not empty.
     */
    val properties: Map<String, String> = emptyMap(),
)

data class ProductionAsset(
    val id: AssetId,
    val kind: AssetKind,
    /** Opaque durable reference; not necessarily a filesystem path. */
    val uri: String,
    val displayName: String,
    val mimeType: String? = null,
    val durationMs: Long? = null,
    val checksumSha256: String? = null,
    val metadata: Map<String, String> = emptyMap(),
)

data class LayerTransform(
    val x: Float = 0f,
    val y: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationDegrees: Float = 0f,
)

data class ProductionLayer(
    val id: LayerId,
    val kind: LayerKind,
    val startMs: Long,
    val durationMs: Long,
    val assetId: AssetId? = null,
    val transform: LayerTransform = LayerTransform(),
    val opacity: Float = 1f,
    val zIndex: Int = 0,
    val properties: Map<String, String> = emptyMap(),
    /** Extension values are namespaced by engine ID; they are data, never executable code. */
    val engineExtensions: Map<String, Map<String, String>> = emptyMap(),
)

data class ProductionScene(
    val id: SceneId,
    val name: String,
    val durationMs: Long,
    val layers: List<ProductionLayer>,
    val backgroundColorArgb: Long? = null,
)

data class ProductionProject(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: ProjectId,
    val name: String,
    val profile: ProductionProfile,
    val settings: ProductionSettings,
    val scenes: List<ProductionScene>,
    val assets: List<ProductionAsset>,
    val metadata: ProjectMetadata = ProjectMetadata(),
    /**
     * Set when this canonical document was made from an older project document
     * (an editor project or a drawing, see LegacyProjectMigrator). Optional in JSON:
     * written only when present, so production files written before it read unchanged.
     */
    val legacySource: LegacyProjectSource? = null,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/** The kinds of project document FIKRADO Studio kept before ProductionProject was canonical. */
enum class LegacyProjectKind {
    /** The FFmpeg GUI editor's project.json (ProjectStore). */
    EDITOR,

    /** An SVG drawing (SvgDrawingStore). */
    DRAWING,
}

/**
 * The content of an older project document, owned by its canonical ProductionProject.
 *
 * [document] is kept as text, byte for byte, never re-encoded: every field of the
 * older format, including ones this version does not understand, survives. It
 * starts as the original file's text and afterwards holds what that document's
 * editor saves. The original file itself is never written again; [originalLocation]
 * and [originalChecksumSha256] identify it so it can be verified or restored.
 */
data class LegacyProjectSource(
    val kind: LegacyProjectKind,
    /** The original format's marker, e.g. "FFmpeg GUI project" or "svg". */
    val format: String,
    val formatVersion: Int? = null,
    /** Where the untouched original lives, relative to the app's files. */
    val originalLocation: String,
    val originalChecksumSha256: String,
    /** Which migration made this document (LegacyProjectMigrator.VERSION). */
    val migratorVersion: Int,
    val document: String,
    /** Small values that belonged to the document but not to its file (a drawing's name). */
    val attributes: Map<String, String> = emptyMap(),
)
