package com.cuscus.ffmpeggui

import android.net.Uri
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import androidx.compose.ui.viewinterop.AndroidView
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionScene
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import java.util.UUID

private val EditorBackground = Color(0xFF090E18)
private val EditorPanel = Color(0xFF141D2C)
private val EditorGold = Color(0xFFD7AD62)
private val EditorCream = Color(0xFFF4EBDD)
private val EditorMuted = Color(0xFF9BA9BA)
private val EditorDanger = Color(0xFFE58C8C)
private val TrackVideo = Color(0xFF4C83C3)
private val TrackAudio = Color(0xFF36A58C)
private val TrackImage = Color(0xFFB28BD5)
private val TrackText = Color(0xFFD59C55)

/** What the editor shows about the current export. */
data class ProductionExportUiState(
    val jobId: String,
    val phase: Phase,
    /** 0..1 when known. */
    val progress: Float? = null,
    val message: String? = null,
    val outputUri: String? = null,
) {
    enum class Phase { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

    val active: Boolean get() = phase == Phase.QUEUED || phase == Phase.RUNNING
}

@Composable
fun ProductionSceneEditorScreen(
    project: ProductionProject,
    onProjectChanged: (ProductionProject) -> Unit,
    onAddMedia: () -> Unit,
    onExport: (ProductionExportOptions) -> Unit,
    exportState: ProductionExportUiState?,
    onCancelExport: () -> Unit,
    onOpenExport: (String) -> Unit,
    onShareExport: (String) -> Unit,
    onDismissExport: () -> Unit,
    onBack: () -> Unit,
) {
    val scene = project.scenes.firstOrNull()?.let(ProductionStoryTrack::normalize)
    var selectedLayerId by remember(project.id.value) { mutableStateOf(scene?.layers?.firstOrNull()?.id?.value) }
    var editingText by remember { mutableStateOf<ProductionLayer?>(null) }
    var addingText by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    LaunchedEffect(scene?.layers?.map { it.id.value }) {
        if (scene?.layers?.none { it.id.value == selectedLayerId } == true) {
            selectedLayerId = scene.layers.firstOrNull()?.id?.value
        }
    }
    val selectedLayer = scene?.layers?.firstOrNull { it.id.value == selectedLayerId }
    val selectedAsset = selectedLayer?.assetId?.let { id -> project.assets.firstOrNull { it.id == id } }
    val videoLengthMs = scene?.let(ProductionStoryTrack::videoLengthMs) ?: 0L

    fun updateScene(updated: ProductionScene) {
        onProjectChanged(
            project.copy(
                scenes = project.scenes.map { if (it.id == updated.id) updated else it },
                metadata = project.metadata.copy(modifiedAtEpochMs = System.currentTimeMillis()),
            ),
        )
    }

    fun addOrReplaceText(layer: ProductionLayer) {
        val base = scene ?: ProductionScene(
            id = com.cuscus.ffmpeggui.core.production.model.SceneId(UUID.randomUUID().toString()),
            name = "Scene 1",
            durationMs = 0L,
            layers = emptyList(),
        )
        val updated = ProductionStoryTrack.put(base, layer)
        onProjectChanged(
            project.copy(
                scenes = if (scene == null) listOf(updated) else project.scenes.map { if (it.id == updated.id) updated else it },
                metadata = project.metadata.copy(modifiedAtEpochMs = System.currentTimeMillis()),
            ),
        )
        selectedLayerId = layer.id.value
    }

    Column(
        modifier = Modifier.fillMaxSize().background(EditorBackground).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹  WORKSPACE", color = EditorMuted) }
            Text("FIKRADO / EDITOR", color = EditorGold, style = MaterialTheme.typography.labelLarge)
        }
        Text(project.name, color = EditorCream, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${project.settings.width} × ${project.settings.height}", color = EditorMuted, style = MaterialTheme.typography.labelSmall)
            Text("Video ${formatSeconds(videoLengthMs)}", color = EditorMuted, style = MaterialTheme.typography.labelSmall)
            Text(project.profile.name.replace('_', ' '), color = EditorGold, style = MaterialTheme.typography.labelSmall)
        }

        Card(
            modifier = Modifier.fillMaxWidth().height(200.dp).border(1.dp, Color(0xFF344154), RoundedCornerShape(18.dp)),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Black),
        ) {
            when {
                selectedLayer?.kind == LayerKind.VIDEO && selectedAsset != null -> VideoPreview(selectedAsset.uri)
                selectedLayer?.kind == LayerKind.IMAGE && selectedAsset != null -> ImagePreview(selectedAsset.uri)
                selectedLayer?.kind == LayerKind.TEXT -> Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
                    Text(
                        selectedLayer.properties[ProductionLayerProperties.TEXT].orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.Center) {
                    Text(
                        if (selectedLayer?.kind == LayerKind.AUDIO) "AUDIO LAYER SELECTED" else "PREVIEW MONITOR",
                        color = EditorGold,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        selectedAsset?.displayName ?: "Import video, pictures and sound to begin",
                        color = EditorCream,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAddMedia, modifier = Modifier.weight(1f)) { Text("＋ Media") }
            OutlinedButton(onClick = { addingText = true }, modifier = Modifier.weight(1f)) { Text("＋ Text") }
            Button(
                onClick = { showExportSheet = true },
                enabled = videoLengthMs > 0L && exportState?.active != true,
                modifier = Modifier.weight(1.2f),
                colors = ButtonDefaults.buttonColors(containerColor = EditorGold, contentColor = Color(0xFF15191F)),
            ) { Text("Export ▶") }
        }

        if (exportState != null) {
            ExportStatusCard(exportState, onCancelExport, onOpenExport, onShareExport, onDismissExport)
        }

        if (scene == null || scene.layers.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = EditorPanel)) {
                Text(
                    "Add video clips or pictures: they play one after another. Then add a voice-over or music and titles.",
                    color = EditorMuted,
                    modifier = Modifier.padding(18.dp),
                )
            }
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val tracks = listOf(
                    "STORY TRACK" to ProductionStoryTrack.mainTrack(scene),
                    "TEXT TRACK" to scene.layers.filter { it.kind == LayerKind.TEXT }.sortedBy { it.startMs },
                    "AUDIO TRACK" to scene.layers.filter { it.kind == LayerKind.AUDIO }.sortedBy { it.startMs },
                )
                tracks.forEach { (title, layers) ->
                    if (layers.isNotEmpty()) {
                        item(key = "track-$title") {
                            Text(
                                "$title  ·  ${layers.size}",
                                color = EditorGold,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(top = 5.dp, bottom = 2.dp),
                            )
                        }
                        items(layers, key = { it.id.value }) { layer ->
                            val asset = layer.assetId?.let { id -> project.assets.firstOrNull { it.id == id } }
                            TrackClipRow(
                                name = when (layer.kind) {
                                    LayerKind.TEXT -> "“" + layer.properties[ProductionLayerProperties.TEXT].orEmpty() + "”"
                                    else -> asset?.displayName ?: "${layer.kind.name} layer"
                                },
                                kind = layer.kind,
                                startMs = layer.startMs,
                                durationMs = layer.durationMs,
                                sceneDurationMs = scene.durationMs,
                                selected = layer.id.value == selectedLayerId,
                                onClick = { selectedLayerId = layer.id.value },
                            )
                        }
                    }
                }
            }
        }

        if (scene != null && selectedLayer != null) {
            ClipControls(
                scene = scene,
                layer = selectedLayer,
                title = selectedAsset?.displayName ?: selectedLayer.kind.name,
                onChange = { updateScene(it) },
                assets = project.assets,
                onSelect = { selectedLayerId = it },
                onEditText = { editingText = selectedLayer },
            )
        }
    }

    if (addingText) {
        TextLayerDialog(
            initial = null,
            onDismiss = { addingText = false },
            onConfirm = { text, position, size, seconds ->
                addingText = false
                val start = selectedLayer?.takeIf { ProductionStoryTrack.isMainTrack(it) }?.startMs ?: 0L
                addOrReplaceText(
                    ProductionStoryTrack.textLayer(
                        id = UUID.randomUUID().toString(),
                        text = text,
                        startMs = start,
                        durationMs = seconds * 1000L,
                        position = position,
                        size = size,
                    ),
                )
            },
        )
    }
    editingText?.let { layer ->
        TextLayerDialog(
            initial = layer,
            onDismiss = { editingText = null },
            onConfirm = { text, position, size, seconds ->
                editingText = null
                addOrReplaceText(
                    layer.copy(
                        durationMs = seconds * 1000L,
                        properties = layer.properties + mapOf(
                            ProductionLayerProperties.TEXT to text,
                            ProductionLayerProperties.TEXT_POSITION to position,
                            ProductionLayerProperties.TEXT_SIZE to size,
                        ),
                    ),
                )
            },
        )
    }
    if (showExportSheet) {
        ExportDialog(
            initial = com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession.exportOptionsOf(project),
            onDismiss = { showExportSheet = false },
            onExport = { options ->
                showExportSheet = false
                onExport(options)
            },
        )
    }
}

