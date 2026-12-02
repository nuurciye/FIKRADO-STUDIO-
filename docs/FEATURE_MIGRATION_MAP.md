# Feature Migration Map

Every working feature of the inherited editor (source: `docs/FEATURES.md` and the code) and of the
FIKRADO production layer, with its new home in FIKRADO Studio.

**Status legend:** `kept` = works today, only renamed/re-homed in the UI later · `in place` = already part of
FIKRADO Studio · `planned (B/C/D)` = moves in that phase · `new` = built for FIKRADO.
No feature is removed. "Tests" lists what must stay green or be added.

## Video Editor

| Original feature | Existing implementation | New FIKRADO module | Status | Dependencies | Tests required |
|---|---|---|---|---|---|
| Timeline of clips: split, trim, reorder, duplicate, freeze frame | `EditorTimeline.kt`, `core.timeline.Timeline`, `ConversionViewModel` | Studio › Video Editor · Engine › Timeline | kept → planned C | ConversionSettings | `TimelineTest` (core), editor UI smoke |
| Pictures as clips + Ken Burns | `AndroidStillMaker`, `CommandBuilder.stillMotion` | Video Editor · Animation Engine | kept; also used by Scene Studio | StillMaker | `CommandBuilderTest`, factory tests |
| Speed, speed curves, reverse | `core.model.SpeedCurve`, `ReverseSoundWindow`, `FfmpegSoundReverser` | Video Editor · Video/Audio Processing | kept | — | speed curve tests (core) |
| Transitions (101) | `core.transition`, `TransitionPanels.kt`, `effects/TransitionEffects.kt` | Effects Studio › Transitions · Transition Engine | kept → planned C | effect assets | transition graph tests |
| Keyframes + easing | `core.model.Keyframes`, `Keyframing.kt` | Motion Graphics · Animation Engine | kept → planned C | — | keyframe tests |
| Texts and overlays (pictures/videos) on rows | `EditorPanels.kt`, `OverlayStylePanels.kt`, `CommandBuilder` overlay graph | Motion Graphics / Typography · Compositing | kept → planned C | fonts | overlay command tests |
| Shapes, blend modes, layers list | `ShapeLayers.kt`, `BlendPanels.kt`, `LayerPanels.kt`, `ShapeRenderer` | Motion Graphics · Compositing | kept → planned C | — | shape render tests |
| Effects lane (sparks, snow, math…) | `effects/EffectLibrary.kt`, `assets/effects` | Effects Studio · Effects Engine | kept → planned C | asset videos | effect overlay tests |
| Chroma/colour key | `KeyPanels.kt`, `core.model.ColorKey`, `KeyFilters` | Effects Studio · Compositing | kept | — | key filter tests |
| Details: denoise, sharpness, blur, vignette, grain | `DenoisePanels.kt`, `VideoDetailsPanels.kt`, `VideoFilters` | Effects Studio · Video Processing | kept | — | filter tests |
| Stabilise (vid.stab) | `StabilizePanels.kt`, two-pass in `ConversionEngine` | Effects Studio · Video Processing | kept | — | stabilisation command tests |
| HDR tone map, HDR look | `HdrVideoPanels.kt`, `core.hdr` | Effects Studio · Video Processing | kept | — | HDR tests |
| Burned-in subtitles, undo/redo | `SubtitlePanels.kt`, `StyledSubtitles.kt`, `core.subtitles` | Typography · Subtitle Engine | kept | fonts | ASS tests |
| Editors in a stack | `EditorStackUi.kt`, `core.stack`, `FfmpegNestedRenderer` | Studio (workspace switching) | kept → planned C | — | nested render tests |
| Canvas, fit, framing, crop | `CanvasPanels.kt`, `CanvasFitPanels.kt`, `FramingPanel.kt`, `CropOverlay.kt` | Video Editor | kept | — | canvas tests |

## Audio Studio

| Original feature | Existing implementation | New FIKRADO module | Status | Dependencies | Tests required |
|---|---|---|---|---|---|
| Sounds on rows with waveform, volume, speed, pitch, fades, EQ, repeat | `AudioPanels.kt`, `AudioSpectrum.kt`, `core.timeline.SoundSpan` | Audio Studio · Audio Processing | kept → planned C | — | audio filter tests |
| Audio editor: 10-band EQ, dynamics, echo/reverb, modulation, bit crush, stereo | `AudioPanels.kt`, `AudioEffectsProcessor`, `AudioFilters` | Audio Studio | kept → planned C | — | audio effect tests |
| Loudness levelling, silence trim, split | `FfmpegLoudnessMeter`, `AudioFilters` | Audio Studio · Audio Processing | kept | — | loudness tests |
| Sound denoise with A/B listening | `AudioDenoisePanels.kt`, `FfmpegAudioDenoiseSampler` | Audio Studio | kept | — | denoise tests |
| Tags, cover art, lyrics | `MetadataPanels.kt`, `LyricsPanels.kt`, `LyricsSync.kt`, `AndroidCoverArtist` | Audio Studio | kept | — | metadata tests |
| Stems (dialogue/music/effects; instruments), quick mix | `voice/`, `StemTracksPanels.kt`, `core.stems` | Audio Studio | kept | Bandit/Spleeter models | stem tests |
| Narration + music under a story, ducking, mute clips under narration | `FikradoPlanner`, `FikradoAssembler`, factory | Audio Studio · Scene Studio | in place | — | `FikradoPlannerTest`, factory tests |

