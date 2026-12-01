package com.cuscus.ffmpeggui.core.production.fikrado

import com.cuscus.ffmpeggui.core.production.model.AssetId
import com.cuscus.ffmpeggui.core.subtitles.SpokenWord

/**
 * The FIKRADO Studio brand as data: colours as ARGB (the official app identity,
 * Dec 2026: Ink Navy, Cream, Ember Orange), the house rhythm and the caption
 * look. Colours are never chosen per video: only these.
 */
object FikradoBrand {
    const val INK = 0xFF10172BL
    const val CREAM = 0xFFF5EBDDL
    const val EMBER = 0xFFFF7A18L
    const val SAND = 0xFFC9B18AL
    const val TEAL = 0xFF1F4E5FL

    const val WIDTH = 1080
    const val HEIGHT = 1920

    /** The logo end card lasts this long, after the narration. */
    const val END_CARD_MS = 3_500L
    const val OPENING_CARD_MS = 2_600L
    const val CLOSING_CARD_MS = 2_600L
    const val STAT_CARD_MS = 2_400L

    const val TAGLINE = "Siraha qarsoon iyo xaqiiqooyinka aan la aqoon."
}

/** A ready-made way of telling a story; each sets the rhythm and which cards appear. */
enum class FikradoTemplate(
    val title: String,
    val description: String,
    /** Longest a picture stays on screen: something changes every 1–3 s. */
    val stillBeatMs: Long,
    /** Longest a single stretch of one video clip plays before the next beat. */
    val videoBeatMs: Long,
    val openingCard: Boolean,
    val closingCard: Boolean,
    val statCards: Boolean,
    val captionSize: Float,
    val captionUppercase: Boolean,
    val musicVolume: Float,
) {
    TAARIIKH(
        title = "Taariikhda Ma Ogtahay?",
        description = "Sheeko taariikheed: su'aal furitaan, sawirro dhaqdhaqaaq leh, qoraal-hoosaad, ilo, kaarka logo-ga.",
        stillBeatMs = 2_800L, videoBeatMs = 4_500L,
        openingCard = true, closingCard = true, statCards = false,
        captionSize = 0.05f, captionUppercase = false, musicVolume = 0.14f,
    ),
    EXPLAINER(
        title = "Sharaxaad Xog",
        description = "Sharaxaad tirooyin leh: kaararka xogta (+46%), sawirro, qoraal-hoosaad.",
        stillBeatMs = 2_500L, videoBeatMs = 4_000L,
        openingCard = true, closingCard = true, statCards = true,
        captionSize = 0.05f, captionUppercase = false, musicVolume = 0.14f,
    ),
    HOOK(
        title = "Hook Degdeg ah",
        description = "Gaaban oo xawli leh: jar-jar degdeg ah, qoraal-hoosaad waaweyn, su'aal xagga dambe.",
        stillBeatMs = 1_700L, videoBeatMs = 2_500L,
        openingCard = false, closingCard = true, statCards = false,
        captionSize = 0.068f, captionUppercase = true, musicVolume = 0.18f,
    ),
}

/** A number worth a card of its own, e.g. "+46%" / "daawasho toddobaadkan". */
data class StatCard(val value: String, val label: String)

/** What the user wants made: the template, the words and the facts. */
data class EditBrief(
    val prompt: String = "",
    val template: FikradoTemplate = FikradoTemplate.TAARIIKH,
    /** The narration, word for word; captions are timed from it. */
    val script: String = "",
    val openingQuestion: String = "",
    val closingQuestion: String = "",
    /** The small label over the opening question, e.g. the series name. */
    val kicker: String = "",
    val sources: List<String> = emptyList(),
    val stats: List<StatCard> = emptyList(),
    val captions: Boolean = true,
    val endCard: Boolean = true,
)

enum class PlannerMediaKind { VIDEO, IMAGE }

/** A picture or video clip the plan may show, in the order the user added them. */
data class PlannerMedia(
    val assetId: AssetId,
    val kind: PlannerMediaKind,
    val name: String,
    /** Length of a video clip; ignored for pictures. */
    val durationMs: Long = 0L,
)

data class PlannerSound(val assetId: AssetId, val name: String, val durationMs: Long)

enum class StepKind { OPENING_CARD, BEAT, STAT_CARD, CLOSING_CARD, END_CARD }

/** A card the app draws as a 1080×1920 picture in the brand's colours and type. */
data class CardSpec(
    val kind: StepKind,
    val kicker: String = "",
    val text: String = "",
    val value: String = "",
    val label: String = "",
)

/**
 * One moment of the edit, on the output clock. A BEAT shows [media] (from
 * [sourceStartMs] for a video); a card step shows [card].
 */
data class EditStep(
    val id: String,
    val kind: StepKind,
    val startMs: Long,
    val durationMs: Long,
    val title: String,
    val detail: String,
    val media: PlannerMedia? = null,
    val sourceStartMs: Long = 0L,
    /** For a picture beat: one of ProductionLayerProperties.MOTIONS. */
    val motion: String? = null,
    val card: CardSpec? = null,
) {
    val endMs: Long get() = startMs + durationMs
}

/** A line of text over the picture (a source, an on-screen phrase). */
data class PlannedText(val id: String, val text: String, val startMs: Long, val durationMs: Long, val role: String)

data class PlannedSound(val sound: PlannerSound, val startMs: Long, val volume: Float, val fadeMs: Long, val role: String)

/** The whole edit, ready to show for approval and then to assemble. */
data class EditPlan(
    val brief: EditBrief,
    val steps: List<EditStep>,
    val captions: List<SpokenWord>,
    val texts: List<PlannedText>,
    val sounds: List<PlannedSound>,
    val totalMs: Long,
    /** Things the user should know (e.g. no voice: no captions). */
    val notes: List<String> = emptyList(),
    /** True when the online assistant shaped it. */
    val assisted: Boolean = false,
)
