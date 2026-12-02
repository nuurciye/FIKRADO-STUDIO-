package com.cuscus.ffmpeggui.core.engine

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The output files FFmpeg is writing right now (Phase F). ConversionEngine notes
 * an output before FFmpeg starts writing it and forgets it once it is complete or
 * removed. A file still noted when the app starts again was being written when the
 * process died: it is incomplete and is removed ([FileInFlightOutputs.purgeAbandoned]),
 * so a half-written file is never shown as an export.
 */
interface InFlightOutputs {
    fun begin(path: String)
    fun end(path: String)

    companion object {
        val NONE: InFlightOutputs = object : InFlightOutputs {
            override fun begin(path: String) = Unit
            override fun end(path: String) = Unit
        }
    }
}

/**
 * [InFlightOutputs] kept in one small text file (one path a line, replaced
 * atomically). Only files inside [allowedRoots] are ever removed.
 */
class FileInFlightOutputs(
    private val file: File,
    private val allowedRoots: () -> List<File>,
) : InFlightOutputs {
    private val lock = Any()
    private val paths = LinkedHashSet<String>()
    private var loaded = false

    override fun begin(path: String) = synchronized(lock) {
        load()
        if (paths.add(path)) write()
    }

    override fun end(path: String) = synchronized(lock) {
        load()
        if (paths.remove(path)) write()
    }

    /** What is noted now (for tests and reports). */
    fun current(): List<String> = synchronized(lock) { load(); paths.toList() }

    /**
     * Removes every output still noted (left by a process that died while FFmpeg
     * wrote it) and forgets them. Call once at start, before any export runs.
     * Returns the files removed.
     */
    fun purgeAbandoned(): List<String> = synchronized(lock) {
        load()
        val roots = allowedRoots().map { it.canonicalFile }
        val removed = paths.filter { path ->
            val target = File(path)
            val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return@filter false
            val inside = roots.any { root -> canonical.path.startsWith(root.path + File.separator) }
            inside && target.isFile && target.delete()
        }
        paths.clear()
        write()
        removed
    }

    private fun load() {
        if (loaded) return
        loaded = true
        if (file.isFile) runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
            .filter { it.isNotBlank() }.forEach { paths += it }
    }

    private fun write() {
        val dir = file.parentFile
        if (dir != null && !dir.exists() && !dir.mkdirs()) throw IOException("Could not create $dir")
        val temporary = File(dir, ".${file.name}.part")
        temporary.writeText(paths.joinToString("\n", postfix = if (paths.isEmpty()) "" else "\n"), Charsets.UTF_8)
        try {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
