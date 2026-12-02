package com.cuscus.ffmpeggui.fikrado

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuscus.ffmpeggui.ProductionExportUiState
import com.cuscus.ffmpeggui.core.fikrado.workspace.ActiveProject
import com.cuscus.ffmpeggui.core.fikrado.workspace.StudioWorkspace
import com.cuscus.ffmpeggui.core.fikrado.workspace.WorkspaceSession
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoBrand
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionLayer
import com.cuscus.ffmpeggui.core.production.model.ProductionLayerProperties as Props
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionScene
import com.cuscus.ffmpeggui.core.production.render.ProductionExportOptions
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import java.util.UUID

private val Ink = Color(FikradoBrand.INK.toInt())
private val Cream = Color(FikradoBrand.CREAM.toInt())
private val Ember = Color(FikradoBrand.EMBER.toInt())
private val Sand = Color(FikradoBrand.SAND.toInt())
private val Panel = Color(0xFF18203A)
private val PanelLine = Color(0xFF2B3452)

/**
 * The Studio with a project open: one tab row over the workspaces, each a view of
 * the same document held by [WorkspaceSession]. A workspace never keeps a copy: it
 * reads [active] and changes it through [onUpdate], so what one workspace changes the
 * others show at once.
 */
@Composable
fun StudioWorkspaceHost(
    active: ActiveProject,
    onSelect: (StudioWorkspace) -> Unit,
    onUpdate: ((ProductionProject) -> ProductionProject) -> Unit,
    onAddMedia: () -> Unit,
    onExport: () -> Unit,
    exportState: ProductionExportUiState?,
    onCancelExport: () -> Unit,
    onOpenVideo: (String) -> Unit,
    onShareVideo: (String) -> Unit,
    onClose: () -> Unit,
    /** The one export queue (renders and editor exports), shown in the Render workspace. */
    queue: List<com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot> = emptyList(),
    onCancelJob: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit = {},
    onRetryJob: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit = {},
    /** The Scene workspace: the story editor, over the same project. */
    scene: @Composable () -> Unit,
) {
    val project = active.production ?: return
    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("‹ Projects", color = Sand) }
            Column(Modifier.weight(1f)) {
                Text(project.name, color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 17.sp))
                Text(
                    if (active.dirty) "● Waa la keydinayaa…" else "✓ Waa la keydiyay",
                    color = if (active.dirty) Ember else Sand,
                    style = TextStyle(fontSize = 11.sp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioWorkspace.entries.forEach { workspace ->
                val selected = active.workspace == workspace
                Box(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(if (selected) Ember else Panel)
                        .clickable { onSelect(workspace) }.padding(horizontal = 14.dp, vertical = 8.dp),
                ) { Text(workspace.title, color = if (selected) Ink else Sand, style = TextStyle(fontSize = 13.sp)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.weight(1f)) {
            val sceneOf = project.scenes.firstOrNull()
            fun updateScene(change: (ProductionScene) -> ProductionScene) = onUpdate { current ->
                val first = current.scenes.firstOrNull() ?: return@onUpdate current
                current.copy(
                    scenes = listOf(change(first)) + current.scenes.drop(1),
                    metadata = current.metadata.copy(modifiedAtEpochMs = System.currentTimeMillis()),
                )
            }
            when (active.workspace) {
                StudioWorkspace.SCENE -> scene()
                StudioWorkspace.VIDEO -> LayerList(
                    title = "Video · story track",
                    hint = "Muuqaallada iyo sawirrada sida ay isugu xigaan. Isla mashruuca Scene.",
                    layers = sceneOf?.let(ProductionStoryTrack::mainTrack).orEmpty(),
                    project = project,
                    onAdd = onAddMedia,
                ) { layer, _ ->
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallButton("◀") { updateScene { ProductionStoryTrack.reorder(it, layer.id.value, -1) } }
                        SmallButton("▶") { updateScene { ProductionStoryTrack.reorder(it, layer.id.value, 1) } }
                        SmallButton("−0.5s") { updateScene { ProductionStoryTrack.resize(it, project.assets, layer.id.value, -500) } }
                        SmallButton("+0.5s") { updateScene { ProductionStoryTrack.resize(it, project.assets, layer.id.value, 500) } }
                        SmallButton("Split") { updateScene { ProductionStoryTrack.splitInHalf(it, layer.id.value, UUID.randomUUID().toString()) } }
                        SmallButton("✕") { updateScene { ProductionStoryTrack.remove(it, layer.id.value) } }
                    }
                    if (layer.kind == LayerKind.VIDEO) {
                        Toggle("Codka clip-ka", layer.properties[Props.MUTED] != "true") { on ->
                            updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + (Props.MUTED to (!on).toString()))) }
                        }
                    }
                }
                StudioWorkspace.EFFECTS -> {
                    val options = WorkspaceSession.exportOptionsOf(project)
                    fun set(next: ProductionExportOptions) = onUpdate { WorkspaceSession.withExportOptions(it, next) }
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item { Header("Effects", "Dhammaystirka video-ga oo dhan; waxay ku kaydsan yihiin mashruuca") }
                        item { Toggle("Buuxi shaashadda (crop)", options.fillFrame) { set(options.copy(fillFrame = it)) } }
                        item { Toggle("Fade bilow iyo dhammaad", options.fades) { set(options.copy(fades = it)) } }
                        item { Toggle("Codka muuqaallada", options.clipSound) { set(options.copy(clipSound = it)) } }
                        item { Toggle("Isku dheelli codka (loudness)", options.levelSound) { set(options.copy(levelSound = it)) } }
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Tayada ${Math.round(options.quality * 100)}%", color = Cream, modifier = Modifier.weight(1f))
                                SmallButton("−") { set(options.copy(quality = (options.quality - 0.05f).coerceIn(0.3f, 1f))) }
                                Spacer(Modifier.width(6.dp))
                                SmallButton("+") { set(options.copy(quality = (options.quality + 0.05f).coerceIn(0.3f, 1f))) }
                            }
                        }
                    }
                }
                StudioWorkspace.MOTION -> LayerList(
                    title = "Motion Graphics",
                    hint = "Sawirrada iyo kaararka: dhaqdhaqaaqa iyo muddada.",
                    layers = sceneOf?.layers.orEmpty().filter { it.kind == LayerKind.IMAGE }.sortedBy { it.startMs },
                    project = project,
                    onAdd = onAddMedia,
                ) { layer, _ ->
                    val motion = Props.motionOf(layer)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("Dhaqdhaqaaq: ${motionName(motion)}") {
                            updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + (Props.MOTION to Props.nextMotion(motion)))) }
                        }
                        SmallButton("−0.5s") { updateScene { ProductionStoryTrack.resize(it, project.assets, layer.id.value, -500) } }
                        SmallButton("+0.5s") { updateScene { ProductionStoryTrack.resize(it, project.assets, layer.id.value, 500) } }
                    }
                }
                StudioWorkspace.AUDIO -> LayerList(
                    title = "Audio",
                    hint = "Codka (voiceover) iyo muusigga: heerka, fade iyo waqtiga.",
                    layers = sceneOf?.layers.orEmpty().filter { it.kind == LayerKind.AUDIO }.sortedBy { it.startMs },
                    project = project,
                    onAdd = onAddMedia,
                ) { layer, _ ->
                    val volume = Props.volumeOf(layer)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("Vol −") { updateScene { ProductionStoryTrack.put(it, withVolume(layer, volume - 0.1f)) } }
                        Text("${Math.round(volume * 100)}%", color = Cream)
                        SmallButton("Vol +") { updateScene { ProductionStoryTrack.put(it, withVolume(layer, volume + 0.1f)) } }
                        SmallButton("◀ 0.5s") { updateScene { ProductionStoryTrack.shift(it, layer.id.value, -500) } }
                        SmallButton("0.5s ▶") { updateScene { ProductionStoryTrack.shift(it, layer.id.value, 500) } }
                    }
                    val faded = (layer.properties[Props.FADE_OUT_MS]?.toLongOrNull() ?: 0L) > 0L
                    Toggle("Fade gal iyo bax", faded) { on ->
                        val ms = if (on) "1000" else "0"
                        updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + mapOf(Props.FADE_IN_MS to ms, Props.FADE_OUT_MS to ms))) }
                    }
                }
                StudioWorkspace.TYPOGRAPHY -> LayerList(
                    title = "Typography",
                    hint = "Cinwaanno, qoraal-hoosaad iyo ilo.",
                    layers = sceneOf?.layers.orEmpty().filter { it.kind == LayerKind.TEXT }.sortedBy { it.startMs },
                    project = project,
                    onAdd = {
                        updateScene { current ->
                            ProductionStoryTrack.put(current, ProductionStoryTrack.textLayer(UUID.randomUUID().toString(), "Qoraal cusub", 0L))
                        }
                    },
                    addLabel = "＋ Qoraal",
                ) { layer, _ ->
                    if (layer.properties[FikradoAssembler.ROLE] == FikradoAssembler.ROLE_CAPTIONS) {
                        val words = FikradoAssembler.decodeWords(layer.properties[FikradoAssembler.WORDS]).size
                        Text("Qoraal-hoosaad kelmad-kelmad ah · $words kelmadood", color = Sand, style = TextStyle(fontSize = 12.sp))
                        Toggle("Xarfo waaweyn (UPPERCASE)", layer.properties[FikradoAssembler.CAPTION_UPPERCASE] == "true") { on ->
                            updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + (FikradoAssembler.CAPTION_UPPERCASE to on.toString()))) }
                        }
                    } else {
                        var text by remember(layer.id.value) { mutableStateOf(layer.properties[Props.TEXT].orEmpty()) }
                        OutlinedTextField(
                            value = text,
                            onValueChange = { value ->
                                text = value
                                updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + (Props.TEXT to value))) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(color = Cream, fontSize = 15.sp),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Ember, unfocusedBorderColor = PanelLine, cursorColor = Ember),
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(Props.POSITION_TOP to "Kor", Props.POSITION_CENTER to "Dhexe", Props.POSITION_BOTTOM to "Hoos").forEach { (value, label) ->
                                Chip(label, layer.properties[Props.TEXT_POSITION] == value) {
                                    updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + (Props.TEXT_POSITION to value))) }
                                }
                            }
                            listOf(Props.SIZE_SMALL to "S", Props.SIZE_MEDIUM to "M", Props.SIZE_LARGE to "L").forEach { (value, label) ->
                                Chip(label, layer.properties[Props.TEXT_SIZE] == value) {
                                    updateScene { ProductionStoryTrack.put(it, layer.copy(properties = layer.properties + (Props.TEXT_SIZE to value))) }
                                }
                            }
                            SmallButton("◀ 0.5s") { updateScene { ProductionStoryTrack.shift(it, layer.id.value, -500) } }
                            SmallButton("0.5s ▶") { updateScene { ProductionStoryTrack.shift(it, layer.id.value, 500) } }
                            SmallButton("✕") { updateScene { ProductionStoryTrack.remove(it, layer.id.value) } }
                        }
                    }
                }
                StudioWorkspace.RENDER -> {
                    val options = WorkspaceSession.exportOptionsOf(project)
                    val length = sceneOf?.let(ProductionStoryTrack::videoLengthMs) ?: 0L
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item { Header("Render", "FIKRADO Engine · ${project.settings.width}×${project.settings.height} · ${"%.1f".format(length / 1000f)}s") }
                        item {
                            Text(
                                listOfNotNull(
                                    if (options.fillFrame) "buuxi shaashadda" else "sawirka oo dhan",
                                    if (options.fades) "fade" else null,
                                    if (options.levelSound) "loudness" else null,
                                    "tayada ${Math.round(options.quality * 100)}%",
                                ).joinToString(" · "),
                                color = Sand, style = TextStyle(fontSize = 13.sp),
                            )
                        }
                        item {
                            Button(
                                onClick = onExport,
                                enabled = length > 0L && exportState?.active != true,
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Ember, contentColor = Ink),
                            ) { Text("Render · keydi MP4") }
                        }
                        if (exportState != null) {
                            item {
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(14.dp)) {
                                    val status = when (exportState.phase) {
                                        ProductionExportUiState.Phase.QUEUED -> "Safka ayuu ku jiraa…"
                                        ProductionExportUiState.Phase.RUNNING -> "Waa la sameynayaa… ${exportState.progress?.let { "${Math.round(it * 100)}%" }.orEmpty()}"
                                        ProductionExportUiState.Phase.DONE -> "✓ Diyaar"
                                        ProductionExportUiState.Phase.FAILED -> "Lama samayn karin: ${exportState.message.orEmpty()}"
                                        ProductionExportUiState.Phase.CANCELLED -> "Waa la joojiyay"
                                    }
                                    Text(status, color = Cream)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (exportState.active) TextButton(onClick = onCancelExport) { Text("Jooji", color = Color(0xFFE58C8C)) }
                                        exportState.outputUri?.takeIf { exportState.phase == ProductionExportUiState.Phase.DONE }?.let { uri ->
                                            TextButton(onClick = { onOpenVideo(uri) }) { Text("Daawo", color = Ember) }
                                            TextButton(onClick = { onShareVideo(uri) }) { Text("La wadaag", color = Sand) }
                                        }
                                    }
                                }
                            }
                        }
                        item { ExportQueueList(queue, onCancelJob, onRetryJob) }
                    }
                }
            }
        }
    }
}

