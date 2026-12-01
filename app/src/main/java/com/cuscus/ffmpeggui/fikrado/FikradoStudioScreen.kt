package com.cuscus.ffmpeggui.fikrado

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuscus.ffmpeggui.ProductionExportUiState
import com.cuscus.ffmpeggui.core.production.fikrado.EditBrief
import com.cuscus.ffmpeggui.core.production.fikrado.EditPlan
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoAssembler
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoBrand
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoPlanner
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoTemplate
import com.cuscus.ffmpeggui.core.production.fikrado.PlannerMedia
import com.cuscus.ffmpeggui.core.production.fikrado.PlannerMediaKind
import com.cuscus.ffmpeggui.core.production.fikrado.PlannerSound
import com.cuscus.ffmpeggui.core.production.fikrado.StatCard
import com.cuscus.ffmpeggui.core.production.fikrado.StepKind
import com.cuscus.ffmpeggui.core.production.model.AssetId
import com.cuscus.ffmpeggui.core.production.model.AssetKind
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionProfile
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.model.ProjectMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private val Ink = Color(FikradoBrand.INK.toInt())
private val Cream = Color(FikradoBrand.CREAM.toInt())
private val Ember = Color(FikradoBrand.EMBER.toInt())
private val Sand = Color(FikradoBrand.SAND.toInt())
private val Panel = Color(0xFF18203A)
private val PanelLine = Color(0xFF2B3452)

/** A picked file waiting to become part of a production. */
private data class Draft(val id: String, val uri: String, val name: String, val kind: AssetKind, val durationMs: Long, val mime: String)

private sealed interface Stage {
    data object Home : Stage
    data class Working(val message: String) : Stage
    data class Plan(val plan: EditPlan, val summary: String?) : Stage
    data class Made(val project: ProductionProject) : Stage
}

/**
 * The FIKRADO studio's home: say what to make, add pictures, clips, narration and
 * music, pick a template; get a plan of the edit to approve; then the video is
 * made and exported in the brand's look.
 */
