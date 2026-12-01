package com.cuscus.ffmpeggui.core.production.fikrado

import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties
import com.cuscus.ffmpeggui.core.subtitles.SpokenWord

/**
 * Turns a brief, the user's pictures and clips, and the narration into an edit
 * plan, entirely on the phone. The same input always gives the same plan.
 *
 * The story runs as long as the narration (or, without one, as long as the
 * pictures and clips need). It opens on the question, cuts to a new picture or
 * clip every few seconds (pictures move slowly), shows the facts' sources near
 * the end, closes on the next question and ends on the logo card.
 */
object FikradoPlanner {
    private const val MIN_BEAT_MS = 700L
    private const val SILENT_VIDEO_BEAT_MS = 8_000L
    private const val SOURCES_MS = 4_000L
    private const val MUSIC_FADE_MS = 1_500L
    private val STILL_MOTIONS = listOf(
        ProductionLayerProperties.MOTION_ZOOM_IN,
        ProductionLayerProperties.MOTION_PAN_RIGHT,
        ProductionLayerProperties.MOTION_ZOOM_OUT,
        ProductionLayerProperties.MOTION_PAN_LEFT,
    )

    fun plan(
        brief: EditBrief,
        media: List<PlannerMedia>,
        voice: PlannerSound? = null,
        music: PlannerSound? = null,
        silences: List<LongRange> = emptyList(),
        advice: FikradoAdvice? = null,
    ): EditPlan {
        val usable = media.filter { it.kind == PlannerMediaKind.IMAGE || it.durationMs >= 300L }
        require(usable.isNotEmpty()) { "Ku dar ugu yaraan hal sawir ama video." }
        val b = advice?.applyTo(brief) ?: brief
        val template = b.template
        val ordered = advice?.order(usable) ?: usable
        val sentences = ScriptAligner.sentences(b.script)
        val notes = mutableListOf<String>()

        val opening = b.openingQuestion.trim().ifEmpty {
            sentences.firstOrNull()?.second?.takeIf { it.endsWith("?") }
                ?: b.prompt.trim().takeIf { it.endsWith("?") }.orEmpty()
        }
        val closing = b.closingQuestion.trim().ifEmpty {
            sentences.lastOrNull()?.second?.takeIf { it.endsWith("?") && sentences.size > 1 }.orEmpty()
        }

        val voiceMs = voice?.durationMs?.coerceAtLeast(0L) ?: 0L
        val words: List<SpokenWord> = if (voice != null && b.captions && b.script.isNotBlank()) {
            ScriptAligner.align(b.script, voiceMs, silences)
        } else {
            emptyList()
        }
        if (voice == null) notes += "Cod (voiceover) lama darin: video-gu waa sawirro iyo muuqaal keliya."
        else if (b.script.isBlank() && b.captions) notes += "Qoraalka (script) ku dheji si qoraal-hoosaad kelmad-kelmad ah u soo baxo."

        val openMs = if (template.openingCard && opening.isNotEmpty()) FikradoBrand.OPENING_CARD_MS else 0L
        if (template.openingCard && opening.isEmpty()) notes += "Su'aal furitaan lama helin: video-gu wuxuu ku bilaabanayaa sawirka koowaad."

        val naturalBodyMs = ordered.sumOf { item ->
            if (item.kind == PlannerMediaKind.IMAGE) template.stillBeatMs else minOf(item.durationMs, SILENT_VIDEO_BEAT_MS)
        }
        val storyEnd = if (voice != null) maxOf(voiceMs, openMs + MIN_BEAT_MS) else openMs + naturalBodyMs

        // The closing question shows while it is said (its sentence), else after the story.
        val hasClosing = template.closingCard && closing.isNotEmpty()
        val closeStart = if (!hasClosing) storyEnd else {
            val lastSentenceStart = sentences.lastOrNull()?.first?.let { words.getOrNull(it)?.startMs }
            if (voice != null && lastSentenceStart != null && sentences.last().second == closing) {
                lastSentenceStart.coerceIn(openMs + MIN_BEAT_MS, storyEnd)
            } else {
                storyEnd
            }
        }
        val closeEnd = if (hasClosing) maxOf(closeStart + FikradoBrand.CLOSING_CARD_MS, storyEnd) else storyEnd

        // Cards inside the body: the numbers, evenly spread.
        val bodyStart = openMs
        val bodyEnd = closeStart
        val statSteps = mutableListOf<EditStep>()
        if (template.statCards && b.stats.isNotEmpty() && bodyEnd - bodyStart > FikradoBrand.STAT_CARD_MS * 2) {
            val count = b.stats.size
            b.stats.forEachIndexed { index, stat ->
                val center = bodyStart + (bodyEnd - bodyStart) * (index + 1) / (count + 1)
                val start = (center - FikradoBrand.STAT_CARD_MS / 2).coerceIn(bodyStart, bodyEnd - FikradoBrand.STAT_CARD_MS)
                if (statSteps.none { start < it.endMs && it.startMs < start + FikradoBrand.STAT_CARD_MS }) {
                    statSteps += EditStep(
                        id = "stat-$index", kind = StepKind.STAT_CARD, startMs = start, durationMs = FikradoBrand.STAT_CARD_MS,
                        title = "Kaarka xogta", detail = "${stat.value} · ${stat.label}",
                        card = CardSpec(StepKind.STAT_CARD, kicker = b.kicker, value = stat.value, label = stat.label),
                    )
                }
            }
        }

        val steps = mutableListOf<EditStep>()
        if (openMs > 0L) steps += EditStep(
            id = "opening", kind = StepKind.OPENING_CARD, startMs = 0L, durationMs = openMs,
            title = "Furitaan · su'aal", detail = opening,
            card = CardSpec(StepKind.OPENING_CARD, kicker = b.kicker.ifBlank { template.title }, text = opening),
        )

        // Beats fill the body around the number cards.
        val videoCursor = mutableMapOf<String, Long>()
        var mediaIndex = 0
        var stillIndex = 0
        var beatCount = 0
        fun fill(from: Long, to: Long) {
            var t = from
            while (to - t >= 1L) {
                val item = ordered[mediaIndex % ordered.size]
                mediaIndex++
                var length: Long
                var sourceStart = 0L
                if (item.kind == PlannerMediaKind.IMAGE) {
                    length = template.stillBeatMs
                } else {
                    val key = item.assetId.value
                    var cursor = videoCursor[key] ?: 0L
                    if (item.durationMs - cursor < MIN_BEAT_MS) cursor = 0L
                    sourceStart = cursor
                    val cap = if (voice == null) SILENT_VIDEO_BEAT_MS else template.videoBeatMs
                    length = minOf(cap, item.durationMs - cursor)
                }
                length = minOf(length, to - t)
                // No sliver at the end: the last beat takes the rest.
                if (to - t - length in 1 until MIN_BEAT_MS) {
                    length = if (item.kind == PlannerMediaKind.VIDEO) minOf(to - t, item.durationMs - sourceStart) else to - t
                }
                if (length <= 0L) break
                if (item.kind == PlannerMediaKind.VIDEO) videoCursor[item.assetId.value] = sourceStart + length
                val motion = if (item.kind == PlannerMediaKind.IMAGE) STILL_MOTIONS[stillIndex++ % STILL_MOTIONS.size] else null
                beatCount++
                steps += EditStep(
                    id = "beat-$beatCount", kind = StepKind.BEAT, startMs = t, durationMs = length,
                    title = "Qaybta $beatCount",
                    detail = item.name + (motion?.let { " · " + motionName(it) } ?: ""),
                    media = item, sourceStartMs = sourceStart, motion = motion,
                )
                t += length
            }
        }
        var cursor = bodyStart
        statSteps.sortedBy { it.startMs }.forEach { stat ->
            fill(cursor, stat.startMs)
            steps += stat
            cursor = stat.endMs
        }
        fill(cursor, bodyEnd)

        if (hasClosing) steps += EditStep(
            id = "closing", kind = StepKind.CLOSING_CARD, startMs = closeStart, durationMs = closeEnd - closeStart,
            title = "Xiritaan · su'aasha xigta", detail = closing,
            card = CardSpec(StepKind.CLOSING_CARD, kicker = "SU'AASHA XIGTA", text = closing),
        )
        // Main-track steps must touch: close any gap the rounding left.
        val story = steps.sortedBy { it.startMs }.toMutableList()
        for (i in 1 until story.size) {
            val previous = story[i - 1]
            if (story[i].startMs != previous.endMs) story[i] = story[i].copy(startMs = previous.endMs)
        }
        var end = story.lastOrNull()?.endMs ?: 0L
        if (b.endCard) {
            story += EditStep(
                id = "end", kind = StepKind.END_CARD, startMs = end, durationMs = FikradoBrand.END_CARD_MS,
                title = "Dhammaad · kaarka logo-ga", detail = "Fikrado — " + FikradoBrand.TAGLINE,
                card = CardSpec(StepKind.END_CARD, text = FikradoBrand.TAGLINE),
            )
            end += FikradoBrand.END_CARD_MS
        }

        // Captions: not over the question cards, which already show the words.
        val cardWindows = story.filter { it.kind == StepKind.OPENING_CARD || it.kind == StepKind.CLOSING_CARD }
            .map { it.startMs until it.endMs }
        val captions = words
            .filter { word -> cardWindows.none { word.startMs in it } }
            .map { if (template.captionUppercase) it.copy(text = it.text.uppercase()) else it }

        val texts = mutableListOf<PlannedText>()
        val sources = b.sources.map { it.trim() }.filter { it.isNotEmpty() }
        if (sources.isNotEmpty() && bodyEnd > bodyStart) {
            val start = maxOf(bodyStart, bodyEnd - SOURCES_MS)
            texts += PlannedText("sources", "Ilo: " + sources.joinToString(" · "), start, bodyEnd - start, ROLE_SOURCE)
        }

        val sounds = mutableListOf<PlannedSound>()
        if (voice != null) sounds += PlannedSound(voice, 0L, 1f, 0L, ROLE_VOICE)
        if (music != null) sounds += PlannedSound(music, 0L, if (voice != null) template.musicVolume else 0.6f, MUSIC_FADE_MS, ROLE_MUSIC)

        return EditPlan(
            brief = b.copy(openingQuestion = opening, closingQuestion = closing),
            steps = story,
            captions = captions,
            texts = texts,
            sounds = sounds,
            totalMs = end,
            notes = notes,
            assisted = advice != null,
        )
    }

    fun motionName(motion: String): String = when (motion) {
        ProductionLayerProperties.MOTION_ZOOM_IN -> "zoom gudaha"
        ProductionLayerProperties.MOTION_ZOOM_OUT -> "zoom dibadda"
        ProductionLayerProperties.MOTION_PAN_LEFT -> "u dhaqaaq bidix"
        ProductionLayerProperties.MOTION_PAN_RIGHT -> "u dhaqaaq midig"
        else -> "joogto"
    }

    const val ROLE_VOICE = "voice"
    const val ROLE_MUSIC = "music"
    const val ROLE_SOURCE = "source"
}