@Composable
private fun ClipControls(
    scene: ProductionScene,
    layer: ProductionLayer,
    title: String,
    assets: List<com.cuscus.ffmpeggui.core.production.model.ProductionAsset>,
    onChange: (ProductionScene) -> Unit,
    onSelect: (String?) -> Unit,
    onEditText: () -> Unit,
) {
    val onMain = ProductionStoryTrack.isMainTrack(layer)
    Card(
        modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFF344154), RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = EditorPanel),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = EditorCream, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "Starts ${formatSeconds(layer.startMs)}  ·  Lasts ${formatSeconds(layer.durationMs)}",
                color = EditorMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (onMain) {
                    OutlinedButton(onClick = { onChange(ProductionStoryTrack.reorder(scene, layer.id.value, -1)) }, modifier = Modifier.weight(1f)) { Text("◀ Earlier") }
                    OutlinedButton(onClick = { onChange(ProductionStoryTrack.reorder(scene, layer.id.value, 1)) }, modifier = Modifier.weight(1f)) { Text("Later ▶") }
                } else {
                    OutlinedButton(onClick = { onChange(ProductionStoryTrack.shift(scene, layer.id.value, -500L)) }, modifier = Modifier.weight(1f)) { Text("◀ 0.5s") }
                    OutlinedButton(onClick = { onChange(ProductionStoryTrack.shift(scene, layer.id.value, 500L)) }, modifier = Modifier.weight(1f)) { Text("0.5s ▶") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedButton(onClick = { onChange(ProductionStoryTrack.resize(scene, assets, layer.id.value, -500L)) }, modifier = Modifier.weight(1f)) { Text("Shorter") }
                OutlinedButton(onClick = { onChange(ProductionStoryTrack.resize(scene, assets, layer.id.value, 500L)) }, modifier = Modifier.weight(1f)) { Text("Longer") }
            }
            when (layer.kind) {
                LayerKind.IMAGE -> {
                    val motion = ProductionLayerProperties.motionOf(layer)
                    OutlinedButton(
                        onClick = {
                            val next = ProductionLayerProperties.nextMotion(motion)
                            onChange(ProductionStoryTrack.put(scene, layer.copy(properties = layer.properties + (ProductionLayerProperties.MOTION to next))))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Movement: ${motionLabel(motion)}") }
                }
                LayerKind.AUDIO -> {
                    val volume = ProductionLayerProperties.volumeOf(layer)
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = {
                            onChange(ProductionStoryTrack.put(scene, layer.withVolume(volume - 0.1f)))
                        }, modifier = Modifier.weight(1f)) { Text("Vol −") }
                        Text("${Math.round(volume * 100)}%", color = EditorCream, modifier = Modifier.weight(0.8f), textAlign = TextAlign.Center)
                        OutlinedButton(onClick = {
                            onChange(ProductionStoryTrack.put(scene, layer.withVolume(volume + 0.1f)))
                        }, modifier = Modifier.weight(1f)) { Text("Vol +") }
                    }
                    val faded = (layer.properties[ProductionLayerProperties.FADE_OUT_MS]?.toLongOrNull() ?: 0L) > 0L
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Fade in and out", color = EditorCream, modifier = Modifier.weight(1f))
                        Switch(checked = faded, onCheckedChange = { on ->
                            val ms = if (on) "1000" else "0"
                            onChange(ProductionStoryTrack.put(scene, layer.copy(properties = layer.properties + mapOf(
                                ProductionLayerProperties.FADE_IN_MS to ms,
                                ProductionLayerProperties.FADE_OUT_MS to ms,
                            ))))
                        })
                    }
                }
                LayerKind.TEXT -> OutlinedButton(onClick = onEditText, modifier = Modifier.fillMaxWidth()) { Text("Edit text") }
                else -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedButton(onClick = {
                    val newId = UUID.randomUUID().toString()
                    val updated = ProductionStoryTrack.splitInHalf(scene, layer.id.value, newId)
                    if (updated != scene) { onChange(updated); onSelect(newId) }
                }, modifier = Modifier.weight(1f)) { Text("Split") }
                OutlinedButton(onClick = {
                    val newId = UUID.randomUUID().toString()
                    onChange(ProductionStoryTrack.duplicate(scene, layer.id.value, newId))
                    onSelect(newId)
                }, modifier = Modifier.weight(1f)) { Text("Copy") }
                TextButton(onClick = {
                    val updated = ProductionStoryTrack.remove(scene, layer.id.value)
                    onChange(updated)
                    onSelect(updated.layers.firstOrNull()?.id?.value)
                }) { Text("Delete", color = EditorDanger) }
            }
        }
    }
}