@Composable
fun FikradoStudioScreen(
    brandKit: FikradoBrandKit,
    tools: FikradoMediaTools,
    projects: List<ProductionProject>,
    exportState: ProductionExportUiState?,
    onSaveProject: suspend (ProductionProject) -> Unit,
    onExport: (ProductionProject) -> Unit,
    onOpenProject: (ProductionProject) -> Unit,
    onCreateBlank: () -> Unit,
    onDeleteProject: (ProductionProject) -> Unit,
    onCancelExport: () -> Unit,
    onOpenVideo: (String) -> Unit,
    onShareVideo: (String) -> Unit,
    onDismissExport: () -> Unit,
    onBack: () -> Unit,
    /** A template picked on the Templates page. */
    presetTemplate: FikradoTemplate? = null,
    /** Raised (incremented) to open the Brand Kit from elsewhere (the Library page). */
    brandKitRequest: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val display = remember { fontFamily(context, FikradoBrandKit.DISPLAY) }
    val italic = remember { fontFamily(context, FikradoBrandKit.ITALIC) }
    val bold = remember { fontFamily(context, FikradoBrandKit.BOLD) }
    val medium = remember { fontFamily(context, FikradoBrandKit.MEDIUM) }

    var stage by remember { mutableStateOf<Stage>(Stage.Home) }
    var prompt by remember { mutableStateOf("") }
    var template by remember { mutableStateOf(FikradoTemplate.TAARIIKH) }
    var script by remember { mutableStateOf("") }
    var sources by remember { mutableStateOf("") }
    var stats by remember { mutableStateOf("") }
    val media = remember { mutableStateListOf<Draft>() }
    var voice by remember { mutableStateOf<Draft?>(null) }
    var music by remember { mutableStateOf<Draft?>(null) }
    var online by remember { mutableStateOf(brandKit.onlineAssistant) }
    var showSettings by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(presetTemplate) { if (presetTemplate != null) template = presetTemplate }
    androidx.compose.runtime.LaunchedEffect(brandKitRequest) { if (brandKitRequest > 0) showSettings = true }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            uris.forEach { uri ->
                try {
                    val draft = withContext(Dispatchers.IO) { describe(context, uri) }
                    if (draft.kind == AssetKind.AUDIO) toast("\"${draft.name}\" waa cod: ku dar qaybta codka.")
                    else media += draft
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    toast(failure.message ?: "Faylka lama dari karo.")
                }
            }
        }
    }
    fun soundPicker(onPicked: (Draft) -> Unit) = { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val draft = withContext(Dispatchers.IO) { describe(context, uri) }
                if (draft.kind != AssetKind.AUDIO) toast("Dooro fayl cod ah (mp3, m4a, wav).") else onPicked(draft)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                toast(failure.message ?: "Codka lama dari karo.")
            }
        }
        Unit
    }
    val voicePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), soundPicker { voice = it })
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), soundPicker { music = it })
    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { brandKit.importLogo(uri) }
                toast("Logo-ga Fikrado waa la keydiyay.")
            } catch (failure: Exception) {
                toast(failure.message ?: "Logo-ga lama keydin karo.")
            }
        }
    }

    fun brief() = EditBrief(
        prompt = prompt.trim(),
        template = template,
        script = script.trim(),
        sources = sources.lines().map { it.trim() }.filter { it.isNotEmpty() },
        stats = stats.lines().mapNotNull { line ->
            val parts = line.split('|', limit = 2).map { it.trim() }
            if (parts.firstOrNull().isNullOrEmpty()) null else StatCard(parts[0], parts.getOrElse(1) { "" })
        },
    )

    fun plannerMedia() = media.map { draft ->
        PlannerMedia(
            AssetId(draft.id),
            if (draft.kind == AssetKind.VIDEO) PlannerMediaKind.VIDEO else PlannerMediaKind.IMAGE,
            draft.name,
            draft.durationMs,
        )
    }

    fun makePlan() {
        if (media.isEmpty()) { toast("Ku dar ugu yaraan hal sawir ama video."); return }
        scope.launch {
            try {
                stage = Stage.Working("Waxaan dhageysanayaa codka…")
                val currentVoice = voice
                val silences = if (currentVoice != null) tools.silences(Uri.parse(currentVoice.uri), currentVoice.durationMs) else emptyList()
                val brief = brief()
                var summary: String? = null
                val advice = if (online && brandKit.onlineAssistant) {
                    stage = Stage.Working("Claude ayaa qorshaynaya sheekada…")
                    try {
                        tools.advise(brandKit.claudeKey, brief, plannerMedia(), currentVoice?.durationMs).also { summary = it.summary.ifBlank { null } }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        summary = "Claude lama gaari karin (${failure.message}); qorshaha waxaa lagu sameeyay taleefanka."
                        null
                    }
                } else null
                stage = Stage.Working("Qorshaha ayaa la diyaarinayaa…")
                val plan = withContext(Dispatchers.Default) {
                    FikradoPlanner.plan(
                        brief, plannerMedia(),
                        voice = currentVoice?.let { PlannerSound(AssetId(it.id), it.name, it.durationMs) },
                        music = music?.let { PlannerSound(AssetId(it.id), it.name, it.durationMs) },
                        silences = silences,
                        advice = advice,
                    )
                }
                stage = Stage.Plan(plan, summary)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                stage = Stage.Home
                toast(failure.message ?: "Qorshaha lama samayn karo.")
            }
        }
    }

    fun approve(plan: EditPlan) {
        scope.launch {
            try {
                stage = Stage.Working("Kaararka Fikrado ayaa la sawirayaa…")
                val now = System.currentTimeMillis()
                val projectId = UUID.randomUUID().toString()
                val drafts = media.toList() + listOfNotNull(voice, music)
                val base = ProductionProject(
                    id = ProjectId(projectId),
                    name = plan.brief.openingQuestion.ifBlank { plan.brief.prompt }.ifBlank { plan.brief.template.title }.take(60),
                    profile = ProductionProfile.DOCUMENTARY,
                    settings = ProductionSettings(FikradoBrand.WIDTH, FikradoBrand.HEIGHT, 30),
                    scenes = emptyList(),
                    assets = drafts.map { draft ->
                        ProductionAsset(
                            id = AssetId(draft.id), kind = draft.kind, uri = draft.uri, displayName = draft.name,
                            mimeType = draft.mime, durationMs = if (draft.kind == AssetKind.IMAGE) null else draft.durationMs,
                        )
                    },
                    metadata = ProjectMetadata(createdAtEpochMs = now, modifiedAtEpochMs = now, description = plan.brief.prompt),
                )
                val folder = File(context.filesDir, "fikrado/projects/$projectId")
                val cards = withContext(Dispatchers.Default) {
                    plan.steps.filter { it.card != null }.associate { step ->
                        val file = brandKit.drawCard(requireNotNull(step.card), FikradoBrand.WIDTH, FikradoBrand.HEIGHT, File(folder, "${step.id}.png"))
                        step.id to ProductionAsset(
                            id = AssetId(UUID.randomUUID().toString()), kind = AssetKind.IMAGE,
                            uri = Uri.fromFile(file).toString(), displayName = "Fikrado · ${step.title}", mimeType = "image/png",
                        )
                    }
                }
                val project = FikradoAssembler.assemble(base, plan, cards) { UUID.randomUUID().toString() }
                onSaveProject(project)
                stage = Stage.Made(project)
                onExport(project)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                stage = Stage.Plan(plan, null)
                toast(failure.message ?: "Video-ga lama diyaarin karo.")
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        when (val current = stage) {
            is Stage.Working -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.cuscus.ffmpeggui.R.drawable.fikrado_logo_full),
                    contentDescription = "FIKRADO Studio",
                    modifier = Modifier.size(180.dp),
                )
                Spacer(Modifier.height(24.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.7f), color = Ember, trackColor = PanelLine)
                Spacer(Modifier.height(16.dp))
                Text(current.message, color = Sand, style = TextStyle(fontFamily = medium, fontSize = 15.sp))
            }
            is Stage.Plan -> PlanView(
                plan = current.plan,
                summary = current.summary,
                display = display, bold = bold, medium = medium,
                onApprove = { approve(current.plan) },
                onBack = { stage = Stage.Home },
            )
            is Stage.Made -> MadeView(
                project = current.project,
                exportState = exportState,
                display = display, medium = medium,
                onCancel = onCancelExport,
                onOpenVideo = onOpenVideo,
                onShareVideo = onShareVideo,
                onEdit = { onOpenProject(current.project) },
                onExportAgain = { onExport(current.project) },
                onNew = { onDismissExport(); stage = Stage.Home },
            )
            Stage.Home -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(com.cuscus.ffmpeggui.R.drawable.fikrado_splash_symbol),
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                        )
                        Text("FIKRADO Studio", color = Cream, style = TextStyle(fontFamily = display, fontSize = 22.sp), modifier = Modifier.weight(1f))
                        TextButton(onClick = { showSettings = true }) { Text("Brand Kit", color = Sand) }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Maxaan maanta tafatirnaa, ${brandKit.userName}?",
                            color = Cream,
                            style = TextStyle(fontFamily = display, fontSize = 30.sp, lineHeight = 34.sp),
                        )
                        Text(FikradoBrand.TAGLINE, color = Sand, style = TextStyle(fontFamily = italic, fontSize = 14.sp))
                    }
                }
                item {
                    BrandField(prompt, { prompt = it }, "Sheeg waxa aad rabto", "tusaale: Sheekada lacagta, ku bilow su'aal, xiddigaha 1971", medium, minLines = 2)
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("TEMPLATE", bold)
                        FikradoTemplate.entries.forEach { item ->
                            TemplateCard(item, selected = template == item, display = display, medium = medium) { template = item }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("MUUQAALLADA (${media.size})", bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        media.forEach { draft ->
                            Chip("${if (draft.kind == AssetKind.VIDEO) "▶" else "◼"} ${draft.name}", medium) { media.remove(draft) }
                        }
                        ActionChip("＋ Sawirro / video", bold) { mediaPicker.launch(arrayOf("image/*", "video/*")) }
                    }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("CODKA", bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val v = voice
                        if (v != null) Chip("🎙 ${v.name} · ${v.durationMs / 1000}s", medium) { voice = null }
                        else ActionChip("＋ Cod (voiceover)", bold) { voicePicker.launch(arrayOf("audio/*")) }
                        val m = music
                        if (m != null) Chip("♪ ${m.name}", medium) { music = null }
                        else ActionChip("＋ Muusig", bold) { musicPicker.launch(arrayOf("audio/*")) }
                    }
                    }
                }
                item {
                    BrandField(script, { script = it }, "Qoraalka codka (script)", "Ku dheji erayada codka: qoraal-hoosaadka kelmad-kelmad ayaa laga sameeyaa", medium, minLines = 4)
                }
                item { BrandField(sources, { sources = it }, "Ilaha (mid sadar kasta)", "tusaale: N. Ferguson, The Ascent of Money", medium, minLines = 1) }
                if (template.statCards) {
                    item { BrandField(stats, { stats = it }, "Tirooyinka (tiro | sharax)", "1971 | Dahabka laga gooyay doollarka", medium, minLines = 1) }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Caawiyaha Claude (online)", color = Cream, style = TextStyle(fontFamily = bold, fontSize = 15.sp))
                            Text(
                                if (brandKit.claudeKey.isBlank()) "Ku dar furaha Claude gudaha Brand Kit" else "Su'aalaha, ilaha iyo kala horreynta ayuu soo jeediyaa",
                                color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp),
                            )
                        }
                        Switch(
                            checked = online && brandKit.claudeKey.isNotBlank(),
                            enabled = brandKit.claudeKey.isNotBlank(),
                            onCheckedChange = { online = it; brandKit.onlineAssistant = it },
                        )
                    }
                }
                item {
                    Button(
                        onClick = ::makePlan,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Ember, contentColor = Ink),
                    ) { Text("Samee qorshaha tafatirka", style = TextStyle(fontFamily = bold, fontSize = 16.sp)) }
                }
                if (!brandKit.hasLogo) {
                    item {
                        Text(
                            "Logo-ga rasmiga ah weli lama darin: kaarka dhammaadka wuxuu muujinayaa tagline-ka keliya. Ku dar Brand Kit.",
                            color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp),
                        )
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("MASHAARIICDII HORE", bold, Modifier.weight(1f))
                        TextButton(onClick = onCreateBlank) { Text("＋ Mashruuc bannaan", color = Sand) }
                    }
                }
                items(projects, key = { it.id.value }) { project ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                            .clickable { onOpenProject(project) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(project.name, color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = bold, fontSize = 15.sp))
                            Text("${project.settings.width}×${project.settings.height} · ${project.assets.size} fayl", color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                        }
                        TextButton(onClick = { onDeleteProject(project) }) { Text("Tirtir", color = Color(0xFFE58C8C)) }
                    }
                }
            }
        }
    }

    if (showSettings) {
        BrandKitDialog(
            brandKit = brandKit,
            onPickLogo = { logoPicker.launch(arrayOf("image/png", "image/*")) },
            onDismiss = { showSettings = false; online = brandKit.onlineAssistant },
        )
    }
}

