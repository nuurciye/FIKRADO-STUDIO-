package com.cuscus.ffmpeggui.di

import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

import android.content.Context
import com.cuscus.ffmpeggui.conversion.ConversionMessages
import com.cuscus.ffmpeggui.export.AndroidExportNotifier
import com.cuscus.ffmpeggui.work.WorkNotifier
import com.cuscus.ffmpeggui.work.WorkReports
import com.cuscus.ffmpeggui.export.ExportNotifier
import com.cuscus.ffmpeggui.export.ExportedFiles
import com.cuscus.ffmpeggui.export.PublicCopies
import com.cuscus.ffmpeggui.projects.ProjectStore
import com.cuscus.ffmpeggui.settings.SettingsRepository
import com.cuscus.ffmpeggui.core.command.CommandBuilder
import com.cuscus.ffmpeggui.core.command.ManualCommandResolver
import com.cuscus.ffmpeggui.core.engine.ConversionEngine
import com.cuscus.ffmpeggui.core.engine.CoverArtist
import com.cuscus.ffmpeggui.core.engine.DrawingRenderer
import com.cuscus.ffmpeggui.core.engine.FfmpegExecutor
import com.cuscus.ffmpeggui.core.engine.LoudnessMeter
import com.cuscus.ffmpeggui.core.engine.MediaProbe
import com.cuscus.ffmpeggui.core.engine.MetadataReader
import com.cuscus.ffmpeggui.core.engine.TextSourceReader
import com.cuscus.ffmpeggui.core.engine.ProgressParser
import com.cuscus.ffmpeggui.core.engine.ScratchStorage
import com.cuscus.ffmpeggui.core.engine.StillMaker
import com.cuscus.ffmpeggui.core.output.OutputPlanner
import com.cuscus.ffmpeggui.media.AndroidCoverArtist
import com.cuscus.ffmpeggui.media.AndroidDrawingRenderer
import com.cuscus.ffmpeggui.media.AndroidImageRecoder
import com.cuscus.ffmpeggui.media.AndroidMediaProbe
import com.cuscus.ffmpeggui.media.AndroidMetadataReader
import com.cuscus.ffmpeggui.media.AndroidPictureTagger
import com.cuscus.ffmpeggui.media.AndroidStillMaker
import com.cuscus.ffmpeggui.media.StillGainMaps
import com.cuscus.ffmpeggui.hdr.AndroidHdrPictureMaker
import com.cuscus.ffmpeggui.media.AppOutputDirectory
import com.cuscus.ffmpeggui.media.CacheJanitor
import com.cuscus.ffmpeggui.media.CacheSourceStager
import com.cuscus.ffmpeggui.media.ContentTextReader
import com.cuscus.ffmpeggui.media.FfmpegKitExecutor
import com.cuscus.ffmpeggui.media.FfmpegLoudnessMeter
import com.cuscus.ffmpeggui.media.HardwareCalibration
import com.cuscus.ffmpeggui.media.SystemFontProvider
import com.cuscus.ffmpeggui.speech.SmartFeatures
import com.cuscus.ffmpeggui.subtitles.SubtitleFonts
import com.cuscus.ffmpeggui.core.command.FontProvider
import com.cuscus.ffmpeggui.production.AndroidFfmpegProductionJobFactory
import com.cuscus.ffmpeggui.core.production.persistence.JsonFileProductionProjectRepository
import com.cuscus.ffmpeggui.core.production.persistence.ProductionProjectRepository

/**
 * Hand-written dependency graph.
 *
 * This is the one place where interfaces from :core are bound to their Android
 * implementations from :media. Nothing else in the app constructs these
 * objects, and nothing is a global singleton: the container is owned by the
 * Application and passed down explicitly (see ConversionViewModel.Factory).
 */
