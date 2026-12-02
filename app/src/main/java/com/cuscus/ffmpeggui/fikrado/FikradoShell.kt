package com.cuscus.ffmpeggui.fikrado

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuscus.ffmpeggui.core.fikrado.projects.CatalogEntry
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectCatalog
import com.cuscus.ffmpeggui.core.fikrado.projects.ProjectKind
import com.cuscus.ffmpeggui.core.production.migration.MigrationRecord
import com.cuscus.ffmpeggui.core.production.migration.MigrationState
import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoBrand
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoTemplate
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.projects.ProjectCard
import java.text.DateFormat
import java.util.Date

private val Ink = Color(FikradoBrand.INK.toInt())
private val Cream = Color(FikradoBrand.CREAM.toInt())
private val Ember = Color(FikradoBrand.EMBER.toInt())
private val Sand = Color(FikradoBrand.SAND.toInt())
private val Panel = Color(0xFF18203A)
private val PanelLine = Color(0xFF2B3452)

/** The six places of FIKRADO Studio. */
enum class ShellTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    PROJECTS("Projects", Icons.Rounded.Folder),
    STUDIO("Studio", Icons.Rounded.Movie),
    LIBRARY("Library", Icons.Rounded.PhotoLibrary),
    TEMPLATES("Templates", Icons.Rounded.AutoAwesome),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

/**
 * What the studio's screens reach in the rest of the app: the editor's projects and
 * drawings, and the workspaces that open on a file (the video, audio and picture
 * editors, the SVG editor, the compressor, the AI check, the command studio).
 */
class StudioLinks(
    val editorProjects: List<ProjectCard>,
    val openEditorProject: (ProjectCard) -> Unit,
    val duplicateEditorProject: (ProjectCard) -> Unit,
    val deleteEditorProject: (ProjectCard) -> Unit,
    /** Picks a video, sound or picture and opens it in its editor. */
    val openMediaFile: () -> Unit,
    val newDrawing: () -> Unit,
    val editDrawingFile: () -> Unit,
    val compress: () -> Unit,
    val aiCheck: () -> Unit,
    val settings: () -> Unit,
    val smartSettings: () -> Unit,
    val about: () -> Unit,
)

/** FIKRADO Studio's frame: one bottom navigation over the six places. */
@Composable
fun FikradoShell(
    tab: ShellTab,
    onTab: (ShellTab) -> Unit,
    links: StudioLinks,
    productions: List<ProductionProject>,
    /** The session's open project (an editor project or drawing while the shell shows). */
    activeProject: com.cuscus.ffmpeggui.core.fikrado.workspace.ActiveProject?,
    onOpenProduction: (ProductionProject) -> Unit,
    onDeleteProduction: (ProductionProject) -> Unit,
    onCreateBlankProduction: () -> Unit,
    onBrandKit: () -> Unit,
    onPickTemplate: (FikradoTemplate) -> Unit,
    /** The Studio's "Files & tools" workspace (open a file, record, blank canvas, command studio, recent files). */
    toolsPage: @Composable (goHome: () -> Unit) -> Unit,
    /** The migration journal (ProjectDocuments.migration): failures and conflicts are shown on the Projects page. */
    migration: Map<String, MigrationRecord> = emptyMap(),
    onRetryMigration: (LegacyProjectKind, String) -> Unit = { _, _ -> },
    onRollbackMigration: (LegacyProjectKind, String) -> Unit = { _, _ -> },
    /** The one export queue (FikradoEngine.jobs): production renders and editor exports. */
    exportQueue: List<com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot> = emptyList(),
    onCancelJob: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit = {},
    onRetryJob: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit = {},
    home: @Composable () -> Unit,
) {
    var studioTools by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Scaffold(
        containerColor = Ink,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B1122)) {
                ShellTab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { if (item == ShellTab.SETTINGS) links.settings() else onTab(item) },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Ink, selectedTextColor = Ember, indicatorColor = Ember,
                            unselectedIconColor = Sand, unselectedTextColor = Sand,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(Ink)) {
            when (tab) {
                ShellTab.HOME, ShellTab.SETTINGS -> home()
                ShellTab.PROJECTS -> ProjectsPage(
                    links, productions, onOpenProduction, onDeleteProduction, onCreateBlankProduction,
                    migration, onRetryMigration, onRollbackMigration,
                )
                ShellTab.STUDIO -> Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SubTab("Workspaces", selected = !studioTools) { studioTools = false }
                        SubTab("Files & tools", selected = studioTools) { studioTools = true }
                    }
                    Box(Modifier.weight(1f)) {
                        if (studioTools) toolsPage { onTab(ShellTab.HOME) }
                        else StudioPage(
                            links, productions, activeProject, onOpenProduction, onCreateBlankProduction,
                            exportQueue, onCancelJob, onRetryJob,
                        ) { studioTools = true }
                    }
                }
                ShellTab.LIBRARY -> LibraryPage(links, onBrandKit)
                ShellTab.TEMPLATES -> TemplatesPage(onPickTemplate)
            }
        }
    }
}