@Composable
private fun PlanView(
    plan: EditPlan,
    summary: String?,
    display: FontFamily,
    bold: FontFamily,
    medium: FontFamily,
    onApprove: () -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Dib", color = Sand) }
            Spacer(Modifier.weight(1f))
            Text(if (plan.assisted) "Claude + taleefan" else "Taleefanka", color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
        }
        Text("Qorshaha", color = Cream, style = TextStyle(fontFamily = display, fontSize = 30.sp))
        Text(
            "${plan.brief.template.title} · ${formatTime(plan.totalMs)} · ${plan.captions.size} kelmadood qoraal-hoosaad",
            color = Sand, style = TextStyle(fontFamily = medium, fontSize = 13.sp),
        )
        summary?.let { Text(it, color = Cream, style = TextStyle(fontFamily = medium, fontSize = 13.sp), modifier = Modifier.padding(top = 8.dp)) }
        plan.notes.forEach { Text("• $it", color = Ember, style = TextStyle(fontFamily = medium, fontSize = 12.sp), modifier = Modifier.padding(top = 4.dp)) }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(plan.steps, key = { it.id }) { step ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                        .border(1.dp, if (step.kind == StepKind.BEAT) PanelLine else Ember.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatTime(step.startMs), color = Ember, style = TextStyle(fontFamily = bold, fontSize = 13.sp), modifier = Modifier.width(48.dp))
                    Column(Modifier.weight(1f)) {
                        Text(step.title, color = Cream, style = TextStyle(fontFamily = bold, fontSize = 14.sp))
                        Text(step.detail, color = Sand, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                    }
                    Text("${"%.1f".format(step.durationMs / 1000f)}s", color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                }
            }
            if (plan.texts.isNotEmpty() || plan.sounds.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        plan.sounds.forEach { sound ->
                            Text("♪ ${sound.sound.name} · ${if (sound.role == FikradoPlanner.ROLE_VOICE) "cod" else "muusig ${Math.round(sound.volume * 100)}%"}", color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                        }
                        plan.texts.forEach { text ->
                            Text("✎ ${text.text}", color = Sand, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onApprove,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ember, contentColor = Ink),
        ) { Text("Ansixi qorshaha · samee video-ga", style = TextStyle(fontFamily = bold, fontSize = 16.sp)) }
    }
}

@Composable
private fun MadeView(
    project: ProductionProject,
    exportState: ProductionExportUiState?,
    display: FontFamily,
    medium: FontFamily,
    onCancel: () -> Unit,
    onOpenVideo: (String) -> Unit,
    onShareVideo: (String) -> Unit,
    onEdit: () -> Unit,
    onExportAgain: () -> Unit,
    onNew: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(project.name, color = Cream, style = TextStyle(fontFamily = display, fontSize = 28.sp, lineHeight = 32.sp))
        Spacer(Modifier.height(20.dp))
        when {
            exportState == null -> {
                Text("Dooro meesha video-ga lagu keydinayo si tafatirku u bilaabmo.", color = Sand, style = TextStyle(fontFamily = medium, fontSize = 14.sp))
                Spacer(Modifier.height(12.dp))
                Button(onClick = onExportAgain, colors = ButtonDefaults.buttonColors(containerColor = Ember, contentColor = Ink)) { Text("Keydi oo samee") }
            }
            exportState.active -> {
                val fraction = exportState.progress
                Text(
                    "Video-gaaga waa la tafatirayaa… ${fraction?.let { "${Math.round(it * 100)}%" }.orEmpty()}",
                    color = Cream, style = TextStyle(fontFamily = medium, fontSize = 16.sp),
                )
                Spacer(Modifier.height(12.dp))
                if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = Ember, trackColor = PanelLine)
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ember, trackColor = PanelLine)
                Spacer(Modifier.height(8.dp))
                Text("App-ka furan ku hay inta uu dhammaanayo.", color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                TextButton(onClick = onCancel) { Text("Jooji", color = Color(0xFFE58C8C)) }
            }
            exportState.phase == ProductionExportUiState.Phase.DONE -> {
                Text("✓ Video-gaagu waa diyaar", color = Ember, style = TextStyle(fontFamily = medium, fontSize = 18.sp))
                Spacer(Modifier.height(12.dp))
                val uri = exportState.outputUri
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (uri != null) {
                        Button(onClick = { onOpenVideo(uri) }, colors = ButtonDefaults.buttonColors(containerColor = Ember, contentColor = Ink)) { Text("Daawo") }
                        OutlinedButton(onClick = { onShareVideo(uri) }) { Text("La wadaag", color = Cream) }
                    }
                }
            }
            else -> {
                Text("Video-ga lama samayn karin", color = Color(0xFFE58C8C), style = TextStyle(fontFamily = medium, fontSize = 16.sp))
                Text(exportState.message.orEmpty(), color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
                TextButton(onClick = onExportAgain) { Text("Isku day mar kale", color = Cream) }
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onEdit) { Text("Fur tifaftiraha", color = Cream) }
            TextButton(onClick = onNew) { Text("Mid cusub", color = Sand) }
        }
    }
}

