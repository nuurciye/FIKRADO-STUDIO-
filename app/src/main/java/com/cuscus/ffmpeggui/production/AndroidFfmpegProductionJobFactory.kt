package com.cuscus.ffmpeggui.production

import com.cuscus.ffmpeggui.core.engine.CommandMode
import com.cuscus.ffmpeggui.core.engine.ConversionJob
import com.cuscus.ffmpeggui.core.engine.MediaProbe
import com.cuscus.ffmpeggui.core.engine.MediaSources
import com.cuscus.ffmpeggui.core.engine.NamedSource
import com.cuscus.ffmpeggui.core.engine.StillMaker
import com.cuscus.ffmpeggui.core.model.CanvasFit
import com.cuscus.ffmpeggui.core.model.CanvasRatio
import com.cuscus.ffmpeggui.core.model.ConversionRequest
import com.cuscus.ffmpeggui.core.model.CpuEncoderSpeed
import com.cuscus.ffmpeggui.core.model.CropRect
import com.cuscus.ffmpeggui.core.model.Effects
import com.cuscus.ffmpeggui.core.model.EncodingSettings
import com.cuscus.ffmpeggui.core.model.Framerate
import com.cuscus.ffmpeggui.core.model.HardwareEncoder
import com.cuscus.ffmpeggui.core.model.MotionKind
import com.cuscus.ffmpeggui.core.model.OutputFormat
import com.cuscus.ffmpeggui.core.model.PlacedSound
import com.cuscus.ffmpeggui.core.model.Resolution
import com.cuscus.ffmpeggui.core.model.Segment
import com.cuscus.ffmpeggui.core.model.SourceInfo
import com.cuscus.ffmpeggui.core.model.StillMotion
import com.cuscus.ffmpeggui.core.model.TextLook
import com.cuscus.ffmpeggui.core.model.TextOverlay
import com.cuscus.ffmpeggui.core.production.model.AssetKind
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.LayerTransform
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties as Props
import com.cuscus.ffmpeggui.core.production.render.EngineRenderRequest
import com.cuscus.ffmpeggui.core.production.render.FfmpegJobPreparation
import com.cuscus.ffmpeggui.core.production.render.FfmpegProductionJobFactory
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.render.RenderIssue
import com.cuscus.ffmpeggui.core.production.timeline.ProductionAudioTimeline
import com.cuscus.ffmpeggui.core.production.timeline.ProductionSceneTimeline
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoBrand
import com.cuscus.ffmpeggui.core.subtitles.SpokenWord
import com.cuscus.ffmpeggui.core.subtitles.SubtitleLook
import com.cuscus.ffmpeggui.core.subtitles.SubtitleStyle
import com.cuscus.ffmpeggui.core.subtitles.WordHighlight

/**
 * Android bridge from a FIKRADO story scene to the existing FFmpeg pipeline.
 *
 * - The main track (VIDEO clips and IMAGE stills, see ProductionStoryTrack) becomes
 *   the joined segments, in order. It must start at 0 with no gap and no overlap.
 * - AUDIO layers become placed sounds (voice-over, music) with volume and fades.
 * - TEXT layers become captions of the whole video on the output clock.
 * - The export's finishing choices (ProductionExportOptions) set the frame fit,
 *   whole-video fades, loudness levelling and quality.
 *
 * Anything that cannot be rendered faithfully is reported as an issue rather than
 * silently dropped. URI staging remains the responsibility of ConversionEngine.
 */