private fun ProductionLayer.withVolume(value: Float): ProductionLayer {
    val clamped = value.coerceIn(ProductionLayerProperties.MIN_VOLUME, ProductionLayerProperties.MAX_VOLUME)
    return copy(properties = properties + (ProductionLayerProperties.VOLUME to (Math.round(clamped * 10) / 10f).toString()))
}

private fun motionLabel(motion: String): String = when (motion) {
    ProductionLayerProperties.MOTION_ZOOM_IN -> "slow zoom in"
    ProductionLayerProperties.MOTION_ZOOM_OUT -> "slow zoom out"
    ProductionLayerProperties.MOTION_PAN_LEFT -> "pan left"
    ProductionLayerProperties.MOTION_PAN_RIGHT -> "pan right"
    else -> "none"
}

@Composable
private fun ExportStatusCard(
    state: ProductionExportUiState,
    onCancel: () -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().border(1.dp, EditorGold, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = EditorPanel),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state.phase) {
                ProductionExportUiState.Phase.QUEUED, ProductionExportUiState.Phase.RUNNING -> {
                    val percent = state.progress?.let { " ${Math.round(it * 100)}%" }.orEmpty()
                    Text("Making your video…$percent", color = EditorCream, style = MaterialTheme.typography.titleSmall)
                    val fraction = state.progress
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = EditorGold)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = EditorGold)
                    }
                    Text("Keep the app open until it finishes.", color = EditorMuted, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onCancel) { Text("Cancel", color = EditorDanger) }
                }
                ProductionExportUiState.Phase.DONE -> {
                    Text("✓ Your video is ready", color = EditorGold, style = MaterialTheme.typography.titleSmall)
                    val uri = state.outputUri
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (uri != null) {
                            Button(onClick = { onOpen(uri) }, modifier = Modifier.weight(1f)) { Text("Play") }
                            OutlinedButton(onClick = { onShare(uri) }, modifier = Modifier.weight(1f)) { Text("Share") }
                        }
                        TextButton(onClick = onDismiss) { Text("Close", color = EditorMuted) }
                    }
                }
                ProductionExportUiState.Phase.FAILED -> {
                    Text("The video could not be made", color = EditorDanger, style = MaterialTheme.typography.titleSmall)
                    Text(state.message ?: "Unknown error.", color = EditorCream, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onDismiss) { Text("Close", color = EditorMuted) }
                }
                ProductionExportUiState.Phase.CANCELLED -> {
                    Text("Export cancelled", color = EditorMuted, style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = onDismiss) { Text("Close", color = EditorMuted) }
                }
            }
        }
    }
}

