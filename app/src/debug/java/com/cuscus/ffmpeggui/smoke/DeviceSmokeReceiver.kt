package com.cuscus.ffmpeggui.smoke

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.cuscus.ffmpeggui.FfmpegGuiApp
import com.cuscus.ffmpeggui.core.engine.ConversionJob
import com.cuscus.ffmpeggui.core.engine.ConversionOutcome
import com.cuscus.ffmpeggui.core.engine.FailureReason
import com.cuscus.ffmpeggui.core.engine.MediaSources
import com.cuscus.ffmpeggui.core.engine.NamedSource
import com.cuscus.ffmpeggui.core.model.ConversionRequest
import com.cuscus.ffmpeggui.core.model.OutputFormat
import com.cuscus.ffmpeggui.core.model.SourceInfo
import com.cuscus.ffmpeggui.core.production.model.*
import com.cuscus.ffmpeggui.core.production.render.RenderJobId
import com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot
import com.cuscus.ffmpeggui.core.production.render.RenderJobStatus
import com.cuscus.ffmpeggui.svgedit.SvgDrawingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Debug-only device smoke harness (see scripts/device-smoke.sh). Actions:
 *
 *  - PROJECTS: opens every project through the app's own stores (ProjectStore,
 *    SvgDrawingStore → ProjectDocuments) and reports what each reads back.
 *  - QUEUE: a real editor export and real production renders of files/../cache/smoke/input.mp4
 *    through the one export queue: progress, duplicate refusal, several queued jobs,
 *    cancel and retry; outputs, sizes and timings.
 *  - LONG: queues a long production render and an editor export, then returns
 *    (the script kills the process while they run).
 *  - AFTER: after a restart, reports what the queue restored and waits for the
 *    re-queued render.
 *
 * Results go to files/smoke/<action>.json and to logcat (tag FikradoSmoke).
 */
class DeviceSmokeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.getStringExtra("action") ?: return
        val app = context.applicationContext as FfmpegGuiApp
        scope.launch {
            val result = JSONObject().put("action", action)
            val started = SystemClock.elapsedRealtime()
            try {
                when (action) {
                    "PROJECTS" -> projects(app, result)
                    "QUEUE" -> queue(app, result)
                    "LONG" -> long(app, result)
                    "AFTER" -> after(app, result, intent.getStringExtra("inFlight").orEmpty().split('|').filter { it.isNotBlank() })
                    "START_BG" -> start(app, result, "background")
                    "START_NOTIFY" -> start(app, result, "notify")
                    "STATUS" -> status(app, result)
                    // Sends the notification's own Cancel action (the same PendingIntent its button sends).
                    "NOTIFY_CANCEL" -> {
                        val engine = app.container.fikradoEngine
                        val sentAt = SystemClock.elapsedRealtime()
                        com.cuscus.ffmpeggui.export.ExportService.cancelIntent(app).send()
                        // The service gets the action on the main thread; under a full CPU that can take a moment.
                        val viaIntent = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                            engine.jobs.first { jobs -> jobs.none { it.status == RenderJobStatus.RUNNING } }
                        }
                        result.put("viaPendingIntent", viaIntent != null).put("cancelTookMs", SystemClock.elapsedRealtime() - sentAt)
                        if (viaIntent == null) {
                            // Diagnosis: the notifier's own cancel, as the service calls it.
                            (app.container.exportNotifier as com.cuscus.ffmpeggui.export.AndroidExportNotifier).cancelRequested()
                            val direct = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                                engine.jobs.first { jobs -> jobs.none { it.status == RenderJobStatus.RUNNING } }
                            }
                            result.put("viaNotifier", direct != null)
                        }
                        status(app, result)
                    }
                        result.put("cancelTookMs", SystemClock.elapsedRealtime() - sentAt).put("endedJobs", ended.size)
                        status(app, result)
                    }
                }
                result.put("ok", true)
            } catch (e: Throwable) {
                Log.e(TAG, "Smoke $action failed", e)
                result.put("ok", false).put("error", e.toString())
            }
            result.put("elapsedMs", SystemClock.elapsedRealtime() - started)
            result.put("javaHeapUsedKb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024)
            result.put("nativeHeapKb", Debug.getNativeHeapAllocatedSize() / 1024)
            val dir = File(app.filesDir, "smoke").apply { mkdirs() }
            File(dir, "$action.json").writeText(result.toString(2))
            Log.i(TAG, "SMOKE_DONE $action ${result.optBoolean("ok")}")
        }
    }

    private suspend fun projects(app: FfmpegGuiApp, out: JSONObject) {
        val c = app.container
        val docs = c.projectDocuments
        out.put("migration", JSONArray().apply {
            docs.migrate().outcomes.forEach { put(JSONObject().put("key", it.ref.key).put("state", it.state.name).put("changed", it.changed).put("message", it.message)) }
        })
        val canonical = docs.all()
        out.put("canonical", JSONArray().apply {
            canonical.forEach { p ->
                put(JSONObject().put("id", p.id.value).put("name", p.name).put("kind", p.legacySource?.kind?.name ?: "PRODUCTION")
                    .put("assets", p.assets.size).put("verbatimChars", p.legacySource?.document?.length ?: 0))
            }
        })
        val editors = File(app.filesDir, "projects").listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
        out.put("editorOpened", JSONArray().apply {
            editors.sorted().forEach { id ->
                val saved = c.projectStore.loadWhenSaved(id)
                put(JSONObject().put("id", id).put("opened", saved != null)
                    .put("name", saved?.name).put("format", saved?.format?.name)
                    .put("sources", saved?.settings?.sources?.size ?: -1)
                    .put("sourceUris", JSONArray(saved?.settings?.sources?.map { it.uri.toString() }.orEmpty()))
                    .put("sounds", saved?.settings?.audioClips?.size ?: -1)
                    .put("lastExport", saved?.lastExport))
            }
        })
        val drawings = File(app.filesDir, "drawings").listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
        out.put("drawingOpened", JSONArray().apply {
            drawings.sorted().forEach { id ->
                val loaded = SvgDrawingStore.get(app).load(id)
                put(JSONObject().put("id", id).put("opened", loaded != null).put("name", loaded?.second))
            }
        })
    }

    private fun input(app: FfmpegGuiApp): Uri {
        val file = File(app.cacheDir, "smoke/input.mp4")
        require(file.isFile) { "push cache/smoke/input.mp4 first" }
        return FileProvider.getUriForFile(app, "${app.packageName}.provider", file)
    }

    private fun mediaStoreTarget(app: FfmpegGuiApp, name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FIKRADO-smoke")
        }
        return requireNotNull(app.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)) { "MediaStore insert failed" }
    }

    private fun size(app: FfmpegGuiApp, uri: String): Long = runCatching {
        if (uri.startsWith("/")) File(uri).length()
        else app.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { it.statSize } ?: -1L
    }.getOrDefault(-1L)

    private fun story(source: Uri, id: String, durationMs: Long) = ProductionProject(
        id = ProjectId(id), name = "Smoke $id", profile = ProductionProfile.DOCUMENTARY,
        settings = ProductionSettings(1080, 1920, 30),
        assets = listOf(ProductionAsset(AssetId("v"), AssetKind.VIDEO, source.toString(), "input.mp4", durationMs = durationMs)),
        scenes = listOf(ProductionScene(SceneId("s"), "Scene", durationMs, listOf(
            ProductionLayer(LayerId("l1"), LayerKind.VIDEO, 0, durationMs, AssetId("v")),
            ProductionStoryTextLayer.caption(durationMs),
        ))),
    )

    /** As the editor makes it (ConversionViewModel.withEncoders): the settings' encoders, x264 at their speed. */
    /** [times] × the 60 s input one after another: a render long enough to outlast the background steps. */
    private fun longStory(source: Uri, id: String, times: Int): ProductionProject {
        val one = 60_000L
        val total = one * times
        return ProductionProject(
            id = ProjectId(id), name = "Smoke $id", profile = ProductionProfile.DOCUMENTARY,
            settings = ProductionSettings(1080, 1920, 30),
            assets = listOf(ProductionAsset(AssetId("v"), AssetKind.VIDEO, source.toString(), "input.mp4", durationMs = one)),
            scenes = listOf(ProductionScene(SceneId("s"), "Scene", total,
                (0 until times).map { i -> ProductionLayer(LayerId("l$i"), LayerKind.VIDEO, i * one, one, AssetId("v")) } +
                    ProductionStoryTextLayer.caption(total),
            )),
        )
    }

    private fun editorJob(app: FfmpegGuiApp, source: Uri, durationMs: Long) = ConversionJob(
        request = ConversionRequest(
            format = OutputFormat.MP4,
            inputFileName = "smoke-editor.mp4",
            sources = listOf(SourceInfo(durationMs = durationMs, width = 1920, height = 1080, hasAudio = true, frameRate = 30f)),
        ).let { it.copy(encoding = it.encoding.copy(hardwareEncoder = null, cpuSpeed = app.container.settingsRepository.current.cpuSpeed)) },
        sources = MediaSources(inputs = listOf(NamedSource(source.toString(), "input.mp4"))),
    )

    private suspend fun awaitEnd(app: FfmpegGuiApp, id: RenderJobId, timeoutMs: Long): RenderJobSnapshot =
        withTimeout(timeoutMs) { app.container.fikradoEngine.jobs.first { jobs -> jobs.any { it.jobId == id && !it.isActive } } }
            .first { it.jobId == id }

    private fun JSONObject.job(s: RenderJobSnapshot): JSONObject =
        put("id", s.jobId.value).put("kind", s.kind.name).put("status", s.status.name).put("attempt", s.attempt)
            .put("outputUri", s.outputUri).put("issues", JSONArray(s.issues.map { "${it.code}: ${it.message}" }))

    /** Native heap in use (KB) after a GC and a short pause: one sample per step, to tell growth per export from a plateau. */
    private suspend fun nativeKb(): Long {
        System.gc(); delay(1_500)
        return Debug.getNativeHeapAllocatedSize() / 1024
    }

    private suspend fun queue(app: FfmpegGuiApp, out: JSONObject) {
        val engine = app.container.fikradoEngine
        val heap = JSONArray().put(JSONObject().put("step", "before").put("nativeKb", nativeKb()))
        out.put("nativeHeapSteps", heap)
        val source = input(app)
        val durationMs = 10_000L

        // 1. An editor export through the queue, with its progress.
        val progress = mutableListOf<Float>()
        val ffmpegLog = ArrayDeque<String>()
        val editorMs = 60_000L // the whole input file
        val t0 = SystemClock.elapsedRealtime()
        val first = scope.async {
            engine.convert(editorJob(app, source, editorMs), label = "smoke-editor", dedupeKey = "smoke:editor") { e ->
                if (e is com.cuscus.ffmpeggui.core.engine.ConversionEvent.Progress) synchronized(progress) { progress += e.fraction }
                if (e is com.cuscus.ffmpeggui.core.engine.ConversionEvent.LogLine) synchronized(ffmpegLog) {
                    ffmpegLog.addLast(e.text); while (ffmpegLog.size > 40) ffmpegLog.removeFirst()
                }
            }
        }
        delay(300)
        // 2. The same export again while the first is queued or running: refused.
        val duplicate = engine.convert(editorJob(app, source, editorMs), label = "smoke-editor", dedupeKey = "smoke:editor")
        val editorOutcome = first.await()
        val editorTookMs = SystemClock.elapsedRealtime() - t0
        heap.put(JSONObject().put("step", "after editor export").put("nativeKb", nativeKb()))
        out.put("editor", JSONObject()
            .put("outcome", editorOutcome.toString())
            .put("ms", editorTookMs)
            .put("bytes", (editorOutcome as? ConversionOutcome.Success)?.outputPath?.let { size(app, it) } ?: -1)
            .put("progressEvents", progress.size)
            .put("lastProgress", progress.lastOrNull() ?: -1f)
            .put("log", JSONArray(synchronized(ffmpegLog) { ffmpegLog.toList() }))
            .put("duplicateRefused", (duplicate as? ConversionOutcome.Failure)?.reason == FailureReason.ALREADY_EXPORTING))

        // 3. Three production renders queued at once: they run one after another.
        val targets = (1..3).map { mediaStoreTarget(app, "fikrado-smoke-$it-${System.currentTimeMillis()}.mp4") }
        val t1 = SystemClock.elapsedRealtime()
        val submitted = targets.mapIndexed { i, t -> engine.render(story(source, "smoke-$i", durationMs), t.toString()) }
        out.put("renderAccepted", JSONArray(submitted.map { it.accepted }))
        // Same output again while queued: refused.
        val dup = engine.render(story(source, "smoke-dup", durationMs), targets[2].toString())
        out.put("renderDuplicateRefused", !dup.accepted && dup.planning.issues.any { it.code == "duplicate_job" })
        // Cancel the last one while it waits, then retry it.
        val last = submitted[2].queuedJob!!.jobId
        out.put("cancelQueued", engine.cancel(last))
        val ends = submitted.take(2).map { awaitEnd(app, it.queuedJob!!.jobId, 300_000) }
        out.put("rendersMs", SystemClock.elapsedRealtime() - t1)
        heap.put(JSONObject().put("step", "after 2 renders").put("nativeKb", nativeKb()))
        out.put("renders", JSONArray(ends.map { JSONObject().job(it).put("bytes", it.outputUri?.let { u -> size(app, u) } ?: -1) }))
        val retry = engine.retry(last)
        out.put("retry", if (retry == null) JSONObject.NULL else JSONObject().job(awaitEnd(app, retry.jobId, 300_000)))
        heap.put(JSONObject().put("step", "after 3rd render").put("nativeKb", nativeKb()))

        // 4. Cancel a running render.
        val running = engine.render(story(source, "smoke-cancel", durationMs), mediaStoreTarget(app, "fikrado-smoke-cancel-${System.currentTimeMillis()}.mp4").toString())
        val runningId = running.queuedJob!!.jobId
        withTimeout(120_000) { engine.jobs.first { jobs -> jobs.any { it.jobId == runningId && it.status == RenderJobStatus.RUNNING } } }
        delay(500)
        out.put("cancelRunning", engine.cancel(runningId))
        out.put("cancelRunningState", JSONObject().job(awaitEnd(app, runningId, 60_000)))
        heap.put(JSONObject().put("step", "after cancelled render").put("nativeKb", nativeKb()))
        // Two more identical renders: does the native heap keep growing per export?
        repeat(2) { k ->
            val r = engine.render(story(source, "smoke-extra-$k", 10_000L), mediaStoreTarget(app, "fikrado-smoke-extra-$k-${System.currentTimeMillis()}.mp4").toString())
            awaitEnd(app, r.queuedJob!!.jobId, 300_000)
            heap.put(JSONObject().put("step", "after extra render ${k + 1}").put("nativeKb", nativeKb()))
        }
    }

    private fun inFlight(app: FfmpegGuiApp): List<String> =
        File(app.filesDir, "fikrado-queue/in-flight.txt").takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }.orEmpty()

    private suspend fun long(app: FfmpegGuiApp, out: JSONObject) {
        val engine = app.container.fikradoEngine
        val source = input(app)
        val target = mediaStoreTarget(app, "fikrado-smoke-long-${System.currentTimeMillis()}.mp4")
        val result = engine.render(story(source, "smoke-long", 60_000L), target.toString())
        out.put("renderJob", result.queuedJob?.jobId?.value).put("target", target.toString())
        scope.launch { engine.convert(editorJob(app, source, 10_000L), label = "smoke-long-editor", dedupeKey = "smoke:long-editor") }
        val id = result.queuedJob!!.jobId
        withTimeout(120_000) { engine.jobs.first { jobs -> jobs.any { it.jobId == id && it.status == RenderJobStatus.RUNNING } } }
        delay(4_000)
        out.put("before", JSONArray(engine.jobs.value.filter { it.label?.startsWith("Smoke smoke-long") == true || it.label == "smoke-long-editor" }.map { JSONObject().job(it) }))
        // The file FFmpeg is writing now: half-written when the process is killed.
        out.put("inFlight", JSONArray(inFlight(app)))
    }

    /**
     * After a restart: what the queue restored, that the half-written output is gone,
     * and that the interrupted render, retried, is rendered again from the beginning.
     */
    private suspend fun after(app: FfmpegGuiApp, out: JSONObject, beforeInFlight: List<String>) {
        val engine = app.container.fikradoEngine
        delay(2_000)
        val restored = engine.jobs.value
        out.put("restored", JSONArray(restored.map { JSONObject().job(it) }))
        out.put("inFlightNow", JSONArray(inFlight(app)))
        out.put("halfWrittenStillThere", JSONArray(beforeInFlight.filter { File(it).exists() }))
        val long = restored.lastOrNull { it.label == "Smoke smoke-long" && it.attempt == 1 }
        out.put("longStatusAfterRestart", long?.status?.name)
        if (long != null && long.status == RenderJobStatus.INTERRUPTED) {
            val t = SystemClock.elapsedRealtime()
            val retry = engine.retry(long.jobId)
            if (retry != null) {
                val end = awaitEnd(app, retry.jobId, 600_000)
                out.put("retried", JSONObject().job(end).put("ms", SystemClock.elapsedRealtime() - t)
                    .put("bytes", end.outputUri?.let { size(app, it) } ?: -1))
            }
        }
        val editor = restored.lastOrNull { it.label == "smoke-long-editor" }
        out.put("editorAfterRestart", editor?.let { JSONObject().job(it) } ?: JSONObject.NULL)
        out.put("editorRetry", editor?.let { engine.retry(it.jobId)?.jobId?.value } ?: JSONObject.NULL)
    }

    /** A 60 s render, left to run: the script sends the app to the background, locks the screen, or cancels it from the notification. */
    private suspend fun start(app: FfmpegGuiApp, out: JSONObject, name: String) {
        val engine = app.container.fikradoEngine
        val target = mediaStoreTarget(app, "fikrado-smoke-$name-${System.currentTimeMillis()}.mp4")
        val result = engine.render(longStory(input(app), "smoke-$name", 4), target.toString())
        out.put("accepted", result.accepted).put("issues", JSONArray(result.planning.issues.map { "${it.code}: ${it.message}" }))
        val id = result.queuedJob!!.jobId
        withTimeout(120_000) { engine.jobs.first { jobs -> jobs.any { it.jobId == id && it.status == RenderJobStatus.RUNNING } } }
        out.put("job", id.value).put("pid", android.os.Process.myPid())
    }

    /** Every job of the queue now, and the process. */
    private fun status(app: FfmpegGuiApp, out: JSONObject) {
        out.put("pid", android.os.Process.myPid())
        out.put("jobs", JSONArray(app.container.fikradoEngine.jobs.value.map { JSONObject().job(it).put("label", it.label).put("progress", it.progress?.fraction ?: -1f) }))
    }

    companion object {
        private const val TAG = "FikradoSmoke"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

/** A caption layer, so the renders also exercise the text path (fonts, drawtext). */
private object ProductionStoryTextLayer {
    fun caption(durationMs: Long) = com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
        .textLayer("t1", "FIKRADO smoke", 0L, durationMs.coerceAtMost(4_000L))
}