@Composable
private fun PageTitle(title: String, subtitle: String) {
    Column(Modifier.padding(top = 8.dp, bottom = 6.dp)) {
        Text(title, color = Cream, style = TextStyle(fontSize = 28.sp, lineHeight = 32.sp))
        Text(subtitle, color = Sand, style = TextStyle(fontSize = 13.sp))
    }
}

@Composable
private fun ProjectsPage(
    links: StudioLinks,
    productions: List<ProductionProject>,
    onOpenProduction: (ProductionProject) -> Unit,
    onDeleteProduction: (ProductionProject) -> Unit,
    onCreateBlank: () -> Unit,
    migration: Map<String, MigrationRecord>,
    onRetryMigration: (LegacyProjectKind, String) -> Unit,
    onRollbackMigration: (LegacyProjectKind, String) -> Unit,
) {
    // Older projects that are not canonical: shown with why, never hidden, and can be tried again.
    val problems = migration.values.filter {
        it.state == MigrationState.FAILED || it.state == MigrationState.CONFLICT || it.state == MigrationState.ROLLED_BACK
    }.sortedBy { it.key }
    val canonicalWithOriginal = productions.filter { !it.legacySource?.originalLocation.isNullOrBlank() }
        .associateBy { ProjectCatalog.key(ProjectCatalog.kindOf(it), it.id.value) }
    var confirmRollback by remember { mutableStateOf<CatalogEntry?>(null) }
    confirmRollback?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmRollback = null },
            title = { Text("Ku noqo faylka asalka ah?") },
            text = {
                Text(
                    "\"${entry.name}\" waxa uu mar kale ka furmi doonaa faylkiisii asalka ahaa. " +
                        "Nuqulka hadda (iyo wixii la beddelay tan iyo markii la guuray) lama tirtirayo: " +
                        "waxa lagu kaydinayaa galka soo-celinta, mashruucana mar kale ayaa la guurin karaa.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRollbackMigration(if (entry.kind == ProjectKind.DRAWING) LegacyProjectKind.DRAWING else LegacyProjectKind.EDITOR, entry.id)
                    confirmRollback = null
                }) { Text("Ku noqo asalka", color = Ember) }
            },
            dismissButton = { TextButton(onClick = { confirmRollback = null }) { Text("Jooji", color = Sand) } },
        )
    }
    // The one project list (ProjectCatalog): every canonical project (productions, editor
    // projects and drawings, see ProjectDocuments), and what the older readers still list
    // (projects whose migration failed or was rolled back), each once.
    val cardsByKey = links.editorProjects.associateBy { card ->
        ProjectCatalog.key(if (card.drawing) ProjectKind.DRAWING else ProjectKind.EDITOR, card.id)
    }
    val productionsByKey = productions.filter { it.legacySource == null }
        .associateBy { ProjectCatalog.key(ProjectKind.PRODUCTION, it.id.value) }
    val entries = ProjectCatalog.entries(
        productions,
        links.editorProjects.map { card ->
            CatalogEntry(
                kind = if (card.drawing) ProjectKind.DRAWING else ProjectKind.EDITOR,
                id = card.id,
                name = card.name,
                editedAtMs = card.editedAtMs,
                detail = if (card.drawing) "SVG drawing" else "Editor · ${card.format.name.lowercase()}",
            )
        },
    )
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PageTitle("Projects", "${entries.size} mashruuc · dhammaantood taleefankan") }
                TextButton(onClick = onCreateBlank) { Text("＋ Cusub", color = Ember) }
            }
        }
        if (entries.isEmpty()) {
            item { Text("Weli mashruuc ma jiro. Ka bilow Home.", color = Sand) }
        }
        if (problems.isNotEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                        .border(1.dp, Color(0xFFE58C8C), RoundedCornerShape(14.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("${problems.size} mashruuc weli kama furmaan qaabka cusub", color = Cream, style = TextStyle(fontSize = 15.sp))
                    Text("Way furmayaan sidii hore (faylkooda asalka ah), waxna lagama tirtirin.", color = Sand, style = TextStyle(fontSize = 12.sp))
                    problems.forEach { record ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    (if (record.kind == LegacyProjectKind.DRAWING) "Sawir · " else "Editor · ") + record.id.take(8) + " · " +
                                        when (record.state) {
                                            MigrationState.FAILED -> "guuritaan fashilmay"
                                            MigrationState.CONFLICT -> "isku dhac"
                                            else -> "asalka ayuu ku jiraa"
                                        },
                                    color = Cream, style = TextStyle(fontSize = 13.sp),
                                )
                                record.message?.let { Text(it, color = Sand, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 11.sp)) }
                            }
                            TextButton(onClick = { onRetryMigration(record.kind, record.id) }) { Text("Isku day", color = Ember) }
                        }
                    }
                }
            }
        }
        items(entries, key = { it.key }) { entry ->
            val production = productionsByKey[entry.key]
            val card = cardsByKey[entry.key]
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                    .clickable {
                        if (production != null) onOpenProduction(production) else if (card != null) links.openEditorProject(card)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 15.sp))
                    Text(
                        entry.detail + if (entry.editedAtMs > 0L) " · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.editedAtMs)) else "",
                        color = Sand, style = TextStyle(fontSize = 12.sp),
                    )
                }
                if (card != null) {
                    TextButton(onClick = { links.duplicateEditorProject(card) }) { Text("Nuqul", color = Sand) }
                }
                if (entry.key in canonicalWithOriginal) {
                    TextButton(onClick = { confirmRollback = entry }) { Text("Asal", color = Sand) }
                }
                TextButton(onClick = {
                    if (production != null) onDeleteProduction(production) else if (card != null) links.deleteEditorProject(card)
                }) { Text("Tirtir", color = Color(0xFFE58C8C)) }
            }
        }
    }
}

