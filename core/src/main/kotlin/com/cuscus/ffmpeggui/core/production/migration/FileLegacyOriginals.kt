package com.cuscus.ffmpeggui.core.production.migration

import com.cuscus.ffmpeggui.core.production.model.LegacyProjectKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The older documents where the app has always kept them, under [filesDir]:
 *
 *  - editor projects: `projects/<id>/project.json` (ProjectStore; media beside it in `media/`);
 *  - drawings: `drawings/<id>/drawing.svg`, with `name.txt` (SvgDrawingStore).
 *
 * Only reads. The folders, the media and the thumbnails stay where they are and
 * keep being used: migration moves no file.
 */
class FileLegacyOriginals(private val filesDir: File) : LegacyOriginals {

    override suspend fun list(): List<LegacyRef> = withContext(Dispatchers.IO) {
        val editors = File(filesDir, PROJECTS).listFiles()?.filter { File(it, PROJECT_JSON).isFile }.orEmpty()
            .map { LegacyRef(LegacyProjectKind.EDITOR, it.name, "$PROJECTS/${it.name}/$PROJECT_JSON") }
        val drawings = File(filesDir, DRAWINGS).listFiles()?.filter { File(it, DRAWING_SVG).isFile }.orEmpty()
            .map { LegacyRef(LegacyProjectKind.DRAWING, it.name, "$DRAWINGS/${it.name}/$DRAWING_SVG") }
        (editors + drawings).sortedBy { it.key }
    }

    override suspend fun read(ref: LegacyRef): LegacyDocument? = withContext(Dispatchers.IO) {
        val file = File(filesDir, ref.location)
        if (!file.isFile) return@withContext null
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return@withContext null
        }
        val attributes = when (ref.kind) {
            LegacyProjectKind.EDITOR -> emptyMap()
            LegacyProjectKind.DRAWING -> buildMap {
                File(file.parentFile, DRAWING_NAME).takeIf { it.isFile }?.readText(Charsets.UTF_8)?.let { put(LegacyDocumentConverter.ATTR_NAME, it) }
                file.lastModified().takeIf { it > 0L }?.let { put(LegacyDocumentConverter.ATTR_MODIFIED_MS, it.toString()) }
            }
        }
        LegacyDocument(ref, text, attributes)
    }

    /** True when [kind] document [id] still has its original file (not migrated, failed or rolled back). */
    fun exists(kind: LegacyProjectKind, id: String): Boolean = File(filesDir, location(kind, id)).isFile

    companion object {
        const val PROJECTS = "projects"
        const val PROJECT_JSON = "project.json"
        const val DRAWINGS = "drawings"
        const val DRAWING_SVG = "drawing.svg"
        const val DRAWING_NAME = "name.txt"

        fun location(kind: LegacyProjectKind, id: String): String = when (kind) {
            LegacyProjectKind.EDITOR -> "$PROJECTS/$id/$PROJECT_JSON"
            LegacyProjectKind.DRAWING -> "$DRAWINGS/$id/$DRAWING_SVG"
        }
    }
}