@Composable
private fun BrandKitDialog(brandKit: FikradoBrandKit, onPickLogo: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(brandKit.userName) }
    var key by remember { mutableStateOf(brandKit.claudeKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Brand Kit · Fikrado") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Magacaaga") }, singleLine = true)
                Text(if (brandKit.hasLogo) "✓ Logo-ga rasmiga ah waa la keydiyay" else "Logo-ga: dooro faylka PNG ee rasmiga ah (fikrado_logo_wide.png)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPickLogo) { Text(if (brandKit.hasLogo) "Beddel logo-ga" else "Dooro logo-ga") }
                    if (brandKit.hasLogo) TextButton(onClick = { brandKit.removeLogo() }) { Text("Ka saar") }
                }
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, singleLine = true,
                    label = { Text("Furaha Claude (API key)") },
                    placeholder = { Text("sk-ant-…") },
                )
                Text("Furaha wuxuu ku jiraa taleefankan oo keliya. Faylasha muuqaalka iyo codka taleefanka kama baxaan; Claude wuxuu helaa qoraalka iyo magacyada faylasha oo keliya.")
            }
        },
        confirmButton = {
            Button(onClick = {
                brandKit.userName = name.ifBlank { "Mahad" }
                brandKit.claudeKey = key
                if (key.isNotBlank()) brandKit.onlineAssistant = true
                onDismiss()
            }) { Text("Keydi") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Xir") } },
    )
}

