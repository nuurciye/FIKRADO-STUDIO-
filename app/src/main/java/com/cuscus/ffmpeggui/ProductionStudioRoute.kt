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
    val repository = container.productionProjectRepository
    val exports = container.fikradoEngine

    var projects by remember { mutableStateOf(emptyList<ProductionProject>()) }
    var editingProject by remember { mutableStateOf<ProductionProject?>(null) }
    var exportJobId by remember { mutableStateOf<String?>(null) }
    var pendingExportOptions by remember { mutableStateOf<ProductionExportOptions?>(null) }
    var pendingExportProject by remember { mutableStateOf<ProductionProject?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    val jobs by exports.jobs.collectAsState()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(com.cuscus.ffmpeggui.fikrado.ShellTab.HOME) }
    var presetTemplate by remember { mutableStateOf<com.cuscus.ffmpeggui.core.production.fikrado.FikradoTemplate?>(null) }
    var brandKitRequest by remember { mutableStateOf(0) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    suspend fun reload() {
        projects = withContext(Dispatchers.IO) { repository.loadAll() }
    }

    fun save(updated: ProductionProject) {
        editingProject = updated
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repository.save(updated) }
                reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast(failure.message ?: "Could not save the project")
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
                withContext(Dispatchers.IO) { repository.save(project) }
                reload()
                editingProject = project
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast(failure.message ?: "Mashruuca lama keydin karo")
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val current = editingProject ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var project = current
            var failed = 0
            for (uri in uris) {
                try {
                    project = withContext(Dispatchers.IO) { importMedia(context, project, uri) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    failed++
                    toast(failure.message ?: "Could not import a file")
                }
            }
            if (project != current) save(project)
            if (failed > 0 && failed < uris.size) toast("$failed file(s) could not be added")
        }
    }

    val exportTarget = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val options = pendingExportOptions
        pendingExportOptions = null
        val project = pendingExportProject ?: editingProject
        pendingExportProject = null
        if (uri == null || options == null || project == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val result = exports.render(project, uri.toString(), options)
                val queued = result.queuedJob
                if (result.accepted && queued != null) {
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
                RenderJobStatus.FAILED -> ProductionExportUiState.Phase.FAILED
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

    val active = editingProject
    if (active != null) {
        ProductionSceneEditorScreen(
            project = active,
            onProjectChanged = ::save,
            onAddMedia = { mediaPicker.launch(arrayOf("video/*", "audio/*", "image/*")) },
            onExport = { options ->
                pendingExportOptions = options
                pendingExportProject = active
                submitError = null
                exportTarget.launch(safeFileName(active.name) + ".mp4")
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
            onBack = {
                editingProject = null
                scope.launch { reload() }
            },
        )
    } else com.cuscus.ffmpeggui.fikrado.FikradoShell(
        tab = tab,
        onTab = { tab = it },
        links = links,
        productions = projects,
        onOpenProduction = { project -> editingProject = project },
        onDeleteProduction = { project ->
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { repository.delete(project.id) }
                    reload()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    toast(failure.message ?: "Mashruuca lama tirtiri karo")
                }
            }
        },
        onCreateBlankProduction = { createBlank() },
        onBrandKit = { tab = com.cuscus.ffmpeggui.fikrado.ShellTab.HOME; brandKitRequest++ },
        onPickTemplate = { picked -> presetTemplate = picked; tab = com.cuscus.ffmpeggui.fikrado.ShellTab.HOME },
        toolsPage = toolsPage,
    ) {
        com.cuscus.ffmpeggui.fikrado.FikradoStudioScreen(
            brandKit = container.fikradoBrandKit,
            tools = container.fikradoTools,
            projects = projects,
            exportState = exportState,
            onSaveProject = { project ->
                withContext(Dispatchers.IO) { repository.save(project) }
                reload()
            },
            onExport = { project ->
                // FIKRADO videos: the brand's look, the clips' own sound under the narration is muted per clip.
                pendingExportOptions = ProductionExportOptions()
                pendingExportProject = project
                submitError = null
                exportJobId = null
                exportTarget.launch(safeFileName(project.name) + ".mp4")
            },
            onOpenProject = { project -> editingProject = project },
            onCreateBlank = { createBlank() },
            onDeleteProject = { project ->
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { repository.delete(project.id) }
                        reload()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        toast(failure.message ?: "Mashruuca lama tirtiri karo")
                    }
                }
            },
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
private fun importMedia(context: Context, project: ProductionProject, uri: Uri): ProductionProject {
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