@Composable
private fun Tile(title: String, detail: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
            .border(1.dp, PanelLine, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(Ember))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Cream, style = TextStyle(fontSize = 16.sp))
        }
        Text(detail, color = Sand, style = TextStyle(fontSize = 12.sp))
    }
}

@Composable
private fun SubTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(20.dp)).background(if (selected) Ember else Panel)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) { Text(label, color = if (selected) Ink else Sand, style = TextStyle(fontSize = 14.sp)) }
}

@Composable
private fun StudioPage(
    links: StudioLinks,
    productions: List<ProductionProject>,
    activeProject: com.cuscus.ffmpeggui.core.fikrado.workspace.ActiveProject?,
    onOpenProduction: (ProductionProject) -> Unit,
    onCreateBlank: () -> Unit,
    exportQueue: List<com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot>,
    onCancelJob: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit,
    onRetryJob: (com.cuscus.ffmpeggui.core.production.render.RenderJobId) -> Unit,
    onFilesAndTools: () -> Unit,
) {
    val latest = productions.filter { it.legacySource == null }.maxByOrNull { it.metadata.modifiedAtEpochMs ?: 0L }
    // The open editor project (the session's), continued in its editor.
    val openCard = activeProject?.takeIf { it.kind != ProjectKind.PRODUCTION }?.let { open -> links.editorProjects.firstOrNull { it.id == open.id } }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageTitle("Studio", "Hal studio, meelo shaqo oo kala duwan") }
        if (exportQueue.isNotEmpty()) item { ExportQueueList(exportQueue, onCancelJob, onRetryJob, limit = 4) }
        if (openCard != null) {
            item { Tile("Mashruuca furan: ${openCard.name}", "Sii wad tafatirka (Video · Effects · Audio · Typography · Render)") { links.openEditorProject(openCard) } }
        }
        item {
            Tile("Scene Studio", latest?.let { "Sii wad: ${it.name}" } ?: "Sheeko cusub: muuqaallo, cod, qoraal") {
                if (latest != null) onOpenProduction(latest) else onCreateBlank()
            }
        }
        item { Tile("Video Editor", "Timeline, transitions, keyframes, overlays, effects, GIF") { links.openMediaFile() } }
        item { Tile("Audio Studio", "Waveform, EQ, compressor, reverb, stems, loudness, tags") { links.openMediaFile() } }
        item { Tile("Effects & Pictures", "Photo editor, filters, cut-out, magic eraser, HDR, stickers") { links.openMediaFile() } }
        item { Tile("Motion Graphics · SVG", "Shapes, gradients, curves, layers — drawing cusub") { links.newDrawing() } }
        item { Tile("SVG fayl fur", "Wax ka beddel sawir SVG ah") { links.editDrawingFile() } }
        item { Tile("Render Studio · Compress", "Fayl ka dhig mid yar, tayo la doortay") { links.compress() } }
        item { Tile("AI check", "Calaamadaha AI ee sawir, cod ama video") { links.aiCheck() } }
        item { Tile("Files & tools", "Fur fayl, duub kamarad, canvas bannaan, Command Studio, faylashii dhowaa") { onFilesAndTools() } }
    }
}

@Composable
private fun LibraryPage(links: StudioLinks, onBrandKit: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageTitle("Library", "Brand-ka, fartaha iyo moodellada AI") }
        item { Tile("Brand Kit", "Logo-ga rasmiga ah, magacaaga, furaha Claude") { onBrandKit() } }
        item { Tile("Fonts", "Fraunces Black · Fraunces SemiBold Italic · Inter Bold/SemiBold/Medium (SIL OFL)") { onBrandKit() } }
        item { Tile("Smart models", "Qoraal-hoosaad, cut-out, stems, dubbing, magic eraser") { links.smartSettings() } }
        item { Tile("About & licences", "FIKRADO Studio, FFmpeg GUI, FFmpeg iyo liisamada kale") { links.about() } }
    }
}

@Composable
private fun TemplatesPage(onPick: (FikradoTemplate) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageTitle("Templates", "Dooro qaab, kadib Home ku samee video-ga") }
        items(FikradoTemplate.entries.toList(), key = { it.name }) { template ->
            Tile(template.title, template.description) { onPick(template) }
        }
        item { Spacer(Modifier.height(4.dp)) }
    }
}