class AndroidFfmpegProductionJobFactory(
    private val mediaProbe: MediaProbe,
    /** Turns pictures into clip-ready stills; without it IMAGE layers are reported as unsupported. */
    private val stillMaker: StillMaker? = null,
    /** The phone's video encoder when one is known to work (x264 is the fallback). */
    private val hardwareEncoder: () -> HardwareEncoder? = { null },
    private val cpuSpeed: () -> CpuEncoderSpeed = { CpuEncoderSpeed.FAST },
    /** The brand's font files (FIKRADO: Fraunces and Inter); null keeps the phone's fonts. */
    private val brandFonts: () -> BrandFontFiles? = { null },
) : FfmpegProductionJobFactory {

    /** Absolute paths of the font files text is drawn with. */
    data class BrandFontFiles(
        val display: String,
        val bold: String,
        val medium: String,
    )


    override suspend fun prepare(request: EngineRenderRequest): FfmpegJobPreparation {
        fun issue(code: String, path: String, message: String) =
            FfmpegJobPreparation(issues = listOf(RenderIssue(code, path, message)))

        if (request.sceneIds.size != 1) return issue(
            "single_scene_required", "sceneIds", "The FFmpeg engine renders exactly one selected scene."
        )
        val scene = request.project.scenes.firstOrNull { it.id == request.sceneIds.single() }
            ?: return issue("unknown_scene", "sceneIds[0]", "The selected scene does not exist.")
        if (scene.layers.isEmpty()) return issue(
            "empty_scene", "scenes[${scene.id.value}].layers", "The selected scene has no clips."
        )
        if (scene.durationMs <= 0L) return issue(
            "invalid_scene_duration", "scenes[${scene.id.value}].durationMs", "Scene duration must be positive."
        )
        val options = ProductionExportOptions.from(request.output.options)

        val orderedLayers = ProductionStoryTrack.mainTrack(scene)
        if (orderedLayers.isEmpty()) return issue(
            "video_layer_required", "scenes[${scene.id.value}].layers",
            "Add at least one video clip or picture to make a video."
        )
        val sources = mutableListOf<NamedSource>()
        val sourceInfo = mutableListOf<SourceInfo>()
        val segments = mutableListOf<Segment>()
        // One still per picture asset, made once even when the picture is used several times.
        val stillsByAssetUri = mutableMapOf<String, Int>()
        var timelineCursor = 0L
        var stillCount = 0

        orderedLayers.forEachIndexed { index, layer ->
            val path = "scenes[${scene.id.value}].layers[${layer.id.value}]"
            if (layer.startMs != timelineCursor) return issue(
                if (layer.startMs < timelineCursor) "overlapping_clips" else "timeline_gap",
                "$path.startMs",
                "Main-track clips must play one after another: expected $timelineCursor ms, found ${layer.startMs} ms."
            )
            if (layer.durationMs <= 0L) return issue(
                "invalid_clip_duration", "$path.durationMs", "Clip duration must be positive."
            )
            if (layer.opacity != 1f || layer.transform != LayerTransform()) return issue(
                "unsupported_layer_transform", path,
                "Main-track clips must use the default full-frame transform and opacity 1."
            )
            if (layer.startMs + layer.durationMs > scene.durationMs) return issue(
                "clip_exceeds_scene", "$path.durationMs", "Clip extends beyond the selected scene duration."
            )
            val asset = request.project.assets.firstOrNull { it.id == layer.assetId }
                ?: return issue(
                    if (layer.kind == LayerKind.IMAGE) "missing_image_asset" else "missing_video_asset",
                    "$path.assetId", "The clip's media file is missing from the project."
                )
            if (asset.uri.isBlank()) return issue(
                "empty_asset_uri", "assets[${asset.id.value}].uri", "The media file reference is empty."
            )
            val displayName = asset.displayName.ifBlank { "clip-${index + 1}" }

            if (layer.kind == LayerKind.IMAGE) {
                if (asset.kind != AssetKind.IMAGE) return issue(
                    "asset_not_image", "assets[${asset.id.value}].kind", "A picture clip must reference an IMAGE asset."
                )
                val maker = stillMaker ?: return issue(
                    "image_import_unavailable", path, "Pictures cannot be prepared for export on this device."
                )
                val sourceIndex = stillsByAssetUri[asset.uri] ?: run {
                    val still = try { maker.importPicture(asset.uri) } catch (_: Exception) { null }
                        ?: return issue(
                            "image_unreadable", "assets[${asset.id.value}].uri",
                            "Android could not read the picture \"${asset.displayName}\"."
                        )
                    val info = try { mediaProbe.describe(still) } catch (_: Exception) { null }
                    if (info == null || info.width <= 0 || info.height <= 0) return issue(
                        "image_unreadable", "assets[${asset.id.value}].uri",
                        "Android could not read the picture \"${asset.displayName}\"."
                    )
                    sources += NamedSource(still, displayName)
                    sourceInfo += SourceInfo(
                        durationMs = 0L,
                        width = info.width,
                        height = info.height,
                        hasAudio = false,
                        isStill = true,
                        hasAlpha = info.hasAlpha,
                    )
                    sources.lastIndex.also { stillsByAssetUri[asset.uri] = it }
                }
                segments += Segment(
                    source = sourceIndex,
                    startMs = 0L,
                    endMs = layer.durationMs,
                    effects = Effects(motion = stillMotionOf(layer, stillCount)),
                    clipId = layer.id.value,
                )
                stillCount++
                timelineCursor += layer.durationMs
                return@forEachIndexed
            }

            if (asset.kind != AssetKind.VIDEO) return issue(
                "asset_not_video", "assets[${asset.id.value}].kind", "The selected clip must reference a VIDEO asset."
            )
            val info = try { mediaProbe.describe(asset.uri) } catch (_: Exception) { null }
                ?: return issue(
                    "source_unreadable", "assets[${asset.id.value}].uri",
                    "Android could not read or probe this video URI."
                )
            if (!info.isVideo || info.width <= 0 || info.height <= 0) return issue(
                "invalid_video_source", "assets[${asset.id.value}]",
                "The selected asset is not a readable video."
            )
            val availableDuration = minOf(
                asset.durationMs ?: Long.MAX_VALUE,
                info.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE,
            )
            val sourceStartMs = layer.properties[ProductionSceneTimeline.SOURCE_IN_KEY]?.toLongOrNull() ?: 0L
            val sourceEndMs = layer.properties[ProductionSceneTimeline.SOURCE_OUT_KEY]?.toLongOrNull()
                ?: (sourceStartMs + layer.durationMs)
            if (sourceStartMs < 0L || sourceEndMs <= sourceStartMs) return issue(
                "invalid_source_range", "$path.properties",
                "Source trim range must have a non-negative start and an end after the start."
            )
            if (sourceEndMs > availableDuration) return issue(
                "clip_exceeds_source", "$path.properties.${ProductionSceneTimeline.SOURCE_OUT_KEY}",
                "Clip source range exceeds the readable source duration."
            )
            if (sourceEndMs - sourceStartMs != layer.durationMs) return issue(
                "source_range_duration_mismatch", "$path.durationMs",
                "Clip duration must equal its source out-point minus its source in-point."
            )
            // Reuse one ConversionRequest source slot for repeated references to the
            // same asset. Timeline segments still retain their own order and identity.
            val sourceIndex = sources.indexOfFirst { it.uri == asset.uri }.let { existing ->
                if (existing >= 0) existing else {
                    sources += NamedSource(asset.uri, displayName)
                    sourceInfo += SourceInfo(
                        durationMs = info.durationMs,
                        width = info.width,
                        height = info.height,
                        hasAudio = info.hasAudio,
                        isStill = false,
                        hdr = info.hdr,
                        frameRate = info.frameRate,
                        hasAlpha = info.hasAlpha,
                    )
                    sources.lastIndex
                }
            }
            segments += Segment(
                source = sourceIndex,
                startMs = sourceStartMs,
                endMs = sourceEndMs,
                effects = if (options.clipSound && layer.properties[Props.MUTED] != "true") Effects.NONE else Effects(muted = true),
                clipId = layer.id.value,
            )
            timelineCursor += layer.durationMs
        }
        val videoLengthMs = timelineCursor

        val expectedSceneMs = maxOf(
            videoLengthMs,
            scene.layers.filterNot(ProductionStoryTrack::isMainTrack).maxOfOrNull { it.startMs + it.durationMs } ?: 0L,
        )
        if (expectedSceneMs != scene.durationMs) return issue(
            "scene_duration_mismatch", "scenes[${scene.id.value}].durationMs",
            "The layers end at $expectedSceneMs ms, but the scene declares ${scene.durationMs} ms."
        )

        // Voice-over and music.
        val audioProjection = ProductionAudioTimeline.project(scene, request.project.assets)
        if (!audioProjection.isValid) {
            val first = audioProjection.issues.first()
            return issue(first.code, "scenes[${scene.id.value}].layers[${first.layerId}]", first.message)
        }
        val layersById = scene.layers.associateBy { it.id.value }
        val sounds = mutableListOf<NamedSource>()
        val placedSounds = mutableListOf<PlacedSound>()
        for (clip in audioProjection.clips) {
            // A sound that starts after the picture ends would never be heard.
            if (clip.span.startMs >= videoLengthMs) continue
            val asset = request.project.assets.first { it.id.value == clip.assetId }
            if (asset.uri.isBlank()) return issue("empty_audio_uri", "assets[${asset.id.value}].uri", "The audio asset URI is empty.")
            val info = try { mediaProbe.describe(asset.uri) } catch (_: Exception) { null }
                ?: return issue("audio_source_unreadable", "assets[${asset.id.value}].uri", "Android could not read or probe this audio URI.")
            if (!info.hasAudio) return issue("invalid_audio_source", "assets[${asset.id.value}]", "The selected asset has no readable audio stream.")
            val availableAudioDuration = minOf(
                asset.durationMs ?: Long.MAX_VALUE,
                info.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE,
            )
            if (clip.span.trimEndMs > availableAudioDuration) return issue(
                "audio_range_exceeds_source", "scenes[${scene.id.value}].layers[${clip.layerId}]",
                "Audio trim range exceeds the probed source duration."
            )
            val layer = layersById[clip.layerId]
            sounds += NamedSource(asset.uri, asset.displayName.ifBlank { "audio-${sounds.size + 1}.mp3" })
            placedSounds += PlacedSound(
                startMs = clip.span.startMs,
                trimStartMs = clip.span.trimStartMs,
                trimEndMs = clip.span.trimEndMs,
                volume = layer?.let(Props::volumeOf) ?: 1f,
                fadeInSeconds = (layer?.properties?.get(Props.FADE_IN_MS)?.toLongOrNull() ?: 0L).coerceIn(0L, 10_000L) / 1000f,
                fadeOutSeconds = (layer?.properties?.get(Props.FADE_OUT_MS)?.toLongOrNull() ?: 0L).coerceIn(0L, 10_000L) / 1000f,
                speed = clip.span.rate,
                repeats = clip.span.loops,
            )
        }

        // Output frame.
        if (request.output.width <= 0 || request.output.height <= 0) return issue(
            "invalid_output_dimensions", "output.width/height", "Output dimensions must be positive."
        )
        val firstInfo = sourceInfo[segments.first().source]
        val resolution = when (request.output.height) {
            240 -> Resolution.P240
            480 -> Resolution.P480
            720 -> Resolution.P720
            1080 -> Resolution.P1080
            1920 -> Resolution.P1920
            firstInfo.height -> Resolution.ORIGINAL
            else -> return issue(
                "unsupported_output_height", "output.height",
                "Supported output heights are 240, 480, 720, 1080, 1920, or the first clip's height."
            )
        }
        val frameRate = when {
            request.output.frameRateDenominator <= 0 -> null
            request.output.frameRateNumerator.toDouble() / request.output.frameRateDenominator == 10.0 -> Framerate.FPS10
            request.output.frameRateNumerator.toDouble() / request.output.frameRateDenominator == 15.0 -> Framerate.FPS15
            request.output.frameRateNumerator.toDouble() / request.output.frameRateDenominator == 24.0 -> Framerate.FPS24
            request.output.frameRateNumerator.toDouble() / request.output.frameRateDenominator == 30.0 -> Framerate.FPS30
            else -> null
        } ?: return issue(
            "unsupported_frame_rate", "output.frameRate",
            "The FFmpeg engine supports 10, 15, 24, or 30 fps."
        )
        val ratio = when {
            request.output.width == request.output.height -> CanvasRatio.SQUARE
            request.output.width.toLong() * 9 == request.output.height.toLong() * 16 -> CanvasRatio.LANDSCAPE_16_9
            request.output.width.toLong() * 16 == request.output.height.toLong() * 9 -> CanvasRatio.PORTRAIT_9_16
            request.output.width.toLong() * 3 == request.output.height.toLong() * 4 -> CanvasRatio.LANDSCAPE_4_3
            request.output.width == firstInfo.width && request.output.height == firstInfo.height -> CanvasRatio.FIT
            else -> return issue(
                "unsupported_output_ratio", "output.width/height",
                "The requested aspect ratio is not supported (use 9:16, 16:9, 1:1 or 4:3)."
            )
        }
        if (request.output.container.lowercase() !in setOf("mp4", "video/mp4")) return issue(
            "unsupported_container", "output.container", "The FFmpeg engine exports MP4 only."
        )
        if (request.output.videoCodec?.lowercase()?.let { it != "h264" } == true) return issue(
            "unsupported_video_codec", "output.videoCodec", "The FFmpeg engine supports H.264 video only."
        )
        if (request.output.audioCodec?.lowercase()?.let { it != "aac" } == true) return issue(
            "unsupported_audio_codec", "output.audioCodec", "The FFmpeg engine supports AAC audio only."
        )

        // Titles and captions, on the output clock and cut where the picture ends.
        val fonts = brandFonts()
        val captionWidthChars = captionCharsPerLine(request.output.width, request.output.height)
        val textOverlays = mutableListOf<TextOverlay>()
        val placedWords = mutableListOf<SpokenWord>()
        var subtitleStyle: SubtitleStyle? = null
        val textLayers = scene.layers.filter { it.kind == LayerKind.TEXT }.sortedWith(compareBy({ it.startMs }, { it.zIndex }))
        textLayers.filter { it.properties[FikradoAssembler.ROLE] == FikradoAssembler.ROLE_CAPTIONS }.forEach { layer ->
            // Word-by-word captions: each word on the output clock, the one being said in ember.
            val words = FikradoAssembler.decodeWords(layer.properties[FikradoAssembler.WORDS])
                .filter { it.startMs < videoLengthMs }
                .map { it.copy(endMs = minOf(it.endMs, videoLengthMs)) }
            if (words.isEmpty()) return@forEach
            placedWords += words
            subtitleStyle = SubtitleStyle(
                size = layer.properties[FikradoAssembler.CAPTION_SIZE]?.toFloatOrNull()?.coerceIn(SubtitleStyle.MIN_SIZE, SubtitleStyle.MAX_SIZE)
                    ?: SubtitleStyle.DEFAULT_SIZE,
                y = 0.78f,
                textColor = FikradoBrand.CREAM,
                highlightColor = FikradoBrand.EMBER,
                look = SubtitleLook.SHADOW,
                bold = true,
                uppercase = layer.properties[FikradoAssembler.CAPTION_UPPERCASE] == "true",
                highlight = WordHighlight.WORD,
                maxLines = 2,
                fontFile = fonts?.bold,
                dropShadow = true,
            )
        }
        textLayers.filterNot { it.properties[FikradoAssembler.ROLE] == FikradoAssembler.ROLE_CAPTIONS }.forEach { layer ->
            val path = "scenes[${scene.id.value}].layers[${layer.id.value}]"
            val text = layer.properties[Props.TEXT]?.trim().orEmpty()
            if (text.isEmpty()) return issue("empty_text_layer", "$path.properties.${Props.TEXT}", "A text layer has no text.")
            if (layer.startMs >= videoLengthMs) return@forEach
            val endMs = minOf(layer.startMs + layer.durationMs, videoLengthMs)
            val isSource = layer.properties[FikradoAssembler.ROLE] == FikradoAssembler.ROLE_SOURCE
            val size = if (isSource) SOURCE_SIZE else textSizeOf(layer)
            textOverlays += TextOverlay(
                id = layer.id.value,
                text = wrap(text, (captionWidthChars * SIZE_MEDIUM / size).toInt().coerceAtLeast(8)),
                x = 0.5f,
                y = if (isSource) 0.965f else when (layer.properties[Props.TEXT_POSITION]) {
                    Props.POSITION_TOP -> 0.1f
                    Props.POSITION_CENTER -> 0.5f
                    else -> 0.88f
                },
                size = size,
                color = layer.properties[Props.TEXT_COLOR]?.toLongOrNull(16) ?: 0xFFFFFFFF,
                isBold = true,
                clipId = null,
                startMs = layer.startMs,
                endMs = endMs,
                fadeInSeconds = 0.25f,
                fadeOutSeconds = 0.25f,
                fontFile = if (isSource) fonts?.medium else fonts?.bold,
                look = if (layer.properties[Props.TEXT_BOX] == "false") {
                    TextLook(outline = TextLook.DEFAULT_OUTLINE, shadow = TextLook.DEFAULT_SHADOW)
                } else {
                    TextLook(box = true, boxColor = 0xA6000000, boxPadding = 0.35f)
                },
                layer = layer.zIndex,
            )
        }

        // Filling the frame: every clip is cut to the frame's shape around its middle before
        // the clips are joined, so that a wide clip in a tall video (or the reverse) covers
        // the frame instead of showing bars.
        val framedSegments = if (options.fillFrame && ratio != CanvasRatio.FIT) {
            segments.map { segment ->
                val source = sourceInfo[segment.source]
                val crop = coverCrop(source.width, source.height, request.output.width, request.output.height)
                if (crop == null) segment else segment.copy(effects = segment.effects.copy(crop = crop))
            }
        } else {
            segments
        }

        val fadeOutSeconds = if (options.fades) minOf(FADE_OUT_S, videoLengthMs / 4000f) else 0f
        val fadeInSeconds = if (options.fades) minOf(FADE_IN_S, videoLengthMs / 4000f) else 0f
        val conversion = ConversionRequest(
            format = OutputFormat.MP4,
            inputFileName = request.project.name.ifBlank { sources.first().name },
            sources = sourceInfo,
            segments = framedSegments,
            encoding = EncodingSettings(
                resolution = resolution,
                framerate = frameRate,
                quality = options.quality,
                hardwareEncoder = hardwareEncoder(),
                cpuSpeed = cpuSpeed(),
            ),
            effects = Effects(fadeInSeconds = fadeInSeconds, fadeOutSeconds = fadeOutSeconds),
            canvas = ratio,
            canvasFit = if (options.fillFrame) CanvasFit.FILL else CanvasFit.FIT,
            normalizeAudio = options.levelSound,
            sounds = placedSounds,
            textOverlays = textOverlays,
            subtitleStyle = subtitleStyle,
            placedWords = placedWords.sortedBy { it.startMs },
        )
        return FfmpegJobPreparation(job = ConversionJob(
            request = conversion,
            sources = MediaSources(inputs = sources, sounds = sounds),
            mode = CommandMode.Generated,
        ))
    }

    private fun stillMotionOf(layer: ProductionLayer, stillIndex: Int): StillMotion? {
        // Without a choice, stills alternate between a slow zoom in and out ("Ken Burns").
        val chosen = layer.properties[Props.MOTION]
            ?: if (stillIndex % 2 == 0) Props.MOTION_ZOOM_IN else Props.MOTION_ZOOM_OUT
        val kind = when (chosen) {
            Props.MOTION_ZOOM_IN -> MotionKind.ZOOM_IN
            Props.MOTION_ZOOM_OUT -> MotionKind.ZOOM_OUT
            Props.MOTION_PAN_LEFT -> MotionKind.PAN_LEFT
            Props.MOTION_PAN_RIGHT -> MotionKind.PAN_RIGHT
            else -> return null
        }
        return StillMotion(kind, STILL_MOTION_AMOUNT)
    }

    private fun textSizeOf(layer: ProductionLayer): Float = when (layer.properties[Props.TEXT_SIZE]) {
        Props.SIZE_SMALL -> SIZE_SMALL
        Props.SIZE_LARGE -> SIZE_LARGE
        else -> SIZE_MEDIUM
    }

    internal companion object {
        const val SIZE_SMALL = 0.035f
        const val SIZE_MEDIUM = 0.05f
        const val SIZE_LARGE = 0.075f
        /** The sources line: small, at the very bottom. */
        const val SOURCE_SIZE = 0.022f
        const val FADE_IN_S = 0.6f
        const val FADE_OUT_S = 0.8f
        const val STILL_MOTION_AMOUNT = 1.15f

        /**
         * The middle part of a [width] x [height] picture that has the shape of the
         * [frameWidth] x [frameHeight] frame, as fractions; null when it has that shape already.
         */
        fun coverCrop(width: Int, height: Int, frameWidth: Int, frameHeight: Int): CropRect? {
            if (width <= 0 || height <= 0 || frameWidth <= 0 || frameHeight <= 0) return null
            val source = width.toDouble() / height
            val frame = frameWidth.toDouble() / frameHeight
            if (kotlin.math.abs(source / frame - 1.0) < 0.01) return null
            return if (source > frame) {
                val w = (frame / source).toFloat()
                CropRect(left = (1f - w) / 2f, top = 0f, width = w, height = 1f)
            } else {
                val h = (source / frame).toFloat()
                CropRect(left = 0f, top = (1f - h) / 2f, width = 1f, height = h)
            }
        }

        /** About how many letters of a medium caption fit across the frame, with margins. */
        fun captionCharsPerLine(width: Int, height: Int): Int {
            val letterWidth = 0.55 * SIZE_MEDIUM * height
            return (0.88 * width / letterWidth).toInt().coerceAtLeast(8)
        }

        /** Breaks [text] into lines of at most [maxChars] letters, at spaces where it can. */
        fun wrap(text: String, maxChars: Int): String = text.lines().joinToString("\n") { paragraph ->
            val lines = mutableListOf<String>()
            var line = StringBuilder()
            paragraph.split(' ').filter { it.isNotEmpty() }.forEach { word ->
                var rest = word
                while (rest.length > maxChars) {
                    if (line.isNotEmpty()) { lines += line.toString(); line = StringBuilder() }
                    lines += rest.take(maxChars)
                    rest = rest.drop(maxChars)
                }
                if (line.isEmpty()) line.append(rest)
                else if (line.length + 1 + rest.length <= maxChars) line.append(' ').append(rest)
                else { lines += line.toString(); line = StringBuilder(rest) }
            }
            if (line.isNotEmpty()) lines += line.toString()
            lines.joinToString("\n")
        }
    }
}