class AppContainer(
    context: Context,
    /** Whether some screen of the app is visible now. */
    private val isAppVisible: () -> Boolean = { false },
) {

    private val appContext = context.applicationContext

    private val ffmpegExecutor: FfmpegExecutor by lazy { FfmpegKitExecutor() }

    val mediaProbe: MediaProbe by lazy { AndroidMediaProbe(appContext) }

    /** The tags of the opened file. */
    val metadataReader: MetadataReader by lazy { AndroidMetadataReader(appContext) }

    val textReader: TextSourceReader by lazy { ContentTextReader(appContext) }

    /** The command studio's knowledge of FFmpeg, history, favourites and added files. */
    val commandStudio: com.cuscus.ffmpeggui.command.CommandStudioStore by lazy {
        com.cuscus.ffmpeggui.command.CommandStudioStore(appContext, ffmpegExecutor)
    }

    val loudnessMeter: LoudnessMeter by lazy { FfmpegLoudnessMeter(appContext, ffmpegExecutor) }

    /** The video editor's denoise comparison, drawn by FFmpeg with the export's own filter. */
    /** The About page's hidden game: Conway's Life, played by FFmpeg's own life source. */
    val ffmpegLife: com.cuscus.ffmpeggui.media.FfmpegLife by lazy { com.cuscus.ffmpeggui.media.FfmpegLife(appContext, ffmpegExecutor) }

    val denoiseSampler: com.cuscus.ffmpeggui.core.engine.DenoiseSampler by lazy {
        com.cuscus.ffmpeggui.media.FfmpegDenoiseSampler(appContext, ffmpegExecutor)
    }

    /** The sound's denoise heard before and after, written by FFmpeg with the export's own filter. */
    val audioDenoiseSampler: com.cuscus.ffmpeggui.core.engine.AudioDenoiseSampler by lazy {
        com.cuscus.ffmpeggui.media.FfmpegAudioDenoiseSampler(appContext, ffmpegExecutor)
    }

    /** The sound of clips played backwards in the preview, reversed by FFmpeg. */
    val soundReverser: com.cuscus.ffmpeggui.core.engine.SoundReverser by lazy {
        com.cuscus.ffmpeggui.media.FfmpegSoundReverser(appContext, ffmpegExecutor)
    }

    /** The stems of one file laid as tracks, mixed by FFmpeg for the preview (see StemPremix). */
    val stemPremixer: com.cuscus.ffmpeggui.core.engine.StemPremixer by lazy {
        com.cuscus.ffmpeggui.media.FfmpegStemPremixer(appContext, ffmpegExecutor)
    }

    val conversionMessages: ConversionMessages by lazy { ConversionMessages(appContext.resources) }

    private val cacheJanitor: CacheJanitor by lazy { CacheJanitor(appContext) }

    /** Camera recordings, stills and cache clean-up. */
    val scratchStorage: ScratchStorage get() = cacheJanitor

    /** The gain maps of Ultra HDR photos, kept beside their stills (a photo's own HDR look). */
    val stillGainMaps: StillGainMaps by lazy { StillGainMaps(appContext) }

    /** Pictures added as clips and freeze frames. */
    val stillMaker: StillMaker by lazy { AndroidStillMaker(appContext, cacheJanitor, stillGainMaps) }
    /** Pictures started from nothing, and the user's own starting points for them. */
    val blankMaker: com.cuscus.ffmpeggui.core.engine.BlankMaker by lazy { com.cuscus.ffmpeggui.media.AndroidBlankMaker(cacheJanitor) }
    val blankPresets: com.cuscus.ffmpeggui.blank.BlankPresetStore by lazy { com.cuscus.ffmpeggui.blank.BlankPresetStore(appContext) }

    /** The user's settings (DataStore). */
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }

    /** The test that finds how the phone's video chip makes correct videos with FFmpeg (run from the settings). */
    val hardwareCalibration: HardwareCalibration by lazy { HardwareCalibration(appContext, ffmpegExecutor) }

    /** The recent projects, kept only in the app's private storage (when the settings allow). */
    val projectStore: ProjectStore by lazy { ProjectStore(appContext, { settingsRepository.current }, projectDocuments) }

    /** The exports kept in the app's storage: their size, and removing them. */
    val exportedFiles: ExportedFiles by lazy { ExportedFiles { AppOutputDirectory(appContext).outputDirectory() } }

    /** Where exports are written. */
    val outputDirectory: () -> String = { AppOutputDirectory(appContext).outputDirectory() }

    /** Copies of finished exports in the phone's shared folders; the folder, or null. */
    val publicCopies: (String) -> String? = { path -> PublicCopies.save(appContext, java.io.File(path)) }

    /** The export's progress outside the app: a Live Update on Android 16 (when the settings allow), a progress notification before. */
    val exportNotifier: ExportNotifier by lazy {
        AndroidExportNotifier(appContext, isAppVisible) { settingsRepository.current.liveUpdates }
    }

    /** Cover pictures of audio files: chosen by the user, or found in the opened file. */
    val coverArtist: CoverArtist by lazy { AndroidCoverArtist(appContext, cacheJanitor) }

    /** The pictures of shape layers, drawn with the stills (see ShapeRenderer). */
    val shapeRenderer: com.cuscus.ffmpeggui.ShapeRenderer by lazy { com.cuscus.ffmpeggui.ShapeRenderer(cacheJanitor) }

    /** The drawing of a picture, laid over it at export. */
    val drawingRenderer: DrawingRenderer by lazy { AndroidDrawingRenderer(cacheJanitor) }

    /** The fonts captions and subtitles are drawn with, in the export and in the preview. */
    private val fontProvider: FontProvider by lazy { SystemFontProvider() }

    /** The subtitles' fonts as the preview draws them (the same files the export uses). */
    val subtitleFonts: SubtitleFonts by lazy { SubtitleFonts(fontProvider) }

    /**
     * Long work other than exports (subtitles being made, a subject cut out, a model
     * imported) outside the app: Live Updates like the exports', and a foreground service.
     */
    val workNotifier: WorkNotifier by lazy {
        WorkNotifier(appContext, isAppVisible) { settingsRepository.current.liveUpdates }
    }

    /** The editors' long work in words, for [workNotifier]. */
    val workReports: WorkReports by lazy { WorkReports(appContext, workNotifier) }

    /** The app's own gallery of stickers (subjects cut out or lifted, saved to be used again). */
    val stickerLibrary: com.cuscus.ffmpeggui.stickers.StickerLibrary by lazy {
        com.cuscus.ffmpeggui.stickers.StickerLibrary(appContext) { settingsRepository.current.stickerCopies }
    }

    /** The AI marks of the pictures opened in the app (what is exported from them says so too). */
    val aiMarks: com.cuscus.ffmpeggui.provenance.AiMarksLookup by lazy { com.cuscus.ffmpeggui.provenance.AiMarksLookup(appContext) }

    /** The speech model and what runs it: subtitles made from what is said (the settings' smart features). */
    val smartFeatures: SmartFeatures by lazy { SmartFeatures(appContext, ffmpegExecutor, workNotifier) }

    val commandBuilder: CommandBuilder by lazy { CommandBuilder(fontProvider) }

    /** The system's monospaced font measured for text art, the same for the editor and the export. */
    val glyphAtlas: com.cuscus.ffmpeggui.core.engine.GlyphAtlasSource by lazy { com.cuscus.ffmpeggui.media.AndroidGlyphAtlas() }

    /** The conversion backend behind FIKRADO Engine; nothing outside the engine uses it. */
    private val conversionEngine: ConversionEngine by lazy { engineInto(AppOutputDirectory(appContext)) }

    /** The one way media is rendered: FIKRADO Engine's backend runner, shared by every render. */
    private val engineBackend = com.cuscus.ffmpeggui.core.production.render.FfmpegProductionRunner { job, onEvent ->
        conversionEngine.run(job, onEvent)
    }

    /**
     * The one owner of every project document (Phase D): productions, editor projects
     * and drawings are all canonical ProductionProjects in [productionProjectRepository].
     * The editor (ProjectStore) and the drawing editor (SvgDrawingStore) read and save
     * their documents through it; the Studio workspaces save through it too. Older
     * documents are migrated by it at start (see LegacyProjectMigrator): originals are
     * only read, every step is journalled and verified, failures stay readable and
     * can be retried, a migration can be rolled back.
     */
    val projectDocuments: com.cuscus.ffmpeggui.core.production.migration.ProjectDocuments by lazy {
        val migrationDir = java.io.File(appContext.filesDir, "fikrado-migration")
        com.cuscus.ffmpeggui.core.production.migration.ProjectDocuments(
            repository = productionProjectRepository,
            originals = com.cuscus.ffmpeggui.core.production.migration.FileLegacyOriginals(appContext.filesDir),
            journal = com.cuscus.ffmpeggui.core.production.migration.JsonFileMigrationJournal(java.io.File(migrationDir, "journal.json")),
            recovery = com.cuscus.ffmpeggui.core.production.migration.DirectoryRecoveryArea(java.io.File(migrationDir, "recovery")),
        )
    }

    /**
     * The canonical project store's files. Written only through [projectDocuments].
     * The core repository owns JSON validation and atomic persistence; Android supplies
     * only the app-private storage location.
     */
    val productionProjectRepository: ProductionProjectRepository by lazy {
        JsonFileProductionProjectRepository(java.io.File(appContext.filesDir, "production-projects"))
    }

    /**
     * Durable state for the newer production render queue. Kept separate from
     * the legacy editor's ProjectStore and export history.
     */
    val productionRenderJobStore: com.cuscus.ffmpeggui.core.production.render.RenderJobStore by lazy {
        com.cuscus.ffmpeggui.core.production.render.JsonFileRenderJobStore(
            java.io.File(appContext.filesDir, "production-render-jobs")
        )
    }

    /**
     * Registers the real app-owned FFmpeg conversion engine behind the
     * production engine contract. The caller supplies the platform mapper
     * because translating durable production assets into editor conversion
     * requests must be explicit and lossless.
     */
    fun productionEngineRegistry(
        jobFactory: com.cuscus.ffmpeggui.core.production.render.FfmpegProductionJobFactory =
            AndroidFfmpegProductionJobFactory(
                mediaProbe = mediaProbe,
                stillMaker = stillMaker,
                hardwareEncoder = {
                    if (settingsRepository.current.hardwareVideo) hardwareCalibration.knownEncoder() else null
                },
                cpuSpeed = { settingsRepository.current.cpuSpeed },
                brandFonts = { fikradoBrandKit.fonts() },
            ),
    ): com.cuscus.ffmpeggui.core.production.render.EngineRegistry {
        val adapter = com.cuscus.ffmpeggui.core.production.render.FfmpegProductionAdapter(
            runner = engineBackend,
            jobFactory = jobFactory,
            outputPublisher = com.cuscus.ffmpeggui.production.AndroidContentUriOutputPublisher(appContext.contentResolver),
        )
        return com.cuscus.ffmpeggui.core.production.render.EngineRegistry(listOf(adapter))
    }

    /** Lives as long as the process: the open project's autosave and its memory. */
    private val workspaceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private val workspacePrefs by lazy { appContext.getSharedPreferences("fikrado-workspace", android.content.Context.MODE_PRIVATE) }

    /**
     * The Studio's open project: the one source of truth every workspace reads and
     * edits (see core.fikrado.workspace). It outlives screens, so moving between
     * workspaces or screens never resets it; changes are saved to the production store
     * a moment after they stop, and the open production is reopened after the app
     * was closed by the system.
     */
    val workspaceSession: com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession by lazy {
        com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession().also { session ->
            com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceAutosave(
                session = session,
                save = { project -> projectDocuments.saveProduction(project) },
                onError = { failure -> android.util.Log.w("FikradoWorkspace", "Autosave failed: ${failure.message}") },
            ).start(workspaceScope)
            workspaceScope.launch {
                // The first value is the empty session of a new process: it must not erase what was open.
                session.state.drop(1).collect { active ->
                    val production = active?.takeIf { it.kind == com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.PRODUCTION }
                    workspacePrefs.edit().putString(OPEN_PRODUCTION, production?.id).apply()
                }
            }
        }
    }

    /** Reopens the production that was open when the process ended, if the session is empty. */
    suspend fun restoreOpenProduction() {
        val session = workspaceSession
        if (session.active != null) return
        val id = workspacePrefs.getString(OPEN_PRODUCTION, null) ?: return
        val project = runCatching { projectDocuments.project(id) }.getOrNull() ?: return
        if (session.active == null) session.openProduction(project)
    }

    /** The FIKRADO brand: fonts, the official logo, cards, the assistant's key. */
    val fikradoBrandKit: com.cuscus.ffmpeggui.fikrado.FikradoBrandKit by lazy {
        com.cuscus.ffmpeggui.fikrado.FikradoBrandKit(appContext)
    }

    /** Pauses of a narration and the online assistant, for the FIKRADO studio. */
    val fikradoTools: com.cuscus.ffmpeggui.fikrado.FikradoMediaTools by lazy {
        com.cuscus.ffmpeggui.fikrado.FikradoMediaTools(appContext, ffmpegExecutor)
    }

    /**
     * FIKRADO Engine (see core.fikrado.engine): the one interface through which the app
     * renders — editor exports ([com.cuscus.ffmpeggui.core.fikrado.engine.FikradoEngine.convert])
     * and productions (render queue) alike, over one backend. It lives as long as the process.
     */
    val fikradoEngine: com.cuscus.ffmpeggui.core.fikrado.engine.FikradoEngine by lazy {
        com.cuscus.ffmpeggui.core.fikrado.engine.DefaultFikradoEngine(
            registry = productionEngineRegistry(),
            store = productionRenderJobStore,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            backend = engineBackend,
        )
    }

    /**
     * What editors stacked on one another apply (see core.stack): rendered by
     * an engine of its own into the cache, never among the exports.
     */
    val nestedRenderer: com.cuscus.ffmpeggui.core.stack.NestedRenderer by lazy {
        com.cuscus.ffmpeggui.media.FfmpegNestedRenderer(
            appContext,
            engineInto(com.cuscus.ffmpeggui.media.FfmpegNestedRenderer.workDirectoryOf(appContext)),
            ffmpegExecutor,
            cacheJanitor,
        )
    }

    /**
     * The outputs FFmpeg is writing (Phase F). Made once per process; outputs a previous
     * process left half-written (it died while FFmpeg wrote them) are removed first, before
     * this process writes anything, so an incomplete file never appears as an export.
     */
    private val inFlightOutputs: com.cuscus.ffmpeggui.core.engine.FileInFlightOutputs by lazy {
        com.cuscus.ffmpeggui.core.engine.FileInFlightOutputs(java.io.File(appContext.filesDir, "fikrado-queue/in-flight.txt")) {
            listOfNotNull(appContext.getExternalFilesDir(null), appContext.filesDir, appContext.cacheDir)
        }.also { outputs ->
            runCatching { outputs.purgeAbandoned() }
                .onSuccess { removed -> if (removed.isNotEmpty()) android.util.Log.i("FikradoQueue", "Removed ${removed.size} incomplete output(s) of an interrupted export: $removed") }
                .onFailure { android.util.Log.w("FikradoQueue", "Could not check for incomplete outputs", it) }
        }
    }

    /** The conversion engine writing its results into [outputDirectory]. */
    private fun engineInto(outputDirectory: com.cuscus.ffmpeggui.core.engine.OutputDirectoryProvider): ConversionEngine =
        ConversionEngine(
            commandBuilder = commandBuilder,
            manualResolver = ManualCommandResolver(),
            outputPlanner = OutputPlanner(),
            progressParser = ProgressParser(),
            executor = ffmpegExecutor,
            stager = CacheSourceStager(appContext),
            outputDirectory = outputDirectory,
            imageRecoder = AndroidImageRecoder(),
            pictureTagger = AndroidPictureTagger(),
            fonts = fontProvider,
            hdrMaker = AndroidHdrPictureMaker(stillGainMaps),
            glyphs = glyphAtlas,
            inFlight = inFlightOutputs,
            // A dub's export gets AudioSeal's mark on its whole sound (the models load only then).
            soundSealer = object : com.cuscus.ffmpeggui.core.provenance.SoundSeal.SoundSealer {
                override suspend fun seal(input: java.io.File, output: java.io.File, onProgress: (Float) -> Unit) =
                    com.cuscus.ffmpeggui.marking.SoundSealer(smartFeatures.marker).seal(input, output, onProgress)
            },
        )

    private companion object {
        const val OPEN_PRODUCTION = "openProduction"
    }
    // Last in the class: every property above is initialised before the migration starts.
    init {
        com.cuscus.ffmpeggui.svgedit.SvgDrawingStore.documents = projectDocuments
        // The one export queue keeps the app in the foreground, with its notification, while it works.
        (exportNotifier as? AndroidExportNotifier)?.attachQueue(
            jobs = fikradoEngine.jobs,
            scope = workspaceScope,
            cancel = { id -> workspaceScope.launch { fikradoEngine.cancel(id) } },
            interrupt = { id, reason -> workspaceScope.launch { fikradoEngine.interrupt(id, reason) } },
        )
        // Older project documents become canonical at every start (only what is not migrated yet:
        // the migration is idempotent). Until it is done they open from their originals.
        workspaceScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { projectDocuments.migrate() }
                .onFailure { android.util.Log.w("FikradoMigration", "Migration stopped: ${it.message}", it) }
            projectStore.refresh()
            com.cuscus.ffmpeggui.svgedit.SvgDrawingStore.get(appContext).refresh()
        }
    }
}
