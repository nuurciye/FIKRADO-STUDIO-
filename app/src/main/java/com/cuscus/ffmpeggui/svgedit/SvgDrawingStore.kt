package com.cuscus.ffmpeggui.svgedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import com.cuscus.ffmpeggui.core.model.OutputFormat
import com.cuscus.ffmpeggui.core.vector.svg.SvgDocument
import com.cuscus.ffmpeggui.core.vector.svg.nodeCount
import com.cuscus.ffmpeggui.projects.ProjectCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.cuscus.ffmpeggui.core.production.migration.LegacyDocumentConverter
import com.cuscus.ffmpeggui.core.production.migration.ProjectDocuments
import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import java.io.File
import java.util.UUID

/*
 * The SVG editor's drawings, kept like the recent projects so that they show
 * under "Continue editing" on the home screen: each in the app's private
 * storage (`files/drawings/<id>/`), never leaving the phone, with
 *
 *  - `drawing.svg`: the drawing as the editor writes it;
 *  - `name.txt`: its name;
 *  - `thumb.png`: a small picture of it, for the home screen.
 *
 * Its time is the SVG file's own. Written one at a time, off the main thread,
 * in the order asked.
 *
 * Since Phase D a drawing's SVG and name are owned by its canonical
 * ProductionProject ([documents], see ProjectDocuments). `drawing.svg` and
 * `name.txt` are its original: kept untouched once migrated, and still used the
 * old way for a drawing whose migration failed. The folder keeps the thumbnail.
 */
class SvgDrawingStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val root: File get() = File(appContext.filesDir, ROOT)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work = Channel<() -> Unit>(Channel.UNLIMITED)
    private val deleted = HashSet<String>()

    private val _cards = MutableStateFlow<List<ProjectCard>>(emptyList())

    /** The drawings as cards of the recent projects, most recently edited first. */
    val cards: StateFlow<List<ProjectCard>> = _cards.asStateFlow()

    init {
        scope.launch {
            for (job in work) {
                try {
                    job()
                } catch (e: Exception) {
                    Log.w(TAG, "Drawing task failed", e)
                }
            }
        }
        enqueue { publish() }
    }

    private fun enqueue(job: () -> Unit) {
        work.trySend(job)
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun refresh() = enqueue { publish() }

    /** Keeps [doc] as the drawing [id] named [name] (its picture made again). */
    fun save(id: String, name: String, doc: SvgDocument) = enqueue {
        if (id in deleted) return@enqueue
        val dir = File(root, safe(id)).apply { mkdirs() }
        // The picture first: the drawing's time is what the home screen shows.
        thumbnail(doc)?.let { bitmap ->
            File(dir, THUMB).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        write(safe(id), name, doc.write())
        publish()
    }

    /** Saves into the canonical project; only a drawing not migrated yet is written the old way. */
    private fun write(id: String, name: String, text: String) {
        val dir = File(root, id).apply { mkdirs() }
        val owner = documents
        if (owner == null) {
            writeOriginal(dir, name, text)
            return
        }
        runBlocking {
            owner.saveDocument(
                LegacyProjectKind.DRAWING,
                id,
                text,
                attributes = mapOf(
                    LegacyDocumentConverter.ATTR_NAME to name,
                    LegacyDocumentConverter.ATTR_MODIFIED_MS to System.currentTimeMillis().toString(),
                ),
                originalExists = { File(dir, SVG).isFile },
                writeOriginal = { writeOriginal(dir, name, text) },
            )
        }
    }

    private fun writeOriginal(dir: File, name: String, text: String) {
        File(dir, NAME).writeText(name)
        val tmp = File(dir, "$SVG.tmp")
        tmp.writeText(text)
        tmp.renameTo(File(dir, SVG))
    }

    /** The canonical project of drawing [id], or null (not migrated: read from `drawing.svg`). */
    private fun canonical(id: String): ProductionProject? = documents?.let { owner ->
        runBlocking {
            runCatching { owner.project(id) }.getOrNull()?.takeIf { it.legacySource?.kind == LegacyProjectKind.DRAWING }
        }
    }

    /** The drawing [id] and its name; null when it cannot be read. */
    fun load(id: String): Pair<SvgDocument, String>? {
        canonical(safe(id))?.let { project ->
            return runCatching { SvgDocument.parse(project.legacySource!!.document) to project.name }
                .onFailure { Log.w(TAG, "Unreadable drawing $id", it) }.getOrNull()
        }
        val dir = File(root, safe(id))
        return runCatching {
            SvgDocument.parse(File(dir, SVG).readText()) to (File(dir, NAME).takeIf { it.isFile }?.readText() ?: "drawing")
        }.onFailure { Log.w(TAG, "Unreadable drawing $id", it) }.getOrNull()
    }

    fun delete(id: String) = enqueue {
        deleted += id
        forget(safe(id))
        File(root, safe(id)).deleteRecursively()
        publish()
    }

    private fun forget(id: String) {
        val owner = documents ?: return
        runBlocking { runCatching { owner.delete(id, LegacyProjectKind.DRAWING) }.onFailure { Log.w(TAG, "Could not delete drawing $id", it) } }
    }

    /** A copy of the drawing [id], named as [copyName] says from its name. */
    fun duplicate(id: String, copyName: (String) -> String) = enqueue {
        val (doc, name) = load(id) ?: return@enqueue
        val copyId = safe(newId())
        val to = File(root, copyId).apply { mkdirs() }
        File(File(root, safe(id)), THUMB).takeIf { it.isFile }?.copyTo(File(to, THUMB))
        write(copyId, copyName(name), doc.write())
        publish()
    }

    /** Only the [limit] most recently edited drawings are kept. */
    fun keepAtMost(limit: Int) = enqueue {
        entries().drop(limit.coerceAtLeast(0)).forEach { (id, _) ->
            forget(id)
            File(root, id).deleteRecursively()
        }
        publish()
    }

    /** Every drawing (id to its card), canonical or not migrated, newest first. */
    private fun entries(): List<Pair<String, ProjectCard>> {
        val canonical = documents?.let { owner -> runBlocking { runCatching { owner.all(LegacyProjectKind.DRAWING) }.getOrDefault(emptyList()) } }
            .orEmpty().associateBy { it.id.value }
        val dirs = root.listFiles()?.filter { it.isDirectory }.orEmpty().associateBy { it.name }
        val ids = (canonical.keys + dirs.filter { (_, dir) -> File(dir, SVG).isFile }.keys).toSet()
        return ids.mapNotNull { id ->
            val dir = File(root, id)
            val thumb = File(dir, THUMB).takeIf { it.isFile }
            val project = canonical[id]
            val text = project?.legacySource?.document ?: runCatching { File(dir, SVG).readText() }.getOrNull() ?: return@mapNotNull null
            val nodes = runCatching { SvgDocument.parse(text).nodeCount }.getOrDefault(0)
            id to ProjectCard(
                id = id,
                name = project?.name ?: File(dir, NAME).takeIf { it.isFile }?.readText()?.ifBlank { null } ?: "drawing",
                format = OutputFormat.SVG,
                editedAtMs = project?.metadata?.modifiedAtEpochMs ?: File(dir, SVG).lastModified(),
                thumbnail = thumb?.absolutePath,
                thumbnailStamp = thumb?.lastModified() ?: 0L,
                clips = nodes,
                durationMs = 0L,
                missingFiles = 0,
                copiedFiles = 0,
                bytes = (dir.listFiles()?.sumOf { it.length() } ?: 0L) + text.length,
                lastExport = null,
                drawing = true,
            )
        }.sortedByDescending { it.second.editedAtMs }
    }

    private fun publish() {
        _cards.value = entries().map { it.second }
    }

    /** [doc] drawn at most [THUMB_SIDE] px on its longer side, on white where it is transparent. */
    private fun thumbnail(doc: SvgDocument): Bitmap? = runCatching {
        val scale = minOf(1.0, THUMB_SIDE / maxOf(doc.width, doc.height, 1.0))
        val w = (doc.width * scale).toInt().coerceAtLeast(1)
        val h = (doc.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.scale(scale.toFloat(), scale.toFloat())
        SvgRenderer().draw(canvas, doc)
        bitmap
    }.getOrNull()

    private fun safe(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    companion object {
        private const val TAG = "SvgDrawingStore"
        private const val ROOT = "drawings"
        private const val SVG = "drawing.svg"
        private const val NAME = "name.txt"
        private const val THUMB = "thumb.png"
        private const val THUMB_SIDE = 480.0

        @Volatile
        private var instance: SvgDrawingStore? = null

        /** The owner of every project document (set once by the AppContainer, before the first drawing is opened). */
        @Volatile
        var documents: ProjectDocuments? = null

        /** The one store of the app. */
        fun get(context: Context): SvgDrawingStore =
            instance ?: synchronized(this) { instance ?: SvgDrawingStore(context).also { instance = it } }
    }
}
