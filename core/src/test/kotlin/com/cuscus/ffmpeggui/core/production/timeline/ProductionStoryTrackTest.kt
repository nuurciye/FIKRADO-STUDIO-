package com.cuscus.ffmpeggui.core.production.timeline

import com.cuscus.ffmpeggui.core.production.model.AssetId
import com.cuscus.ffmpeggui.core.production.model.AssetKind
import com.cuscus.ffmpeggui.core.production.model.LayerId
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties
import com.cuscus.ffmpeggui.core.production.model.ProductionScene
import com.cuscus.ffmpeggui.core.production.model.SceneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionStoryTrackTest {
    private val video = ProductionAsset(AssetId("v"), AssetKind.VIDEO, "content://v", "v.mp4", durationMs = 8_000)
    private val photo = ProductionAsset(AssetId("p"), AssetKind.IMAGE, "content://p", "p.jpg")
    private val music = ProductionAsset(AssetId("m"), AssetKind.AUDIO, "content://m", "m.mp3", durationMs = 60_000)
    private val assets = listOf(video, photo, music)

    private fun clip(id: String, start: Long, length: Long, asset: ProductionAsset = video) = ProductionLayer(
        LayerId(id),
        if (asset.kind == AssetKind.IMAGE) LayerKind.IMAGE else LayerKind.VIDEO,
        start, length, asset.id,
        zIndex = if (asset.kind == AssetKind.IMAGE) 1 else 0,
    )

    private fun scene(vararg layers: ProductionLayer) =
        ProductionScene(SceneId("s"), "Scene", layers.maxOf { it.startMs + it.durationMs }, layers.toList())

    @Test fun normalizeLaysPicturesAndClipsEndToEnd() {
        // An old project: the picture was placed at 0 on its own lane over the video.
        val normalized = ProductionStoryTrack.normalize(scene(clip("a", 0, 4_000), clip("img", 0, 5_000, photo)))
        val main = ProductionStoryTrack.mainTrack(normalized)
        assertEquals(listOf("a", "img"), main.map { it.id.value })
        assertEquals(listOf(0L, 4_000L), main.map { it.startMs })
        assertTrue(main.all { it.zIndex == 0 })
        assertEquals(9_000L, normalized.durationMs)
        assertEquals(9_000L, ProductionStoryTrack.videoLengthMs(normalized))
    }

    @Test fun reorderSwapsNeighboursAndKeepsTheTrackContinuous() {
        val start = ProductionStoryTrack.normalize(scene(clip("a", 0, 2_000), clip("b", 2_000, 3_000), clip("c", 5_000, 1_000)))
        val moved = ProductionStoryTrack.reorder(start, "c", -1)
        val main = ProductionStoryTrack.mainTrack(moved)
        assertEquals(listOf("a", "c", "b"), main.map { it.id.value })
        assertEquals(listOf(0L, 2_000L, 3_000L), main.map { it.startMs })
    }

    @Test fun resizingAPictureChangesOnlyItsLengthAndPushesLaterClips() {
        val start = ProductionStoryTrack.normalize(scene(clip("img", 0, 5_000, photo), clip("a", 5_000, 2_000)))
        val longer = ProductionStoryTrack.resize(start, assets, "img", 1_500)
        val main = ProductionStoryTrack.mainTrack(longer)
        assertEquals(6_500L, main[0].durationMs)
        assertEquals(6_500L, main[1].startMs)
        val tiny = ProductionStoryTrack.resize(longer, assets, "img", -60_000)
        assertEquals(ProductionStoryTrack.MIN_LENGTH_MS, ProductionStoryTrack.mainTrack(tiny)[0].durationMs)
    }

    @Test fun resizingAVideoNeverPassesItsSourceEnd() {
        val start = ProductionStoryTrack.normalize(scene(clip("a", 0, 7_000)))
        val longer = ProductionStoryTrack.resize(start, assets, "a", 5_000)
        val layer = longer.layers.single()
        assertEquals(8_000L, layer.durationMs)
        assertEquals("8000", layer.properties[ProductionSceneTimeline.SOURCE_OUT_KEY])
    }

    @Test fun duplicateOfAMainClipPlaysRightAfterIt() {
        val start = ProductionStoryTrack.normalize(scene(clip("a", 0, 2_000), clip("b", 2_000, 2_000)))
        val copied = ProductionStoryTrack.duplicate(start, "a", "a2")
        assertEquals(listOf("a", "a2", "b"), ProductionStoryTrack.mainTrack(copied).map { it.id.value })
        assertEquals(6_000L, copied.durationMs)
    }

    @Test fun freeLayersKeepTheirTimeAndExtendTheScene() {
        val start = ProductionStoryTrack.normalize(scene(clip("a", 0, 3_000)))
        val title = ProductionStoryTrack.textLayer("t", "Hello", startMs = 1_000, durationMs = 4_000)
        val withTitle = ProductionStoryTrack.put(start, title)
        assertEquals(5_000L, withTitle.durationMs)
        assertEquals(3_000L, ProductionStoryTrack.videoLengthMs(withTitle))
        val shifted = ProductionStoryTrack.shift(withTitle, "t", 500)
        assertEquals(1_500L, shifted.layers.first { it.id.value == "t" }.startMs)
        assertEquals("Hello", shifted.layers.first { it.id.value == "t" }.properties[ProductionLayerProperties.TEXT])
    }

    @Test fun newClipsJoinTheEndOfTheStory() {
        val start = ProductionStoryTrack.normalize(scene(clip("a", 0, 3_000)))
        val added = ProductionStoryTrack.put(start, clip("img", 0, 5_000, photo))
        val main = ProductionStoryTrack.mainTrack(added)
        assertEquals(listOf("a", "img"), main.map { it.id.value })
        assertEquals(3_000L, main[1].startMs)
    }

    @Test fun splitPictureInTwoHalves() {
        val start = ProductionStoryTrack.normalize(scene(clip("img", 0, 5_000, photo)))
        val split = ProductionStoryTrack.splitInHalf(start, "img", "img2")
        assertEquals(listOf(2_500L, 2_500L), ProductionStoryTrack.mainTrack(split).map { it.durationMs })
        assertEquals(5_000L, split.durationMs)
    }

    @Test fun removeShortensTheScene() {
        val start = ProductionStoryTrack.normalize(scene(clip("a", 0, 3_000), clip("b", 3_000, 2_000)))
        val removed = ProductionStoryTrack.remove(start, "a")
        assertEquals(0L, removed.layers.single().startMs)
        assertEquals(2_000L, removed.durationMs)
    }
}