@Composable
private fun TemplateCard(item: FikradoTemplate, selected: Boolean, display: FontFamily, medium: FontFamily, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
            .border(if (selected) 2.dp else 1.dp, if (selected) Ember else PanelLine, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (selected) Ember else PanelLine))
            Spacer(Modifier.width(8.dp))
            Text(item.title, color = Cream, style = TextStyle(fontFamily = display, fontSize = 18.sp))
        }
        Text(item.description, color = Sand, style = TextStyle(fontFamily = medium, fontSize = 12.sp))
    }
}

@Composable
private fun SectionLabel(text: String, bold: FontFamily, modifier: Modifier = Modifier) {
    Text(text, color = Sand, style = TextStyle(fontFamily = bold, fontSize = 12.sp, letterSpacing = 1.5.sp), modifier = modifier)
}

@Composable
private fun Chip(text: String, medium: FontFamily, onRemove: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(20.dp)).background(Panel).border(1.dp, PanelLine, RoundedCornerShape(20.dp))
            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = medium, fontSize = 13.sp), modifier = Modifier.padding(vertical = 6.dp))
        TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("✕", color = Sand) }
    }
}

@Composable
private fun ActionChip(text: String, bold: FontFamily, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(20.dp)).border(1.dp, Ember, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    ) { Text(text, color = Ember, style = TextStyle(fontFamily = bold, fontSize = 13.sp)) }
}