private fun withVolume(layer: ProductionLayer, value: Float): ProductionLayer {
    val clamped = value.coerceIn(Props.MIN_VOLUME, Props.MAX_VOLUME)
    return layer.copy(properties = layer.properties + (Props.VOLUME to (Math.round(clamped * 10) / 10f).toString()))
}

private fun motionName(motion: String): String = when (motion) {
    Props.MOTION_ZOOM_IN -> "zoom gudaha"
    Props.MOTION_ZOOM_OUT -> "zoom dibadda"
    Props.MOTION_PAN_LEFT -> "bidix"
    Props.MOTION_PAN_RIGHT -> "midig"
    else -> "joogto"
}

@Composable
private fun Header(title: String, subtitle: String) {
    Column {
        Text(title, color = Cream, style = TextStyle(fontSize = 22.sp))
        Text(subtitle, color = Sand, style = TextStyle(fontSize = 12.sp))
    }
}

@Composable
private fun LayerList(
    title: String,
    hint: String,
    layers: List<ProductionLayer>,
    project: ProductionProject,
    onAdd: () -> Unit,
    addLabel: String = "＋ Fayl",
    controls: @Composable (ProductionLayer, ProductionScene?) -> Unit,
) {
    val scene = project.scenes.firstOrNull()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Header(title, hint) }
                TextButton(onClick = onAdd) { Text(addLabel, color = Ember) }
            }
        }
        if (layers.isEmpty()) item { Text("Weli waxba ma jiraan.", color = Sand) }
        items(layers, key = { it.id.value }) { layer ->
            val asset = layer.assetId?.let { id -> project.assets.firstOrNull { it.id == id } }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                    .border(1.dp, PanelLine, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row {
                    Text(
                        asset?.displayName ?: layer.properties[Props.TEXT]?.take(60) ?: layer.kind.name,
                        color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Text("${"%.1f".format(layer.startMs / 1000f)}s · ${"%.1f".format(layer.durationMs / 1000f)}s", color = Sand, style = TextStyle(fontSize = 12.sp))
                }
                controls(layer, scene)
            }
        }
    }
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
        Text(label, color = Cream, style = TextStyle(fontSize = 12.sp))
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(16.dp)).background(if (selected) Ember else Panel)
            .border(1.dp, PanelLine, RoundedCornerShape(16.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(label, color = if (selected) Ink else Cream, style = TextStyle(fontSize = 12.sp)) }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Cream, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * The one export queue (FikradoEngine.jobs): production renders and editor exports
 * together, newest first, each with its status, progress and error, and Cancel or
 * Retry where they apply.
 */
@Composable
internal fun ExportQueueList(
    jobs: List<com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot>,
    onCancel: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit,
    onRetry: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit,
    limit: Int = 8,
) {
    if (jobs.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Safka dhoofinta · ${jobs.count { it.isActive }} socda", color = Cream, style = TextStyle(fontSize = 15.sp))
        jobs.asReversed().take(limit).forEach { job ->
            val status = when (job.status) {
                com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.QUEUED -> "safka ayuu ku jiraa"
                com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.RUNNING ->
                    "waa la sameynayaa" + (job.progress?.fraction?.let { " ${Math.round(it * 100)}%" } ?: "")
                com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.SUCCEEDED -> "✓ diyaar"
                com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.FAILED ->
                    "fashil: " + job.issues.joinToString("; ") { it.message }
                com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.CANCELLED -> "adiga ayaa joojiyay"
                // Not cancelled by anyone and not done: the app was stopped, or Android's time limit came.
                com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.INTERRUPTED ->
                    if (job.kind == com.cuscus.ffmpeggui.core.production.render.RenderJobKind.EDITOR_EXPORT)
                        "go'ay (app-ka ayaa istaagay) · dib uga dhoofi editor-ka"
                    else "go'ay (app-ka ayaa istaagay) · Isku day wuxuu ka bilaabayaa bilowga"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (job.kind == com.cuscus.ffmpeggui.core.production.render.RenderJobKind.EDITOR_EXPORT) "Editor · " else "Production · ") +
                            (job.label ?: job.jobId.value.take(8)) + if (job.attempt > 1) " (isku day ${job.attempt})" else "",
                        color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 13.sp),
                    )
                    Text(status, color = Sand, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 11.sp))
                }
                if (job.isActive) TextButton(onClick = { onCancel(job.jobId) }) { Text("Jooji", color = Color(0xFFE58C8C)) }
                if (job.status == com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.FAILED ||
                    job.status == com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.CANCELLED ||
                    job.status == com.cuscus.ffmpeggui.core.production.render.RenderJobStatus.INTERRUPTED
                ) TextButton(onClick = { onRetry(job.jobId) }) { Text("Isku day", color = Ember) }
            }
        }
    }
}