@Composable
private fun ExportDialog(initial: ProductionExportOptions, onDismiss: () -> Unit, onExport: (ProductionExportOptions) -> Unit) {
    var options by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export video") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OptionSwitch("Fill the frame (crop edges)", options.fillFrame) { options = options.copy(fillFrame = it) }
                OptionSwitch("Fade in and out", options.fades) { options = options.copy(fades = it) }
                OptionSwitch("Keep the clips' own sound", options.clipSound) { options = options.copy(clipSound = it) }
                OptionSwitch("Even out the loudness", options.levelSound) { options = options.copy(levelSound = it) }
                Text("Next, choose where to save the MP4.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { onExport(options) }) { Text("Choose & export") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun OptionSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun TextLayerDialog(
    initial: ProductionLayer?,
    onDismiss: () -> Unit,
    onConfirm: (text: String, position: String, size: String, seconds: Long) -> Unit,
) {
    var text by remember { mutableStateOf(initial?.properties?.get(ProductionLayerProperties.TEXT).orEmpty()) }
    var position by remember {
        mutableStateOf(initial?.properties?.get(ProductionLayerProperties.TEXT_POSITION) ?: ProductionLayerProperties.POSITION_BOTTOM)
    }
    var size by remember {
        mutableStateOf(initial?.properties?.get(ProductionLayerProperties.TEXT_SIZE) ?: ProductionLayerProperties.SIZE_MEDIUM)
    }
    var seconds by remember {
        mutableStateOf(((initial?.durationMs ?: ProductionLayerProperties.DEFAULT_TEXT_MS) / 1000L).coerceAtLeast(1L))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add title or caption" else "Edit text") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Text") },
                    minLines = 2,
                )
                Text("Position", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ProductionLayerProperties.POSITION_TOP to "Top",
                        ProductionLayerProperties.POSITION_CENTER to "Middle",
                        ProductionLayerProperties.POSITION_BOTTOM to "Bottom",
                    ).forEach { (value, label) ->
                        FilterChip(selected = position == value, onClick = { position = value }, label = { Text(label) })
                    }
                }
                Text("Size", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ProductionLayerProperties.SIZE_SMALL to "Small",
                        ProductionLayerProperties.SIZE_MEDIUM to "Medium",
                        ProductionLayerProperties.SIZE_LARGE to "Large",
                    ).forEach { (value, label) ->
                        FilterChip(selected = size == value, onClick = { size = value }, label = { Text(label) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Shows for ${seconds}s", modifier = Modifier.weight(1f))
                    TextButton(onClick = { seconds = (seconds - 1).coerceAtLeast(1L) }) { Text("−") }
                    TextButton(onClick = { seconds = (seconds + 1).coerceAtMost(600L) }) { Text("+") }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(text.trim(), position, size, seconds) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun VideoPreview(uri: String) {
    val context = LocalContext.current
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            VideoView(context).apply {
                val controller = MediaController(context)
                controller.setAnchorView(this)
                setMediaController(controller)
                tag = uri
                setVideoURI(Uri.parse(uri))
                setOnPreparedListener { player ->
                    player.isLooping = true
                    start()
                }
            }
        },
        update = { view ->
            if (view.tag != uri) {
                view.tag = uri
                view.setVideoURI(Uri.parse(uri))
                view.setOnPreparedListener { player ->
                    player.isLooping = true
                    view.start()
                }
            }
        },
    )
}

@Composable
private fun ImagePreview(uri: String) {
    val context = LocalContext.current
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                tag = uri
                runCatching { setImageURI(Uri.parse(uri)) }
            }
        },
        update = { view ->
            if (view.tag != uri) {
                view.tag = uri
                runCatching { view.setImageURI(Uri.parse(uri)) }
            }
        },
    )
}

