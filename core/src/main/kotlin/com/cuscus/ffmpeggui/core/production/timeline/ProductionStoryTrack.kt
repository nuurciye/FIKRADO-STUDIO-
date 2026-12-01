package com.cuscus.ffmpeggui.core.production.timeline

import com.cuscus.ffmpeggui.core.production.model.LayerId
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties
import com.cuscus.ffmpeggui.core.production.model.ProductionScene

/**
 * The editing rules of a FIKRADO story: one main picture track plus free tracks.
 *
 * - The main track holds VIDEO clips and IMAGE stills. They always play one after
 *   another from 0 ms, with no gap and no overlap, in the order the user set.
 *   That is exactly what the FFmpeg export joins, so what is edited is what renders.
 * - AUDIO (voice-over, music) and TEXT (titles, captions) layers keep their own
 *   position on the output clock and may overlap anything.
 * - The scene lasts until its last layer ends. The exported video lasts as long as
 *   the main track; sound and text past its end are cut there.
 *
 * Every operation returns a normalized scene and never mutates its input.
 */
object ProductionStoryTrack {
    const val MIN_LENGTH_MS = 500L
    const val MAX_STILL_LENGTH_MS = 10 * 60_000L

    fun isMainTrack(layer: ProductionLayer): Boolean =
        layer.kind == LayerKind.VIDEO || layer.kind == LayerKind.IMAGE

    /** Main-track layers in play order. */
    fun mainTrack(scene: ProductionScene): List<ProductionLayer> =
        scene.layers.withIndex()
            .filter { isMainTrack(it.value) }
            .sortedWith(compareBy({ it.value.startMs }, { it.index }))
            .map { it.value }

    /** Length of the picture the export will produce. */
    fun videoLengthMs(scene: ProductionScene): Long = mainTrack(scene).sumOf { it.durationMs.coerceAtLeast(0L) }

    /** Lays the main track end to end from 0 in its current order and recomputes the scene length. */
    fun normalize(scene: ProductionScene): ProductionScene = relayout(scene, mainTrack(scene))

    /** Moves a main-track clip one place earlier ([direction] < 0) or later (> 0). */
    fun reorder(scene: ProductionScene, layerId: String, direction: Int): ProductionScene {
        val order = mainTrack(scene).toMutableList()
        val index = order.indexOfFirst { it.id.value == layerId }
        if (index < 0 || direction == 0) return normalize(scene)
        val target = (index + direction.coerceIn(-1, 1)).coerceIn(0, order.lastIndex)
        if (target == index) return normalize(scene)
        val item = order.removeAt(index)
        order.add(target, item)
        return relayout(scene, order)
    }

    /**
     * Lengthens ([deltaMs] > 0) or shortens a layer. Video and audio are trimmed at
     * their source out-point (never past the source's end); stills and text simply
     * last longer or shorter.
     */
    fun resize(scene: ProductionScene, assets: List<ProductionAsset>, layerId: String, deltaMs: Long): ProductionScene {
        val layer = scene.layers.firstOrNull { it.id.value == layerId } ?: return scene
        val resized = when (layer.kind) {
            LayerKind.VIDEO, LayerKind.AUDIO -> ProductionLayerTimeline.trimEnd(scene, assets, layerId, deltaMs)
            else -> {
                val length = (layer.durationMs + deltaMs).coerceIn(MIN_LENGTH_MS, MAX_STILL_LENGTH_MS)
                scene.copy(layers = scene.layers.map { if (it.id == layer.id) it.copy(durationMs = length) else it })
            }
        }
        return normalize(resized)
    }

    /** Moves a free (AUDIO or TEXT) layer along the output clock; main-track clips are reordered instead. */
    fun shift(scene: ProductionScene, layerId: String, deltaMs: Long): ProductionScene {
        val layer = scene.layers.firstOrNull { it.id.value == layerId } ?: return scene
        if (isMainTrack(layer)) return reorder(scene, layerId, deltaMs.compareTo(0L))
        return normalize(ProductionLayerTimeline.move(scene, layerId, deltaMs))
    }