## Typography & Subtitles

| Original feature | Existing implementation | New FIKRADO module | Status | Dependencies | Tests required |
|---|---|---|---|---|---|
| Subtitles from speech (Parakeet, 25 languages) | `speech/`, `SpeechTranscriber` | Typography · Subtitle Engine | kept | model import | speech tests |
| Transcripts (.txt/.srt) | `TranscriptScreen.kt` | Typography | kept → planned B (route) | speech model | transcript tests |
| Translated subtitles (Opus-MT) | `translate/` | Typography | kept | models | translation tests |
| Dubbing (Kokoro, Piper) | `dub/` | Audio Studio | kept | models | dub tests |
| Word-by-word Somali captions from script + pauses | `ScriptAligner`, factory `placedWords` | Typography · Subtitle Engine | in place | Inter font | `FikradoPlannerTest` |
| Brand fonts (Fraunces, Inter) | `assets/fonts/fikrado`, `FikradoBrandKit.fonts()` | Library › Fonts · Typography | in place | OFL licences | factory font test |

## Pictures, SVG, GIF, text art

| Original feature | Existing implementation | New FIKRADO module | Status | Dependencies | Tests required |
|---|---|---|---|---|---|
| Photo editor (crop, perspective, adjustments, filters, texts, stickers, drawing, borders, canvas, layers, shapes) | `ImageEditorScreen.kt`, `ImagePanels.kt`, `core.image` | Studio › Picture workspace (under Motion Graphics/Library) | kept → planned C | — | image tests |
| Every frame in a ZIP | `FramePickerScreen.kt`, `core.archive` | Render Studio (export kind) | kept | — | archive tests |
| Cut-out, lift subject, magic eraser, stickers | `cutout/`, `erase/`, `stickers/` | Effects Studio + Library › Stickers | kept | models | cut-out/erase tests |
| SVG editor | `svgedit/`, `core.vector` | Motion Graphics › Vector | kept → planned B (route) | — | vector tests |
| ASCII/ANSI art | `textart/`, `core.textart` | Motion Graphics › Text art | kept | — | text art tests |
| Ultra HDR JPG | `hdr/`, `AndroidHdrPictureMaker` | Render Studio (picture export) | kept | — | HDR picture tests |
| GIF editor | `GifPanels.kt`, `core.model.GifSettings` | Render Studio (GIF export) + Video Editor | kept | — | GIF tests |

## Command Studio, inspection, rendering, projects

