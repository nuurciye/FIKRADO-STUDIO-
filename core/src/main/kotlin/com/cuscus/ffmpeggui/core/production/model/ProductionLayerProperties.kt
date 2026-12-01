package com.cuscus.ffmpeggui.core.production.model

/**
 * The string keys and values a production layer keeps in its [ProductionLayer.properties].
 *
 * Properties stay plain strings so the production JSON schema does not change:
 * readers fall back to the defaults below when a key is absent or unreadable.
 */
object ProductionLayerProperties {
    // TEXT layers
    const val TEXT = "text"
    /** [POSITION_TOP], [POSITION_CENTER] or [POSITION_BOTTOM]. */
    const val TEXT_POSITION = "textPosition"
    /** [SIZE_SMALL], [SIZE_MEDIUM] or [SIZE_LARGE]. */
    const val TEXT_SIZE = "textSize"
    /** ARGB colour as hex, e.g. "FFFFFFFF". */
    const val TEXT_COLOR = "textColor"
    /** "true" draws a dark box behind the text for legibility. */
    const val TEXT_BOX = "textBox"

    const val POSITION_TOP = "top"
    const val POSITION_CENTER = "center"
    const val POSITION_BOTTOM = "bottom"

    const val SIZE_SMALL = "small"
    const val SIZE_MEDIUM = "medium"
    const val SIZE_LARGE = "large"

    // AUDIO layers
    /** Linear gain, 0..2 (1 = as recorded). */
    const val VOLUME = "volume"
    const val FADE_IN_MS = "fadeInMs"
    const val FADE_OUT_MS = "fadeOutMs"

    // VIDEO layers
    /** "true" leaves out the clip's own sound (e.g. under a narration). */
    const val MUTED = "muted"

    // IMAGE layers
    /** A slow move over the picture: one of [MOTIONS]. */
    const val MOTION = "motion"
    const val MOTION_NONE = "none"
    const val MOTION_ZOOM_IN = "zoom_in"
    const val MOTION_ZOOM_OUT = "zoom_out"
    const val MOTION_PAN_LEFT = "pan_left"
    const val MOTION_PAN_RIGHT = "pan_right"
    val MOTIONS = listOf(MOTION_ZOOM_IN, MOTION_ZOOM_OUT, MOTION_PAN_LEFT, MOTION_PAN_RIGHT, MOTION_NONE)

    const val DEFAULT_IMAGE_MS = 5_000L
    const val DEFAULT_TEXT_MS = 4_000L
    const val MIN_VOLUME = 0f
    const val MAX_VOLUME = 2f

    fun volumeOf(layer: ProductionLayer): Float =
        layer.properties[VOLUME]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(MIN_VOLUME, MAX_VOLUME) ?: 1f

    fun motionOf(layer: ProductionLayer): String =
        layer.properties[MOTION]?.takeIf { it in MOTIONS } ?: MOTION_ZOOM_IN

    fun nextMotion(current: String): String = MOTIONS[(MOTIONS.indexOf(current).coerceAtLeast(0) + 1) % MOTIONS.size]
}