    /** Cuts a layer in two at its middle; the new half gets [newLayerId]. */
    fun splitInHalf(scene: ProductionScene, layerId: String, newLayerId: String): ProductionScene {
        val layer = scene.layers.firstOrNull { it.id.value == layerId } ?: return scene
        if (layer.durationMs < 2 * MIN_LENGTH_MS) return scene
        val half = layer.durationMs / 2L
        val split = if (layer.kind == LayerKind.VIDEO || layer.kind == LayerKind.AUDIO) {
            ProductionLayerTimeline.split(scene, layerId, layer.startMs + half, newLayerId)
        } else {
            val left = layer.copy(durationMs = half)
            val right = layer.copy(id = LayerId(newLayerId), startMs = layer.startMs + half, durationMs = layer.durationMs - half)
            scene.copy(layers = scene.layers.flatMap { if (it.id == layer.id) listOf(left, right) else listOf(it) })
        }
        return normalize(split)
    }

    /** Repeats a layer right after itself (main track: the next clip moves later). */
    fun duplicate(scene: ProductionScene, layerId: String, newLayerId: String): ProductionScene {
        val layer = scene.layers.firstOrNull { it.id.value == layerId } ?: return scene
        val copy = layer.copy(id = LayerId(newLayerId), startMs = layer.startMs + layer.durationMs)
        if (!isMainTrack(layer)) return normalize(scene.copy(layers = scene.layers + copy))
        val order = mainTrack(scene).toMutableList()
        order.add(order.indexOfFirst { it.id == layer.id } + 1, copy)
        return relayout(scene.copy(layers = scene.layers + copy), order)
    }

    fun remove(scene: ProductionScene, layerId: String): ProductionScene =
        normalize(scene.copy(layers = scene.layers.filterNot { it.id.value == layerId }))

    /** Adds (or, for an existing id, replaces) a layer and normalizes. */
    fun put(scene: ProductionScene, layer: ProductionLayer): ProductionScene {
        val exists = scene.layers.any { it.id == layer.id }
        val layers = if (exists) scene.layers.map { if (it.id == layer.id) layer else it } else scene.layers + layer
        val withLayer = scene.copy(layers = layers)
        if (!exists && isMainTrack(layer)) {
            // A new clip joins the end of the story.
            val order = mainTrack(scene) + layer
            return relayout(withLayer, order)
        }
        return normalize(withLayer)
    }

    /** A title or caption shown from [startMs] for [durationMs]. */
    fun textLayer(
        id: String,
        text: String,
        startMs: Long,
        durationMs: Long = ProductionLayerProperties.DEFAULT_TEXT_MS,
        position: String = ProductionLayerProperties.POSITION_BOTTOM,
        size: String = ProductionLayerProperties.SIZE_MEDIUM,
    ): ProductionLayer = ProductionLayer(
        id = LayerId(id),
        kind = LayerKind.TEXT,
        startMs = startMs.coerceAtLeast(0L),
        durationMs = durationMs.coerceAtLeast(MIN_LENGTH_MS),
        zIndex = 2,
        properties = mapOf(
            ProductionLayerProperties.TEXT to text,
            ProductionLayerProperties.TEXT_POSITION to position,
            ProductionLayerProperties.TEXT_SIZE to size,
            ProductionLayerProperties.TEXT_COLOR to "FFFFFFFF",
            ProductionLayerProperties.TEXT_BOX to "true",
        ),
    )

    private fun relayout(scene: ProductionScene, order: List<ProductionLayer>): ProductionScene {
        var cursor = 0L
        val placed = order.associate { layer ->
            val length = layer.durationMs.coerceAtLeast(0L)
            val moved = layer.copy(startMs = cursor, zIndex = 0)
            cursor += length
            layer.id to moved
        }
        // Main track first, in play order; free layers after, in their stored order.
        val layers = order.map { placed.getValue(it.id) } + scene.layers.filterNot { isMainTrack(it) }
        val end = layers.maxOfOrNull { it.startMs + it.durationMs.coerceAtLeast(0L) } ?: 0L
        return scene.copy(layers = layers, durationMs = end)
    }
}