| Original feature | Existing implementation | New FIKRADO module | Status | Dependencies | Tests required |
|---|---|---|---|---|---|
| Command Studio (own commands, suggestions, docs, recipes) | `command/`, `core.command.studio` | Studio › Command Studio (advanced) | kept → planned B (route) | FFmpeg docs | studio tests |
| Media inspection (probe, details) | `AndroidMediaProbe`, `FfmpegInfo`, `VideoDetailsPanels` | Library (file info) · Media Engine | kept | — | probe tests |
| Compressor | `CompressScreen.kt`, `core.model.Compression` | Render Studio › Compress | kept → planned B | — | compression tests |
| AI check (provenance marks) | `AiCheckScreen.kt`, `provenance/`, `marking/` | Library › AI check | kept | models | marking tests |
| Rendering, encoding, HW encoder calibration | `ConversionEngine` (private backend of `DefaultFikradoEngine`), `EncoderArguments`, `HardwareCalibration` | Render Engine · Encoding Engine | **migrated (B)**: every export goes through `FikradoEngine` | FFmpegKitNext | `CommandBuilderTest`, `HardwareEncoderTest` |
| Progress, notification, Live Update, cancel | `ExportService`, `AndroidExportNotifier`, `ProcessingScreen.kt` | Render Studio | **migrated (D)**: editor exports run in the one export queue; the service still keeps them in the foreground | — | `UnifiedRenderQueueTest`; service (manual) |
| Export queue: status, progress, errors, cancel, retry, duplicate refusal | `RenderQueue` (`RenderPlan` + `QueueTask`), `FikradoEngine.convert/render/cancel/retry`, `ExportQueueList` | Render workspace · Studio | **new (D)** | — | `UnifiedRenderQueueTest`, `RenderQueueTest` |
| Production render queue (plan, durable jobs, cancel) | `production.render.*` | Render Engine | in place; same queue as editor exports (D) | — | `RenderQueueTest`, `RenderPlannerTest` |
| Project saving/loading (legacy editor) | `projects/ProjectStore.kt`, `ProjectJson.kt`, `RecentProjects.kt` | Projects | **migrated (D)**: document owned by its canonical `ProductionProject` (`legacySource`, verbatim) via `ProjectDocuments`; `project.json` kept untouched as the original; older reader kept for projects not migrated | — | `LegacyProjectMigrationTest` (real-format fixtures) |
| SVG drawings | `svgedit/SvgDrawingStore.kt` | Projects · Motion Graphics | **migrated (D)**: same as editor projects (`drawing.svg` + name kept as the original) | — | `LegacyProjectMigrationTest` |
| Migration of older projects (journal, verify, retry, rollback, conflicts) | `core.production.migration.*` | Projects (problems + Isku day, Asal) | **new (D)** | — | `LegacyProjectMigrationTest` |
| Project saving/loading (productions) | `JsonFileProductionProjectRepository` behind `ProjectDocuments` | Projects | in place (one owner, D) | — | repository tests |
| Shared file into a recent project | `IntakeProjects.kt` | Projects | kept | — | intake tests |
| Background preview playback | `playback/` | Studio | kept | — | manual |
| Welcome tour | `onboarding/` | Home (first run) | kept; ends on the FIKRADO shell (B) | — | manual |
| Inherited home page (open a file, record, blank canvas, SVG, compress, AI check, recent files) | `HomeScreen.kt` | Studio › Files & tools | **migrated (B)**: no longer a destination of its own | — | manual |
| Settings (theme, editor, exports, smart features, marks) | `settings/` | Settings | kept; Brand Kit added | — | settings tests |

## FIKRADO production (new)

| Feature | Implementation | Module | Status | Tests |
|---|---|---|---|---|
| Brief → plan → approve → video | `FikradoStudioScreen`, `FikradoPlanner`, `FikradoAssembler` | Home · Scene Studio | in place | `FikradoPlannerTest` |
| Templates | `FikradoTemplate` | Templates | in place | planner tests |
| Question/number/end cards | `FikradoBrandKit.drawCard` | Motion Graphics | in place | design preview (manual) |
| Online assistant (Claude) | `FikradoAdvice`, `FikradoMediaTools.advise` | Home | in place (off by default) | advice parse tests |
| Story editor (multi-track, export) | `ProductionSceneEditorScreen`, `ProductionStoryTrack` | Studio › Scene (over `WorkspaceSession`) | **migrated (C)** | `ProductionStoryTrackTest`, `WorkspaceSessionTest` |
| Shared open project, autosave, safe switching | `core.fikrado.workspace.*`, `StudioWorkspaceHost` | Studio (all workspaces) | **new (C)** | `WorkspaceSessionTest`, `WorkspaceAutosaveTest` |
| Production Video/Effects/Motion/Audio/Typography/Render workspaces | `fikrado/StudioWorkspaces.kt` | Studio | **new (C)** | `WorkspaceSessionTest` (shared state) |

## Verification (Phase E)

| What | How | Evidence |
|---|---|---|
| Seven workspaces over one project | `StudioWorkspacesVerificationTest` | CI core tests |
| Migration on a device, originals unchanged, projects open | `scripts/device-smoke.sh` | CI "Android emulator smoke test", artifact `fikrado-device-smoke` |
| Navigation, rotation, background | same | same |
| One export queue with real FFmpeg, process death | same + debug-only `DeviceSmokeReceiver` | same |
| Real phone | `docs/ANDROID_TEST_CHECKLIST.md` | Galaxy S24 Ultra: navigation, import, editing, export, background, persistence reported OK by the owner |

## Render reliability (Phase F)

| Feature | Where | Status |
|---|---|---|
| Foreground service for the whole export queue (renders too) | `AndroidExportNotifier.attachQueue`, `ExportService` | **done**, emulator-tested |
| Cancel from the notification | `ExportService` → queue `cancel` | **done**, emulator-tested |
| INTERRUPTED status, retry from the beginning | `RenderQueue` | **done**, JVM + emulator |
| Half-written outputs removed at restart | `InFlightOutputs` / `ConversionEngine` | **done**, JVM + emulator |
| Concurrent staging sessions kept | `CacheSourceStager` | **done** |
| Renders survive swiping the app away | `ExportService.onTaskRemoved` | done; to verify on the S24 Ultra |
| Real device | `docs/S24_ULTRA_RENDER_CHECKLIST.md` | **open** |

## Not migrated

Nothing is dropped. Two upstream-only items change meaning, not function: the "no internet permission" promise
(now true except for the opt-in assistant) and the upstream update links (now the FIKRADO repository).
