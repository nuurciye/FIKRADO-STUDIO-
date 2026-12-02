package com.cuscus.ffmpeggui.core.production.fikrado

import com.cuscus.ffmpeggui.core.production.model.LayerId
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties as Props
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionScene
import com.cuscus.ffmpeggui.core.production.model.SceneId
import com.cuscus.ffmpeggui.core.production.timeline.ProductionSceneTimeline
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import com.cuscus.ffmpeggui.core.subtitles.SpokenWord

/**
 * Builds the production scene an approved [EditPlan] describes: the story track
 * (cards and beats in order), the word captions, the sources line and the sounds.
 * The result opens in the editor like any other production and exports through
 * the same FFmpeg engine.
 */
object FikradoAssembler {
    const val ROLE = "role"
    const val ROLE_CAPTIONS = "captions"
    const val ROLE_SOURCE = "source"
    const val ROLE_CARD = "card"
    const val WORDS = "words"
    const val CAPTION_SIZE = "captionSize"
    const val CAPTION_UPPERCASE = "captionUppercase"

    /**
     * @param cards the drawn picture of every card step, by step id (see [CardSpec])
     * @param newId makes the ids of the new layers and scene
     */
    fun assemble(
        project: ProductionProject,
        plan: EditPlan,
        cards: Map<String, ProductionAsset>,
        newId: () -> String,
    ): ProductionProject {
        val layers = mutableListOf<ProductionLayer>()
        val voiceOver = plan.sounds.any { it.role == FikradoPlanner.ROLE_VOICE }
        plan.steps.forEach { step ->
            when (step.kind) {
                StepKind.BEAT -> {
                    val media = requireNotNull(step.media) { "Beat ${step.id} has no media." }
                    layers += if (media.kind == PlannerMediaKind.IMAGE) {
                        ProductionLayer(
                            id = LayerId(newId()), kind = LayerKind.IMAGE,
                            startMs = step.startMs, durationMs = step.durationMs, assetId = media.assetId,
                            properties = mapOf(Props.MOTION to (step.motion ?: Props.MOTION_ZOOM_IN)),
                        )
                    } else {
                        ProductionLayer(
                            id = LayerId(newId()), kind = LayerKind.VIDEO,
                            startMs = step.startMs, durationMs = step.durationMs, assetId = media.assetId,
                            properties = mapOf(
                                ProductionSceneTimeline.SOURCE_IN_KEY to step.sourceStartMs.toString(),
                                ProductionSceneTimeline.SOURCE_OUT_KEY to (step.sourceStartMs + step.durationMs).toString(),
                                // Under a narration the clips' own sound would talk over it.
                                Props.MUTED to voiceOver.toString(),
                            ),
                        )
                    }
                }
                else -> {
                    val card = cards[step.id] ?: throw IllegalArgumentException("Kaarka \"${step.title}\" lama sawirin.")
                    layers += ProductionLayer(
                        id = LayerId(newId()), kind = LayerKind.IMAGE,
                        startMs = step.startMs, durationMs = step.durationMs, assetId = card.id,
                        properties = mapOf(
                            ROLE to ROLE_CARD,
                            // The question cards drift in slowly; the logo card stays still.
                            Props.MOTION to if (step.kind == StepKind.END_CARD) Props.MOTION_NONE else Props.MOTION_ZOOM_IN,
                        ),
                    )
                }
            }
        }
        if (plan.captions.isNotEmpty()) {
            val end = plan.captions.maxOf { it.endMs }
            layers += ProductionLayer(
                id = LayerId(newId()), kind = LayerKind.TEXT,
                startMs = 0L, durationMs = end.coerceAtLeast(1L), zIndex = 3,
                properties = mapOf(
                    ROLE to ROLE_CAPTIONS,
                    WORDS to encodeWords(plan.captions),
                    CAPTION_SIZE to plan.brief.template.captionSize.toString(),
                    CAPTION_UPPERCASE to plan.brief.template.captionUppercase.toString(),
                    Props.TEXT to plan.captions.joinToString(" ") { it.text }.take(200),
                ),
            )
        }
        plan.texts.forEach { text ->
            layers += ProductionLayer(
                id = LayerId(newId()), kind = LayerKind.TEXT,
                startMs = text.startMs, durationMs = text.durationMs, zIndex = 2,
                properties = mapOf(
                    ROLE to text.role,
                    Props.TEXT to text.text,
                    Props.TEXT_POSITION to Props.POSITION_BOTTOM,
                    Props.TEXT_SIZE to Props.SIZE_SMALL,
                    Props.TEXT_COLOR to FikradoBrand.SAND.toString(16).uppercase(),
                    Props.TEXT_BOX to "false",
                ),
            )
        }
        plan.sounds.forEach { sound ->
            val length = minOf(sound.sound.durationMs, plan.totalMs - sound.startMs).coerceAtLeast(1L)
            layers += ProductionLayer(
                id = LayerId(newId()), kind = LayerKind.AUDIO,
                startMs = sound.startMs, durationMs = length, assetId = sound.sound.assetId,
                zIndex = if (sound.role == FikradoPlanner.ROLE_VOICE) -1 else -2,
                properties = mapOf(
                    ProductionSceneTimeline.SOURCE_IN_KEY to "0",
                    ProductionSceneTimeline.SOURCE_OUT_KEY to length.toString(),
                    Props.VOLUME to sound.volume.toString(),
                    Props.FADE_IN_MS to sound.fadeMs.toString(),
                    Props.FADE_OUT_MS to sound.fadeMs.toString(),
                    ROLE to sound.role,
                ),
            )
        }
        val scene = ProductionStoryTrack.normalize(
            ProductionScene(
                id = project.scenes.firstOrNull()?.id ?: SceneId(newId()),
                name = plan.brief.template.title,
                durationMs = 0L,
                layers = layers,
            ),
        )
        val newAssets = cards.values.filter { card -> project.assets.none { it.id == card.id } }
        return project.copy(
            assets = project.assets + newAssets,
            scenes = listOf(scene) + project.scenes.drop(1),
            metadata = project.metadata.copy(description = plan.brief.prompt.ifBlank { project.metadata.description }),
        )
    }

    /** Words as "start,end,text" lines (text never holds a line break). */
    fun encodeWords(words: List<SpokenWord>): String =
        words.joinToString("\n") { "${it.startMs},${it.endMs},${it.text.replace('\n', ' ')}" }

    fun decodeWords(encoded: String?): List<SpokenWord> = encoded.orEmpty().lineSequence().mapNotNull { line ->
        val parts = line.split(',', limit = 3)
        if (parts.size != 3) return@mapNotNull null
        val start = parts[0].toLongOrNull() ?: return@mapNotNull null
        val end = parts[1].toLongOrNull() ?: return@mapNotNull null
        if (end < start || parts[2].isBlank()) null else SpokenWord(start, end, parts[2])
    }.toList()
}
