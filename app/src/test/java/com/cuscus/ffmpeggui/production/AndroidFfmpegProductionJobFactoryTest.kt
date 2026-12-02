package com.cuscus.ffmpeggui.production

import com.cuscus.ffmpeggui.core.engine.MediaProbe
import com.cuscus.ffmpeggui.core.engine.ConversionOutcome
import com.cuscus.ffmpeggui.core.model.MediaInfo
import com.cuscus.ffmpeggui.core.production.model.*
import com.cuscus.ffmpeggui.core.production.render.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AndroidFfmpegProductionJobFactoryTest {
    private val sceneId = SceneId("scene-1")
    private val assetId = AssetId("asset-1")

    private fun request(
        layer: ProductionLayer = ProductionLayer(LayerId("layer-1"), LayerKind.VIDEO, 0, 5_000, assetId),
        asset: ProductionAsset = ProductionAsset(assetId, AssetKind.VIDEO, "content://media/video/1", "clip.mp4", durationMs = 5_000),
        output: RenderOutputSpec = RenderOutputSpec(1920, 1080, 30, 1, "mp4", "h264", outputUri = "content://output/1"),
        sceneDurationMs: Long = 5_000,
        layers: List<ProductionLayer> = listOf(layer),
        assets: List<ProductionAsset> = listOf(asset),
    ) = EngineRenderRequest(
        jobId = RenderJobId("job-1"),
        project = ProductionProject(
            id = ProjectId("project-1"),
            name = "Documentary",
            profile = ProductionProfile.DOCUMENTARY,
            settings = ProductionSettings(1920, 1080, 30),
            assets = assets,
            scenes = listOf(ProductionScene(sceneId, "Scene 1", sceneDurationMs, layers)),
        ),
        sceneIds = listOf(sceneId),
        output = output,
    )

    private fun factory(infos: Map<String, MediaInfo?> = mapOf(
        "content://media/video/1" to MediaInfo.of(
            durationMs = 5_000, isVideo = true, width = 1920, height = 1080,
            fileSizeBytes = 1_000_000, hasAudio = true, frameRate = 30f,
        ),
        "content://media/video/2" to MediaInfo.of(
            durationMs = 5_000, isVideo = true, width = 1920, height = 1080,
            fileSizeBytes = 1_200_000, hasAudio = true, frameRate = 30f,
        ),
    )) = AndroidFfmpegProductionJobFactory(object : MediaProbe {
        override fun describe(sourceUri: String): MediaInfo? = infos[sourceUri]
        override fun durationMs(sourceUri: String): Long = infos[sourceUri]?.durationMs ?: 0L
        override fun displayName(sourceUri: String): String? = sourceUri.substringAfterLast('/')
    })

    @Test fun mapsValidSingleVideoSceneToConversionJob() = runBlocking {
        val prepared = factory().prepare(request())
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        assertEquals("content://media/video/1", job.sources.inputs.single().uri)
        assertEquals(5_000L, job.request.segments.single().endMs)
    }

    @Test fun mapsSequentialMultiClipSceneWithoutLosingSourceOrder() = runBlocking {
        val secondAssetId = AssetId("asset-2")
        val layers = listOf(
            ProductionLayer(LayerId("clip-a"), LayerKind.VIDEO, 0, 5_000, assetId),
            ProductionLayer(LayerId("clip-b"), LayerKind.VIDEO, 5_000, 3_000, secondAssetId),
            ProductionLayer(LayerId("clip-c"), LayerKind.VIDEO, 8_000, 2_000, assetId),
        )
        val assets = listOf(
            ProductionAsset(assetId, AssetKind.VIDEO, "content://media/video/1", "a.mp4", durationMs = 5_000),
            ProductionAsset(secondAssetId, AssetKind.VIDEO, "content://media/video/2", "b.mp4", durationMs = 5_000),
        )
        val prepared = factory().prepare(request(
            layers = layers, assets = assets, sceneDurationMs = 10_000,
        ))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        // Source table is de-duplicated; timeline order is represented by segment indices.
        assertEquals(listOf(
            "content://media/video/1",
            "content://media/video/2",
        ), job.sources.inputs.map { it.uri })
        assertEquals(listOf(0, 1, 0), job.request.segments.map { it.source })
        assertEquals(listOf(5_000L, 3_000L, 2_000L), job.request.segments.map { it.endMs })
        assertEquals(listOf("clip-a", "clip-b", "clip-c"), job.request.segments.map { it.clipId })
    }

    @Test fun preservesTrimmedSourceInAndOutPointsInExportSegments() = runBlocking {
        val trimmed = ProductionLayer(
            id = LayerId("layer-trimmed"),
            kind = LayerKind.VIDEO,
            startMs = 0L,
            durationMs = 2_500L,
            assetId = assetId,
            properties = mapOf("sourceStartMs" to "1500", "sourceEndMs" to "4000"),
        )
        val prepared = factory().prepare(request(layer = trimmed, sceneDurationMs = 2_500L))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val segment = requireNotNull(prepared.job).request.segments.single()
        assertEquals(1_500L, segment.startMs)
        assertEquals(4_000L, segment.endMs)
        assertEquals(2_500L, segment.durationMs)
    }

    @Test fun rejectsTrimmedSourceRangeBeyondReadableMediaDuration() = runBlocking {
        val invalid = ProductionLayer(
            id = LayerId("layer-invalid-range"),
            kind = LayerKind.VIDEO,
            startMs = 0L,
            durationMs = 2_000L,
            assetId = assetId,
            properties = mapOf("sourceStartMs" to "4000", "sourceEndMs" to "6000"),
        )
        val result = factory().prepare(request(layer = invalid, sceneDurationMs = 2_000L))
        assertEquals("clip_exceeds_source", result.issues.single().code)
    }

    @Test fun rejectsTrimmedSourceRangeWhoseLengthDoesNotMatchClipDuration() = runBlocking {
        val invalid = ProductionLayer(
            id = LayerId("layer-mismatched-range"),
            kind = LayerKind.VIDEO,
            startMs = 0L,
            durationMs = 2_000L,
            assetId = assetId,
            properties = mapOf("sourceStartMs" to "1000", "sourceEndMs" to "4000"),
        )
        val result = factory().prepare(request(layer = invalid, sceneDurationMs = 2_000L))
        assertEquals("source_range_duration_mismatch", result.issues.single().code)
    }

    @Test fun rejectsTimelineGapInsteadOfSilentlyFlatteningIt() = runBlocking {
        val layers = listOf(
            ProductionLayer(LayerId("clip-a"), LayerKind.VIDEO, 0, 2_000, assetId),
            ProductionLayer(LayerId("clip-b"), LayerKind.VIDEO, 3_000, 2_000, assetId),
        )
        val result = factory().prepare(request(layers = layers, sceneDurationMs = 5_000))
        assertEquals("timeline_gap", result.issues.single().code)
    }

    @Test fun rejectsOverlappingClipsInsteadOfChangingTheirTiming() = runBlocking {
        val layers = listOf(
            ProductionLayer(LayerId("clip-a"), LayerKind.VIDEO, 0, 3_000, assetId),
            ProductionLayer(LayerId("clip-b"), LayerKind.VIDEO, 2_000, 3_000, assetId),
        )
        val result = factory().prepare(request(layers = layers, sceneDurationMs = 5_000))
        assertEquals("overlapping_clips", result.issues.single().code)
    }

    @Test fun rejectsSceneDurationThatDoesNotMatchSequentialClips() = runBlocking {
        val result = factory().prepare(request(sceneDurationMs = 6_000))
        assertEquals("scene_duration_mismatch", result.issues.single().code)
    }

    @Test fun rejectsMultipleScenesBeforeProbing() = runBlocking {
        var probes = 0
        val probe = object : MediaProbe {
            override fun describe(sourceUri: String): MediaInfo? { probes++; return null }
            override fun durationMs(sourceUri: String) = 0L
            override fun displayName(sourceUri: String): String? = null
        }
        val multi = request().copy(sceneIds = listOf(sceneId, SceneId("scene-2")))
        val result = AndroidFfmpegProductionJobFactory(probe).prepare(multi)
        assertEquals("single_scene_required", result.issues.single().code)
        assertEquals(0, probes)
    }

    @Test fun rejectsNonVideoLayer() = runBlocking {
        val result = factory().prepare(request(
            layer = ProductionLayer(LayerId("layer-1"), LayerKind.TEXT, 0, 5_000, assetId),
        ))
        assertEquals("video_layer_required", result.issues.single().code)
    }

    @Test fun rejectsNonVideoAsset() = runBlocking {
        val result = factory().prepare(request(
            asset = ProductionAsset(assetId, AssetKind.IMAGE, "content://media/image/1", "still.png"),
        ))
        assertEquals("asset_not_video", result.issues.single().code)
    }

    @Test fun rejectsUnreadableSource() = runBlocking {
        val result = factory(infos = emptyMap()).prepare(request())
        assertEquals("source_unreadable", result.issues.single().code)
    }

    @Test fun rejectsUnsupportedFrameRate() = runBlocking {
        val result = factory().prepare(request(output = RenderOutputSpec(
            1920, 1080, 25, 1, "mp4", "h264", outputUri = "content://output/1",
        )))
        assertEquals("unsupported_frame_rate", result.issues.single().code)
    }

    @Test fun rejectsUnsupportedContainer() = runBlocking {
        val result = factory().prepare(request(output = RenderOutputSpec(
            1920, 1080, 30, 1, "webm", "vp9", outputUri = "content://output/1",
        )))
        assertEquals("unsupported_container", result.issues.single().code)
    }

    @Test fun rejectsUnsupportedVideoCodec() = runBlocking {
        val result = factory().prepare(request(output = RenderOutputSpec(
            1920, 1080, 30, 1, "mp4", "vp9", outputUri = "content://output/1",
        )))
        assertEquals("unsupported_video_codec", result.issues.single().code)
    }

    @Test fun rejectsUnsupportedAudioCodec() = runBlocking {
        val result = factory().prepare(request(output = RenderOutputSpec(
            1920, 1080, 30, 1, "mp4", "h264", "opus", "content://output/1",
        )))
        assertEquals("unsupported_audio_codec", result.issues.single().code)
    }

    @Test fun mapsAudioLayerToPlacedSoundAndKeepsItsTrimAndTimelinePosition() = runBlocking {
        val audioId = AssetId("music-1")
        val audioLayer = ProductionLayer(
            id = LayerId("music-layer"),
            kind = LayerKind.AUDIO,
            startMs = 1_250L,
            durationMs = 3_000L,
            assetId = audioId,
            properties = mapOf(
                "sourceStartMs" to "2000",
                "sourceEndMs" to "5000",
                "speed" to "1.5",
                "repeats" to "2",
            ),
        )
        val audioAsset = ProductionAsset(
            audioId, AssetKind.AUDIO, "content://media/audio/music", "music.mp3", durationMs = 10_000L,
        )
        val infos = mapOf(
            "content://media/video/1" to MediaInfo.of(
                durationMs = 5_000, isVideo = true, width = 1920, height = 1080,
                fileSizeBytes = 1_000_000, hasAudio = true, frameRate = 30f,
            ),
            "content://media/audio/music" to MediaInfo.of(
                durationMs = 10_000, isVideo = false, width = 0, height = 0,
                fileSizeBytes = 500_000, hasAudio = true,
            ),
        )
        val prepared = factory(infos).prepare(request(
            layers = listOf(
                ProductionLayer(LayerId("video-layer"), LayerKind.VIDEO, 0, 5_000, assetId),
                audioLayer,
            ),
            assets = listOf(
                ProductionAsset(assetId, AssetKind.VIDEO, "content://media/video/1", "clip.mp4", durationMs = 5_000),
                audioAsset,
            ),
        ))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        assertEquals(listOf("content://media/audio/music"), job.sources.sounds.map { it.uri })
        val sound = job.request.sounds.single()
        assertEquals(1_250L, sound.startMs)
        assertEquals(2_000L, sound.trimStartMs)
        assertEquals(5_000L, sound.trimEndMs)
        assertEquals(1.5f, sound.speed)
        assertEquals(2, sound.repeats)
    }

    @Test fun adapterPublishesCompletedFileToTheRequestedContentUri() = runBlocking {
        val adapter = FfmpegProductionAdapter(
            runner = FfmpegProductionRunner { _, _ ->
                ConversionOutcome.Success("/private/exports/render.mp4")
            },
            jobFactory = factory(),
            outputPublisher = FfmpegProductionOutputPublisher { _, destination -> destination },
        )
        val result = adapter.render(request(), onProgress = {})
        assertTrue(result.errorMessage.orEmpty(), result.success)
        assertEquals("content://output/1", result.outputUri)
    }

    @Test fun outputPublishingFailureIsReportedAsRenderFailure() = runBlocking {
        val adapter = FfmpegProductionAdapter(
            runner = FfmpegProductionRunner { _, _ ->
                ConversionOutcome.Success("/private/exports/render.mp4")
            },
            jobFactory = factory(),
            outputPublisher = FfmpegProductionOutputPublisher { _, _ ->
                throw java.io.IOException("Destination is read-only.")
            },
        )
        val result = adapter.render(request(), onProgress = {})
        assertFalse(result.success)
        assertEquals("output_publish_failed", result.errorCode)
        assertEquals("Destination is read-only.", result.errorMessage)
    }

    // --- FIKRADO story export: pictures, titles, sound mix, vertical frame ---

    private val stillMaker = object : com.cuscus.ffmpeggui.core.engine.StillMaker {
        override fun importPicture(sourceUri: String): String? =
            if (sourceUri.contains("broken")) null else "file:///cache/still-" + sourceUri.substringAfterLast('/') + ".png"
        override fun captureFrame(sourceUri: String, positionMs: Long): String? = null
    }

    private fun storyFactory() = AndroidFfmpegProductionJobFactory(
        mediaProbe = object : MediaProbe {
            override fun describe(sourceUri: String): MediaInfo? = when {
                sourceUri.startsWith("file:///cache/still-") -> MediaInfo.of(
                    durationMs = 0, isVideo = true, width = 1200, height = 1600,
                    fileSizeBytes = 100_000, hasAudio = false, isStill = true,
                )
                sourceUri == "content://media/video/1" -> MediaInfo.of(
                    durationMs = 5_000, isVideo = true, width = 1920, height = 1080,
                    fileSizeBytes = 1_000_000, hasAudio = true, frameRate = 30f,
                )
                sourceUri == "content://media/audio/voice" -> MediaInfo.of(
                    durationMs = 20_000, isVideo = false, width = 0, height = 0,
                    fileSizeBytes = 300_000, hasAudio = true,
                )
                else -> null
            }
            override fun durationMs(sourceUri: String): Long = describe(sourceUri)?.durationMs ?: 0L
            override fun displayName(sourceUri: String): String? = null
        },
        stillMaker = stillMaker,
    )

    private val photoId = AssetId("photo-1")
    private val voiceId = AssetId("voice-1")
    private val storyAssets = listOf(
        ProductionAsset(assetId, AssetKind.VIDEO, "content://media/video/1", "clip.mp4", durationMs = 5_000),
        ProductionAsset(photoId, AssetKind.IMAGE, "content://media/image/7", "photo.jpg"),
        ProductionAsset(voiceId, AssetKind.AUDIO, "content://media/audio/voice", "voice.m4a", durationMs = 20_000),
    )
    private val verticalOutput = RenderOutputSpec(1080, 1920, 30, 1, "mp4", "h264", "aac", "content://output/1")

    @Test fun rendersPicturesAsStillsWithMovementBetweenVideoClips() = runBlocking {
        val layers = listOf(
            ProductionLayer(LayerId("photo-a"), LayerKind.IMAGE, 0, 4_000, photoId),
            ProductionLayer(LayerId("clip"), LayerKind.VIDEO, 4_000, 5_000, assetId),
            ProductionLayer(LayerId("photo-b"), LayerKind.IMAGE, 9_000, 3_000, photoId),
        )
        val prepared = storyFactory().prepare(request(
            layers = layers, assets = storyAssets, sceneDurationMs = 12_000, output = verticalOutput,
        ))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        // The picture is made into one still, reused by both picture clips.
        assertEquals(listOf("file:///cache/still-7.png", "content://media/video/1"), job.sources.inputs.map { it.uri })
        assertEquals(listOf(true, false), job.request.sources.map { it.isStill })
        assertEquals(listOf(0, 1, 0), job.request.segments.map { it.source })
        assertEquals(listOf(4_000L, 5_000L, 3_000L), job.request.segments.map { it.durationMs })
        // Stills alternate between a slow zoom in and out unless a movement was chosen.
        assertEquals(
            listOf(com.cuscus.ffmpeggui.core.model.MotionKind.ZOOM_IN, null, com.cuscus.ffmpeggui.core.model.MotionKind.ZOOM_OUT),
            job.request.segments.map { it.effects.motion?.kind },
        )
        assertEquals(com.cuscus.ffmpeggui.core.model.CanvasRatio.PORTRAIT_9_16, job.request.canvas)
        assertEquals(com.cuscus.ffmpeggui.core.model.Resolution.P1920, job.request.encoding.resolution)
        assertEquals(com.cuscus.ffmpeggui.core.model.CanvasFit.FILL, job.request.canvasFit)
        // The wide clip is cut to the tall frame's shape around its middle; the 3:4 still too.
        val wideCrop = requireNotNull(job.request.segments[1].effects.crop)
        assertEquals(0.3164f, wideCrop.width, 0.001f)
        assertEquals((1f - wideCrop.width) / 2f, wideCrop.left, 0.0001f)
        assertEquals(1f, wideCrop.height)
        assertEquals(0.75f, requireNotNull(job.request.segments[0].effects.crop).width, 0.001f)
    }

    @Test fun rendersTitlesAndVoiceOverOnTheOutputClockAndCutsThemAtTheVideoEnd() = runBlocking {
        val layers = listOf(
            ProductionLayer(LayerId("clip"), LayerKind.VIDEO, 0, 5_000, assetId),
            ProductionLayer(
                LayerId("voice"), LayerKind.AUDIO, 500, 8_000, voiceId,
                properties = mapOf("sourceStartMs" to "0", "sourceEndMs" to "8000", "volume" to "1.5", "fadeOutMs" to "1000"),
            ),
            com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack.textLayer(
                "title", "Taariikhda lacagta iyo sida ay u bilaabatay", startMs = 1_000, durationMs = 6_000,
                position = "top",
            ),
            com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack.textLayer(
                "late", "Never seen", startMs = 6_000, durationMs = 2_000,
            ),
        )
        val prepared = storyFactory().prepare(request(
            layers = layers, assets = storyAssets, sceneDurationMs = 8_500, output = verticalOutput,
        ))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        val sound = job.request.sounds.single()
        assertEquals(500L, sound.startMs)
        assertEquals(1.5f, sound.volume)
        assertEquals(1f, sound.fadeOutSeconds)
        val caption = job.request.textOverlays.single()
        assertEquals(1_000L, caption.startMs)
        assertEquals(5_000L, caption.endMs)
        assertEquals(null, caption.clipId)
        assertEquals(0.1f, caption.y)
        assertTrue(caption.text, caption.text.contains("\n"))
        assertTrue(caption.look.box)
        assertTrue(job.request.normalizeAudio)
        assertTrue(job.request.effects.fadeInSeconds > 0f)
    }

    @Test fun exportOptionsTurnOffFadesLevellingAndClipSound() = runBlocking {
        val options = ProductionExportOptions(fillFrame = false, fades = false, levelSound = false, clipSound = false)
        val prepared = storyFactory().prepare(request(
            assets = storyAssets,
            output = verticalOutput.copy(options = options.toMap()),
        ))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        assertEquals(com.cuscus.ffmpeggui.core.model.CanvasFit.FIT, job.request.canvasFit)
        assertEquals(0f, job.request.effects.fadeInSeconds)
        assertFalse(job.request.normalizeAudio)
        assertTrue(job.request.segments.single().effects.muted)
    }

    @Test fun reportsAnUnreadablePicture() = runBlocking {
        val broken = ProductionAsset(photoId, AssetKind.IMAGE, "content://media/image/broken", "bad.jpg")
        val prepared = storyFactory().prepare(request(
            layer = ProductionLayer(LayerId("photo"), LayerKind.IMAGE, 0, 5_000, photoId),
            assets = listOf(broken),
        ))
        assertEquals("image_unreadable", prepared.issues.single().code)
    }

    @Test fun reportsAPictureWhenNoStillMakerIsAvailable() = runBlocking {
        val prepared = factory().prepare(request(
            layer = ProductionLayer(LayerId("photo"), LayerKind.IMAGE, 0, 5_000, photoId),
            assets = storyAssets,
        ))
        assertEquals("image_import_unavailable", prepared.issues.single().code)
    }

    @Test fun rejectsAnEmptyTitle() = runBlocking {
        val layers = listOf(
            ProductionLayer(LayerId("clip"), LayerKind.VIDEO, 0, 5_000, assetId),
            com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack.textLayer("t", " ", startMs = 0, durationMs = 2_000),
        )
        val prepared = storyFactory().prepare(request(layers = layers, assets = storyAssets))
        assertEquals("empty_text_layer", prepared.issues.single().code)
    }

    @Test fun wrapsLongCaptionsAtSpaces() {
        assertEquals("one two\nthree", AndroidFfmpegProductionJobFactory.wrap("one two three", 8))
        assertEquals("abcdefgh\nij", AndroidFfmpegProductionJobFactory.wrap("abcdefghij", 8))
    }

    @Test fun rendersFikradoWordCaptionsInEmberAndMutesClipsUnderNarration() = runBlocking {
        val words = listOf(
            com.cuscus.ffmpeggui.core.subtitles.SpokenWord(100, 400, "Ma"),
            com.cuscus.ffmpeggui.core.subtitles.SpokenWord(400, 900, "ogtahay?"),
            com.cuscus.ffmpeggui.core.subtitles.SpokenWord(6_000, 6_500, "late"),
        )
        val layers = listOf(
            ProductionLayer(LayerId("clip"), LayerKind.VIDEO, 0, 5_000, assetId, properties = mapOf("muted" to "true")),
            ProductionLayer(
                LayerId("captions"), LayerKind.TEXT, 0, 6_500,
                properties = mapOf(
                    com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler.ROLE to com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler.ROLE_CAPTIONS,
                    com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler.WORDS to com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler.encodeWords(words),
                ),
            ),
        )
        val factory = AndroidFfmpegProductionJobFactory(
            mediaProbe = object : MediaProbe {
                override fun describe(sourceUri: String): MediaInfo? = MediaInfo.of(5_000, true, 1920, 1080, 1, true, frameRate = 30f)
                override fun durationMs(sourceUri: String) = 5_000L
                override fun displayName(sourceUri: String): String? = null
            },
            brandFonts = { AndroidFfmpegProductionJobFactory.BrandFontFiles("/f/display.ttf", "/f/bold.ttf", "/f/medium.ttf") },
        )
        val prepared = factory.prepare(request(layers = layers, sceneDurationMs = 6_500))
        assertTrue(prepared.issues.toString(), prepared.issues.isEmpty())
        val job = requireNotNull(prepared.job)
        assertEquals(listOf("Ma", "ogtahay?"), job.request.placedWords.map { it.text })
        val style = requireNotNull(job.request.subtitleStyle)
        assertEquals(com.cuscus.ffmpeggui.core.production.fikrado.FikradoBrand.EMBER, style.highlightColor)
        assertEquals("/f/bold.ttf", style.fontFile)
        assertTrue(job.request.hasSpokenSubtitles)
        assertTrue(job.request.textOverlays.isEmpty())
        assertTrue(job.request.segments.single().effects.muted)
    }
}
