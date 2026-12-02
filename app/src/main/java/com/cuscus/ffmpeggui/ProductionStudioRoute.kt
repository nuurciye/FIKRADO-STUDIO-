package com.cuscus.ffmpeggui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.cuscus.ffmpeggui.core.production.model.AssetId
import com.cuscus.ffmpeggui.core.production.model.AssetKind
import com.cuscus.ffmpeggui.core.production.model.LayerId
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionScene
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.model.ProjectMetadata
import com.cuscus.ffmpeggui.core.production.model.SceneId
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.render.RenderJobId
import com.cuscus.ffmpeggui.core.production.render.RenderJobStatus
import com.cuscus.ffmpeggui.core.production.timeline.ProductionSceneTimeline
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import com.cuscus.ffmpeggui.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The FIKRADO studio: the list of productions, the story editor, media import and export.
 */
@Composable
fun ProductionStudioRoute(
    container: AppContainer,
    links: com.cuscus.ffmpeggui.fikrado.StudioLinks,
    toolsPage: @Composable (goHome: () -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Every project document is owned by one store (Phase D): productions, editor projects, drawings.
    val documents = container.projectDocuments
    val exports = container.fikradoEngine

    var projects by remember { mutableStateOf(emptyList<ProductionProject>()) }
    // The open project lives in the one workspace session (AppContainer), not in this screen.
    val session = container.workspaceSession
    val activeProject by session.state.collectAsState()
    val editingProject: ProductionProject? = activeProject?.production
    var exportJobId by remember { mutableStateOf<String?>(null) }
    var pendingExportOptions by remember { mutableStateOf<ProductionExportOptions?>(null) }
    var pendingExportProject by remember { mutableStateOf<ProductionProject?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    val jobs by exports.jobs.collectAsState()
    val migration by documents.migration.collectAsState()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(com.cuscus.ffmpeggui.fikrado.ShellTab.HOME) }
    var presetTemplate by remember { mutableStateOf<com.cuscus.ffmpeggui.core.production.fikrado.FikradoTemplate?>(null) }
    var brandKitRequest by remember { mutableStateOf(0) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    /** Retries a failed or cancelled job of the one export queue, as a new attempt. */
    suspend fun retryJob(id: RenderJobId) {
        val retried = exports.retry(id)
        if (retried == null) toast("Lama celin karo: dib uga dhoofi tifaftiraha (editor-ka).")
    }

    suspend fun reload() {
        projects = withContext(Dispatchers.IO) { documents.all() }
    }

    suspend fun persist(project: ProductionProject) {
        withContext(Dispatchers.IO) { documents.saveProduction(project) }
    }

    /** Edits go to the session; the autosave writes them to the project store. */
    fun save(updated: ProductionProject) {
        session.update { updated }
    }

    /**
     * Opens [project] in the session. Unsaved changes of the open production are
     * written first; if that fails, nothing is switched and the user is told.
     */
    fun openProduction(project: ProductionProject) {
        scope.launch {
            try {
                session.saveAndThen(save = ::persist) { session.openProduction(project) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast("Mashruuca furan lama keydin karo: ${failure.message}")
            }
        }
    }

    /** Saves and closes the open project, then shows the up-to-date list. */
    fun closeProduction() {
        scope.launch {
            try {
                session.saveAndThen(save = ::persist) { session.close() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast("Mashruuca lama keydin karo: ${failure.message}")
            }
            reload()
        }
    }

    /** Opens an editor project (or drawing) as the session's open project, then its editor. */
    fun openEditor(card: com.cuscus.ffmpeggui.projects.ProjectCard) {
        scope.launch {
            try {
                val kind = if (card.drawing) com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.DRAWING
                else com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.EDITOR
                // The workspaces get the project's canonical data; the editor gets its document from the same place.
                val canonical = withContext(Dispatchers.IO) { runCatching { documents.project(card.id) }.getOrNull() }
                    ?.takeIf { com.cuscus.ffmpeggui.core.fikrado.projects.ProjectCatalog.kindOf(it) == kind }
                session.saveAndThen(save = ::persist) { session.openEditorProject(kind, card.id, card.name, canonical = canonical) }
                links.openEditorProject(card)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast("Mashruuca furan lama keydin karo: ${failure.message}")
            }
        }
    }

    val sessionLinks = remember(links) {
        com.cuscus.ffmpeggui.fikrado.StudioLinks(
            editorProjects = links.editorProjects,
            openEditorProject = { card -> openEditor(card) },
            duplicateEditorProject = links.duplicateEditorProject,
            deleteEditorProject = { card ->
                session.forgetIfOpen(
                    if (card.drawing) com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.DRAWING else com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.EDITOR,
                    card.id,
                )
                links.deleteEditorProject(card)
            },
            openMediaFile = links.openMediaFile,
            newDrawing = links.newDrawing,
            editDrawingFile = links.editDrawingFile,
            compress = links.compress,
            aiCheck = links.aiCheck,
            settings = links.settings,
            smartSettings = links.smartSettings,
            about = links.about,
        )
    }

    fun deleteProduction(project: ProductionProject) {
        scope.launch {
            try {
                session.forgetIfOpen(com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.PRODUCTION, project.id.value)
                withContext(Dispatchers.IO) { documents.delete(project.id.value) }
                reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast(failure.message ?: "Mashruuca lama tirtiri karo")
            }
        }
    }

    fun createBlank() {
        scope.launch {
            val now = System.currentTimeMillis()
            val project = ProductionProject(
                id = ProjectId(UUID.randomUUID().toString()),
                name = "Mashruuc cusub",
                profile = com.cuscus.ffmpeggui.core.production.model.ProductionProfile.CUSTOM,
                settings = ProductionSettings(width = 1080, height = 1920, frameRateNumerator = 30, frameRateDenominator = 1),
                scenes = emptyList(),
                assets = emptyList(),
                metadata = ProjectMetadata(createdAtEpochMs = now, modifiedAtEpochMs = now),
            )
            try {
                withContext(Dispatchers.IO) { documents.saveProduction(project) }
                reload()
                openProduction(project)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast(failure.message ?: "Mashruuca lama keydin karo")
            }
        }
    }

    LaunchedEffect(Unit) {
        reload()
        // After the system closed the app, the production that was open opens again.
        container.restoreOpenProduction()
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (editingProject == null || uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var failed = 0
            for (uri in uris) {
                try {
                    val imported = withContext(Dispatchers.IO) { describeMedia(context, uri) }
                    session.update { current -> withImported(current, imported.first, imported.second) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    failed++
                    toast(failure.message ?: "Could not import a file")
                }
            }
            if (failed > 0 && failed < uris.size) toast("$failed file(s) could not be added")
        }
    }

    // A render runs in the background with its progress in a notification (the export queue's
    // foreground service): notifications are asked for first, as for the editor's exports.
    val notificationsFirst = com.cuscus.ffmpeggui.export.rememberNotificationsFirst()
    val exportTarget = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val options = pendingExportOptions
        pendingExportOptions = null
        val fromHome = pendingExportProject
        val project = fromHome ?: session.active?.production
        pendingExportProject = null
        if (uri == null || options == null || project == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                // What is rendered is what is saved: the open production is written first.
                if (fromHome == null) session.saveAndThen(save = ::persist) { com.cuscus.ffmpeggui.core.fikrado.workspace.SessionResult.Done }
                val latest = if (session.active?.id == project.id.value) session.active?.production ?: project else project
                val result = exports.render(latest, uri.toString(), options)
                val queued = result.queuedJob
                if (result.accepted && queued != null) {
                    // The render may be taken up again after the app was stopped (the queue keeps it):
                    // it can then still write the chosen file only if the permission was kept.
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                    submitError = null
                    exportJobId = queued.jobId.value
                } else {
                    exportJobId = null
                    submitError = result.planning.issues.joinToString("\n") { it.message }
                        .ifBlank { "The video could not be planned." }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                exportJobId = null
                submitError = failure.message ?: "The video could not be started."
            }
        }
    }

    // A destination kept for a render that has ended (done, failed or cancelled) is given back.
    LaunchedEffect(jobs) {
        val ended = jobs.filter { !it.isActive && it.kind == com.cuscus.ffmpeggui.core.production.render.RenderJobKind.PRODUCTION }
            .mapNotNull { it.dedupeKey?.removePrefix("output:") }.toSet()
        val stillUsed = jobs.filter { it.isActive }.mapNotNull { it.dedupeKey?.removePrefix("output:") }.toSet()
        withContext(Dispatchers.IO) {
            context.contentResolver.persistedUriPermissions
                .filter { it.isWritePermission && it.uri.toString() in ended && it.uri.toString() !in stillUsed }
                .forEach { kept ->
                    runCatching {
                        // Only the write access: a read access may belong to the file imported as media since.
                        context.contentResolver.releasePersistableUriPermission(kept.uri, android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                }
        }
    }

    val job = exportJobId?.let { id -> jobs.firstOrNull { it.jobId.value == id } }
    val exportState: ProductionExportUiState? = when {
        submitError != null -> ProductionExportUiState(jobId = "", phase = ProductionExportUiState.Phase.FAILED, message = submitError)
        job == null -> null
        else -> ProductionExportUiState(
            jobId = job.jobId.value,
            phase = when (job.status) {
                RenderJobStatus.QUEUED -> ProductionExportUiState.Phase.QUEUED
                RenderJobStatus.RUNNING -> ProductionExportUiState.Phase.RUNNING
                RenderJobStatus.SUCCEEDED -> ProductionExportUiState.Phase.DONE
                // Interrupted: shown as not done, with its reason (the issue says to retry).
                RenderJobStatus.FAILED, RenderJobStatus.INTERRUPTED -> ProductionExportUiState.Phase.FAILED
                RenderJobStatus.CANCELLED -> ProductionExportUiState.Phase.CANCELLED
            },
            progress = job.progress?.fraction,
            message = job.issues.joinToString("\n") { it.message }.ifBlank { job.progress?.message },
            outputUri = job.outputUri,
        )
    }

    // The screen stays on while a video is being made: a sleeping phone may stop the work.
    val exporting = exportState?.active == true
    DisposableEffect(exporting) {
        val window = (context as? Activity)?.window
        if (exporting) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val open = activeProject
    val active = open?.production
    // Productions are edited in the Studio workspaces; an editor project or drawing in its own editor.
    if (open != null && active != null && open.kind == com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.PRODUCTION) com.cuscus.ffmpeggui.fikrado.StudioWorkspaceHost(
        active = open,
        onSelect = session::select,
        onUpdate = { change -> session.update(change) },
        onAddMedia = { mediaPicker.launch(arrayOf("video/*", "audio/*", "image/*")) },
        onExport = {
            pendingExportOptions = com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession.exportOptionsOf(active)
            pendingExportProject = null
            submitError = null
            notificationsFirst { exportTarget.launch(safeFileName(active.name) + ".mp4") }
        },
        exportState = exportState,
        onCancelExport = { exportJobId?.let { id -> scope.launch { exports.cancel(RenderJobId(id)) } } },
        onOpenVideo = { uri -> openVideo(context, uri) },
        onShareVideo = { uri -> shareVideo(context, uri) },
        onClose = { closeProduction() },
        queue = jobs,
        onCancelJob = { id -> scope.launch { exports.cancel(id) } },
        onRetryJob = { id -> scope.launch { retryJob(id) } },
    ) {
        ProductionSceneEditorScreen(
            project = active,
            onProjectChanged = ::save,
            onAddMedia = { mediaPicker.launch(arrayOf("video/*", "audio/*", "image/*")) },
            onExport = { options ->
                // The choices are kept in the project, where the Effects and Render workspaces read them.
                session.update { com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession.withExportOptions(it, options) }
                pendingExportOptions = options
                pendingExportProject = null
                submitError = null
                notificationsFirst { exportTarget.launch(safeFileName(active.name) + ".mp4") }
            },
            exportState = exportState,
            onCancelExport = { exportJobId?.let { id -> scope.launch { exports.cancel(RenderJobId(id)) } } },
            onOpenExport = { uri -> openVideo(context, uri) },
            onShareExport = { uri -> shareVideo(context, uri) },
            onDismissExport = {
                exportJobId?.let { id -> scope.launch { exports.forget(RenderJobId(id)) } }
                exportJobId = null
                submitError = null
            },
            onBack = { closeProduction() },
        )
    } else com.cuscus.ffmpeggui.fikrado.FikradoShell(
        tab = tab,
        onTab = { tab = it },
        links = sessionLinks,
        productions = projects,
        activeProject = activeProject,
        onOpenProduction = { project -> openProduction(project) },
        onDeleteProduction = { project -> deleteProduction(project) },
        onCreateBlankProduction = { createBlank() },
        onBrandKit = { tab = com.cuscus.ffmpeggui.fikrado.ShellTab.HOME; brandKitRequest++ },
        onPickTemplate = { picked -> presetTemplate = picked; tab = com.cuscus.ffmpeggui.fikrado.ShellTab.HOME },
        toolsPage = toolsPage,
        migration = migration,
        exportQueue = jobs,
        onCancelJob = { id -> scope.launch { exports.cancel(id) } },
        onRetryJob = { id -> scope.launch { retryJob(id) } },
        onRetryMigration = { kind, id ->
            scope.launch {
                val outcome = withContext(Dispatchers.IO) { runCatching { documents.retryMigration(kind, id) }.getOrNull() }
                toast(
                    when (outcome?.state) {
                        com.cuscus.ffmpeggui.core.production.migration.MigrationState.VERIFIED -> "Mashruuca waa la guuray oo la hubiyay."
                        null -> "Faylka asalka ah lama helin."
                        else -> "Weli lama guurin karo: ${outcome?.message ?: outcome?.state?.name.orEmpty()}"
                    },
                )
                container.projectStore.refresh(); com.cuscus.ffmpeggui.svgedit.SvgDrawingStore.get(context).refresh()
                reload()
            }
        },
        onRollbackMigration = { kind, id ->
            scope.launch {
                session.forgetIfOpen(
                    if (kind == com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind.DRAWING) com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.DRAWING
                    else com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind.EDITOR,
                    id,
                )
                val outcome = withContext(Dispatchers.IO) { runCatching { documents.rollbackMigration(kind, id) }.getOrNull() }
                toast(if (outcome != null) "Faylka asalka ah ayuu mar kale ka furmayaa. Nuqulkii waa la kaydiyay." else "Lagama noqon karo: faylka asalka ah ma jiro.")
                container.projectStore.refresh(); com.cuscus.ffmpeggui.svgedit.SvgDrawingStore.get(context).refresh()
                reload()
            }
        },
    ) {
        com.cuscus.ffmpeggui.fikrado.FikradoStudioScreen(
            brandKit = container.fikradoBrandKit,
            tools = container.fikradoTools,
            projects = projects.filter { it.legacySource == null },
            exportState = exportState,
            onSaveProject = { project ->
                withContext(Dispatchers.IO) { documents.saveProduction(project) }
                reload()
            },
            onExport = { project ->
                // FIKRADO videos: the brand's look, the clips' own sound under the narration is muted per clip.
                pendingExportOptions = com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession.exportOptionsOf(project)
                pendingExportProject = project
                submitError = null
                exportJobId = null
                notificationsFirst { exportTarget.launch(safeFileName(project.name) + ".mp4") }
            },
            onOpenProject = { project -> openProduction(project) },
            onCreateBlank = { createBlank() },
            onDeleteProject = { project -> deleteProduction(project) },
            onCancelExport = { exportJobId?.let { id -> scope.launch { exports.cancel(RenderJobId(id)) } } },
            onOpenVideo = { uri -> openVideo(context, uri) },
            onShareVideo = { uri -> shareVideo(context, uri) },
            onDismissExport = {
                exportJobId?.let { id -> scope.launch { exports.forget(RenderJobId(id)) } }
                exportJobId = null
                submitError = null
            },
            onBack = onBack,
            presetTemplate = presetTemplate,
            brandKitRequest = brandKitRequest,
        )
    }
}

/**
 * Adds one picked file to the project: video clips and pictures join the end of the
 * story track, sound files start at 0 on the audio track. Runs off the main thread.
 */
private fun describeMedia(context: Context, uri: Uri): Pair<ProductionAsset, ProductionLayer> {
    val resolver = context.contentResolver
    runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    val displayName = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "Imported media"
    val mime = resolver.getType(uri).orEmpty().ifBlank { guessMime(displayName) }
    val kind = when {
        mime.startsWith("video/") -> AssetKind.VIDEO
        mime.startsWith("image/") -> AssetKind.IMAGE
        mime.startsWith("audio/") -> AssetKind.AUDIO
        else -> throw IllegalArgumentException("\"$displayName\" is not a video, picture or sound file.")
    }
    val duration = if (kind == AssetKind.IMAGE) {
        ProductionLayerProperties.DEFAULT_IMAGE_MS
    } else {
        val retriever = MediaMetadataRetriever()
        val probed: Long? = try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0L }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        probed ?: throw IllegalArgumentException("Could not read the length of \"$displayName\".")
    }
    val assetId = AssetId(UUID.randomUUID().toString())
    val asset = ProductionAsset(
        id = assetId,
        kind = kind,
        uri = uri.toString(),
        displayName = displayName,
        mimeType = mime,
        // A picture has no length of its own; its clip's length is set on the layer.
        durationMs = if (kind == AssetKind.IMAGE) null else duration,
    )
    val layer = ProductionLayer(
        id = LayerId(UUID.randomUUID().toString()),
        kind = when (kind) {
            AssetKind.VIDEO -> LayerKind.VIDEO
            AssetKind.IMAGE -> LayerKind.IMAGE
            else -> LayerKind.AUDIO
        },
        startMs = 0L,
        durationMs = duration,
        assetId = assetId,
        zIndex = if (kind == AssetKind.AUDIO) -1 else 0,
        properties = if (kind == AssetKind.IMAGE) emptyMap() else mapOf(
            ProductionSceneTimeline.SOURCE_IN_KEY to "0",
            ProductionSceneTimeline.SOURCE_OUT_KEY to duration.toString(),
        ),
    )
    return asset to layer
}

/** Adds an imported file to [project] (pure: the session applies it to its current document). */
private fun withImported(project: ProductionProject, asset: ProductionAsset, layer: ProductionLayer): ProductionProject {
    val scene = project.scenes.firstOrNull() ?: ProductionScene(
        id = SceneId(UUID.randomUUID().toString()),
        name = "Scene 1",
        durationMs = 0L,
        layers = emptyList(),
    )
    val updatedScene = ProductionStoryTrack.put(ProductionStoryTrack.normalize(scene), layer)
    return project.copy(
        assets = project.assets + asset,
        scenes = if (project.scenes.isEmpty()) listOf(updatedScene) else project.scenes.map { if (it.id == updatedScene.id) updatedScene else it },
        metadata = project.metadata.copy(modifiedAtEpochMs = System.currentTimeMillis()),
    )
}

private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "mp4", "mov", "mkv", "webm", "3gp", "avi" -> "video/*"
    "jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif" -> "image/*"
    "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac" -> "audio/*"
    else -> ""
}

private fun safeFileName(name: String): String =
    name.trim().replace(Regex("[\\\\/:*?\"<>|]+"), " ").replace(Regex("\\s+"), " ").trim().ifBlank { "fikrado-video" }

private fun openVideo(context: Context, uri: String) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(uri), "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
        .onFailure { Toast.makeText(context, "No app can play the video", Toast.LENGTH_LONG).show() }
}

private fun shareVideo(context: Context, uri: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
        .onFailure { Toast.makeText(context, "No app can share the video", Toast.LENGTH_LONG).show() }
}