@Composable
private fun BrandField(value: String, onChange: (String) -> Unit, label: String, placeholder: String, medium: FontFamily, minLines: Int) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = { Text(placeholder, style = TextStyle(fontFamily = medium, fontSize = 13.sp)) },
        minLines = minLines,
        textStyle = TextStyle(fontFamily = medium, fontSize = 15.sp, color = Cream),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Cream, unfocusedTextColor = Cream,
            focusedBorderColor = Ember, unfocusedBorderColor = PanelLine,
            focusedLabelColor = Ember, unfocusedLabelColor = Sand,
            cursorColor = Ember, focusedPlaceholderColor = Sand.copy(alpha = 0.6f), unfocusedPlaceholderColor = Sand.copy(alpha = 0.6f),
        ),
    )
}

private fun fontFamily(context: Context, file: String): FontFamily =
    runCatching { FontFamily(Typeface.createFromAsset(context.assets, "fonts/fikrado/$file")) }.getOrDefault(FontFamily.Default)

private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/** Reads what the studio needs about a picked file; keeps the permission to read it later. */
private fun describe(context: Context, uri: Uri): Draft {
    val resolver = context.contentResolver
    runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    val name = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "fayl"
    val mime = resolver.getType(uri).orEmpty()
    val kind = when {
        mime.startsWith("video/") -> AssetKind.VIDEO
        mime.startsWith("image/") -> AssetKind.IMAGE
        mime.startsWith("audio/") -> AssetKind.AUDIO
        else -> when (name.substringAfterLast('.', "").lowercase()) {
            "mp4", "mov", "mkv", "webm", "3gp" -> AssetKind.VIDEO
            "jpg", "jpeg", "png", "webp", "heic", "heif" -> AssetKind.IMAGE
            "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac" -> AssetKind.AUDIO
            else -> throw IllegalArgumentException("\"$name\" ma aha sawir, video ama cod.")
        }
    }
    val duration = if (kind == AssetKind.IMAGE) 0L else {
        val retriever = MediaMetadataRetriever()
        val probed: Long? = try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        probed?.takeIf { it > 0L } ?: throw IllegalArgumentException("Dhererka \"$name\" lama akhrin karo.")
    }
    return Draft(UUID.randomUUID().toString(), uri.toString(), name, kind, duration, mime)
}
