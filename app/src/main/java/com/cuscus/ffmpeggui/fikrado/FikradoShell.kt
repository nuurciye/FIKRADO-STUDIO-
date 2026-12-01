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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    /** The inherited tools page (recording, blank canvas, command studio), until it is folded into Studio. */
    val allTools: () -> Unit,
)

/** FIKRADO Studio's frame: one bottom navigation over the six places. */
@Composable
fun FikradoShell(
    tab: ShellTab,
    onTab: (ShellTab) -> Unit,
    links: StudioLinks,
    productions: List<ProductionProject>,
    onOpenProduction: (ProductionProject) -> Unit,
    onDeleteProduction: (ProductionProject) -> Unit,
    onCreateBlankProduction: () -> Unit,
    onBrandKit: () -> Unit,
    onPickTemplate: (FikradoTemplate) -> Unit,
    home: @Composable () -> Unit,
) {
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
                ShellTab.PROJECTS -> ProjectsPage(links, productions, onOpenProduction, onDeleteProduction, onCreateBlankProduction)
                ShellTab.STUDIO -> StudioPage(links, productions, onOpenProduction, onCreateBlankProduction)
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
) {
    // One list: productions and editor projects, newest first.
    val rows = productions.map { project ->
        Triple(project.metadata.modifiedAtEpochMs ?: project.metadata.createdAtEpochMs ?: 0L, project as Any, "Production")
    } + links.editorProjects.map { card ->
        Triple(card.editedAtMs, card as Any, if (card.drawing) "SVG" else "Editor · ${card.format.name.lowercase()}")
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PageTitle("Projects", "${rows.size} mashruuc · dhammaantood taleefankan") }
                TextButton(onClick = onCreateBlank) { Text("＋ Cusub", color = Ember) }
            }
        }
        if (rows.isEmpty()) {
            item { Text("Weli mashruuc ma jiro. Ka bilow Home.", color = Sand) }
        }
        items(rows.sortedByDescending { it.first }, key = { row -> (row.second as? ProductionProject)?.let { "p:" + it.id.value } ?: ("e:" + (row.second as ProjectCard).id) }) { (time, item, kind) ->
            val name = (item as? ProductionProject)?.name ?: (item as ProjectCard).name
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                    .clickable {
                        if (item is ProductionProject) onOpenProduction(item) else links.openEditorProject(item as ProjectCard)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name, color = Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 15.sp))
                    Text(
                        kind + if (time > 0L) " · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(time)) else "",
                        color = Sand, style = TextStyle(fontSize = 12.sp),
                    )
                }
                if (item is ProjectCard) {
                    TextButton(onClick = { links.duplicateEditorProject(item) }) { Text("Nuqul", color = Sand) }
                }
                TextButton(onClick = {
                    if (item is ProductionProject) onDeleteProduction(item) else links.deleteEditorProject(item as ProjectCard)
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
private fun StudioPage(
    links: StudioLinks,
    productions: List<ProductionProject>,
    onOpenProduction: (ProductionProject) -> Unit,
    onCreateBlank: () -> Unit,
) {
    val latest = productions.maxByOrNull { it.metadata.modifiedAtEpochMs ?: 0L }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageTitle("Studio", "Hal studio, meelo shaqo oo kala duwan") }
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
        item { Tile("Qalab kale", "Duub kamarad, canvas bannaan, Command Studio, transcript") { links.allTools() } }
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