@Composable
private fun TrackClipRow(
    name: String,
    kind: LayerKind,
    startMs: Long,
    durationMs: Long,
    sceneDurationMs: Long,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val color = trackColor(kind)
    val total = sceneDurationMs.coerceAtLeast(1L).toFloat()
    val startFraction = (startMs / total).coerceIn(0f, 1f)
    val availableFraction = (1f - startFraction).coerceAtLeast(0.005f)
    val durationFraction = (durationMs / total).coerceAtLeast(0.005f).coerceAtMost(availableFraction)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color(0xFF25344A) else EditorPanel)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) EditorGold else Color(0xFF2B394C), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, color = EditorCream, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("${formatSeconds(startMs)} · ${formatSeconds(durationMs)}", color = EditorMuted, style = MaterialTheme.typography.labelSmall)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(15.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFF0A111D))) {
            val clipWidth = maxWidth * durationFraction
            Box(
                Modifier.offset(x = maxWidth * startFraction)
                    .width(clipWidth)
                    .height(15.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(color),
            )
        }
    }
}

private fun formatSeconds(ms: Long): String {
    val tenths = (ms.coerceAtLeast(0L) + 50L) / 100L
    return "${tenths / 10}.${tenths % 10}s"
}

private fun trackColor(kind: LayerKind): Color = when (kind) {
    LayerKind.VIDEO -> TrackVideo
    LayerKind.AUDIO -> TrackAudio
    LayerKind.IMAGE -> TrackImage
    LayerKind.TEXT -> TrackText
    LayerKind.SHAPE -> Color(0xFFB76D91)
    LayerKind.THREE_D -> Color(0xFF7B91C9)
    LayerKind.COMPOSITION -> Color(0xFF8A9B78)
}
