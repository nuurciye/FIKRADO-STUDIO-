package com.cuscus.ffmpeggui.core.production.render

/**
 * Finishing choices of one export, carried in [RenderOutputSpec.options] as plain strings.
 */
data class ProductionExportOptions(
    /** Cover the frame (edges cut) rather than fit the whole picture with bars around it. */
    val fillFrame: Boolean = true,
    /** A short fade from black at the start and to black at the end. */
    val fades: Boolean = true,
    /** Evens out the loudness of the final mix. */
    val levelSound: Boolean = true,
    /** Keep the sound recorded with the video clips (off: only voice-over and music). */
    val clipSound: Boolean = true,
    /** 0..1, higher is better looking and larger. */
    val quality: Float = 0.75f,
) {
    fun toMap(): Map<String, String> = mapOf(
        FILL to fillFrame.toString(),
        FADES to fades.toString(),
        LEVEL to levelSound.toString(),
        CLIP_SOUND to clipSound.toString(),
        QUALITY to quality.coerceIn(0f, 1f).toString(),
    )

    companion object {
        private const val FILL = "fillFrame"
        private const val FADES = "fades"
        private const val LEVEL = "levelSound"
        private const val CLIP_SOUND = "clipSound"
        private const val QUALITY = "quality"

        fun from(options: Map<String, String>): ProductionExportOptions {
            val defaults = ProductionExportOptions()
            return ProductionExportOptions(
                fillFrame = options[FILL]?.toBooleanStrictOrNull() ?: defaults.fillFrame,
                fades = options[FADES]?.toBooleanStrictOrNull() ?: defaults.fades,
                levelSound = options[LEVEL]?.toBooleanStrictOrNull() ?: defaults.levelSound,
                clipSound = options[CLIP_SOUND]?.toBooleanStrictOrNull() ?: defaults.clipSound,
                quality = options[QUALITY]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: defaults.quality,
            )
        }
    }
}
