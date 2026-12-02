package com.cuscus.ffmpeggui.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.cuscus.ffmpeggui.R
import com.cuscus.ffmpeggui.core.engine.ConversionStage
import com.cuscus.ffmpeggui.work.LiveProgress
import com.cuscus.ffmpeggui.core.production.render.RenderJobId
import com.cuscus.ffmpeggui.core.production.render.RenderJobKind
import com.cuscus.ffmpeggui.core.production.render.RenderJobSnapshot
import com.cuscus.ffmpeggui.core.production.render.RenderJobStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * [ExportNotifier] on the system's notifications, with [ExportService] keeping
 * the app running (and its notification shown) while an export runs:
 *
 *  - Android 16 and later: a Live Update, unless turned off in the settings
 *    (then the same notification, not promoted), as all the app's long work
 *    looks (see work.LiveProgress): the teal bar with the film riding it, the
 *    percentage in the status bar chip, the time left counting down;
 *  - before that: an ordinary ongoing notification with a progress bar.
 *
 * Both show the stage, the percentage and the time left, a cancel button, and
 * open the app when touched. Once over, a short notification says how it went,
 * only when the app is not on screen ([isAppVisible]).
 *
 * Phase F: it is also the foreground of the one export queue ([attachQueue]).
 * Whenever a job of the queue is queued or running — an editor export or a
 * production render — [ExportService] holds the foreground (media processing)
 * and this notification shows the running job: its name, stage, percentage, how
 * many wait behind it, and Cancel, which cancels that job in the queue. The
 * editor's own steps before its job enters the queue (and transcripts, which
 * are not FFmpeg exports) keep using [started] / [finished]. The service is let
 * go only when neither has anything left.
 */
class AndroidExportNotifier(
    context: Context,
    private val isAppVisible: () -> Boolean,
    /** Whether the user wants Live Updates (the settings); off, the notification is not promoted. */
    private val liveUpdates: () -> Boolean = { true },
) : ExportNotifier {

    private val app = context.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)

    /** What the notification shows; null when no export runs. */
    private class Progress(
        val name: String,
        val stage: ConversionStage,
        val fraction: Float?,
        /** When the encoding started (elapsed realtime), for the time left. */
        val encodingSince: Long,
    )

    @Volatile private var progress: Progress? = null
    @Volatile private var onCancel: (() -> Unit)? = null

    /** The queue's running job, how many jobs are queued or running, and how to cancel one. */
    @Volatile private var queueRunning: RenderJobSnapshot? = null
    @Volatile private var queueActive = 0
    @Volatile private var queueRunningSince = 0L
    @Volatile private var queueCancel: ((RenderJobId) -> Unit)? = null
    @Volatile private var queueInterrupt: ((RenderJobId, String) -> Unit)? = null

    /** Whether the service was asked to hold the foreground (and not let go since). */
    private var serviceWanted = false

    /** Android refused the foreground (the app was in the background when work began): tried again when it is back on screen. */
    @Volatile private var foregroundRefused = false
    private val serviceLock = Any()

    /**
     * Follows the one export queue: holds the foreground while any of its jobs is
     * queued or running, shows the running one, and says how a production render
     * ended when the app is not on screen. Call once.
     */
    fun attachQueue(
        jobs: StateFlow<List<RenderJobSnapshot>>,
        scope: CoroutineScope,
        cancel: (RenderJobId) -> Unit,
        interrupt: (RenderJobId, String) -> Unit,
    ) {
        queueCancel = cancel
        queueInterrupt = interrupt
        scope.launch {
            var previous = emptyMap<RenderJobId, RenderJobSnapshot>()
            jobs.collect { list ->
                val running = list.firstOrNull { it.status == RenderJobStatus.RUNNING }
                if (running?.jobId != queueRunning?.jobId) {
                    queueRunningSince = SystemClock.elapsedRealtime()
                    shownEndsAt = null
                }
                queueRunning = running
                queueActive = list.count { it.isActive }
                // Production renders that ended now: the editor says how its own exports ended.
                list.filter { job ->
                    job.kind == RenderJobKind.PRODUCTION && !job.isActive && previous[job.jobId]?.isActive == true
                }.forEach(::postRenderResult)
                previous = list.associateBy { it.jobId }
                sync(force = running?.progress?.fraction == null)
            }
        }
    }
    private var lastPostMs = 0L
    private var lastPercent = -1
    @Volatile private var shownEndsAt: Long? = null

    override fun started(name: String, onCancel: () -> Unit) {
        ensureChannels()
        manager.cancel(RESULT_ID)
        this.onCancel = onCancel
        progress = Progress(name, ConversionStage.PREPARING, null, 0L)
        lastPercent = -1
        shownEndsAt = null
        sync(force = true)
    }

    private fun startService() {
        ExportService.expectStart()
        try {
            app.startForegroundService(Intent(app, ExportService::class.java))
            foregroundRefused = false
        } catch (e: RuntimeException) {
            // Not allowed now (the app is in the background): a plain notification, and the
            // foreground is asked for again as soon as the app is back on screen.
            Log.w(TAG, "Export service not started: ${e.message}")
            foregroundRefused = true
            post(force = true)
        }
    }

    /** The app is on screen again: work that had to start without the foreground gets it now. */
    fun appVisible() {
        if (foregroundRefused && (progress != null || queueActive > 0)) startService()
    }

    /**
     * Holds the foreground while the editor or the queue has work, lets it go when
     * neither has, and shows what runs now.
     */
    private fun sync(force: Boolean) {
        val wanted = progress != null || queueActive > 0
        val start: Boolean
        val stop: Boolean
        synchronized(serviceLock) {
            start = wanted && !serviceWanted
            stop = !wanted && serviceWanted
            serviceWanted = wanted
        }
        when {
            start -> {
                ensureChannels()
                // The service shows the notification as its own and keeps the app alive meanwhile.
                startService()
            }
            stop -> {
                foregroundRefused = false
                ExportService.stop(app)
                manager.cancel(PROGRESS_ID)
            }
            wanted -> post(force)
        }
    }

    override fun stage(stage: ConversionStage) {
        val current = progress ?: return
        progress = Progress(
            current.name,
            stage,
            null,
            if (stage == ConversionStage.ENCODING || stage == ConversionStage.MARKING) SystemClock.elapsedRealtime() else current.encodingSince,
        )
        post(force = true)
    }

    override fun progress(fraction: Float) {
        val current = progress ?: return
        progress = Progress(current.name, current.stage, fraction.coerceIn(0f, 1f), current.encodingSince)
        post(force = false)
    }

    override fun finished(result: ExportResult) {
        val name = progress?.name ?: return
        progress = null
        onCancel = null
        // Let go only when the queue has nothing left either.
        sync(force = true)
        if (isAppVisible()) return
        when (result) {
            is ExportResult.Saved -> postResult(
                R.drawable.ic_notification_done,
                app.getString(R.string.export_done_title),
                app.getString(R.string.export_done_text, File(result.path).name.ifBlank { name }),
            )
            ExportResult.Failed -> postResult(
                R.drawable.ic_notification_export,
                app.getString(R.string.export_failed_title),
                app.getString(R.string.export_failed_text, name),
            )
            ExportResult.Cancelled -> Unit
        }
    }

    override fun clearResult() {
        manager.cancel(RESULT_ID)
    }

    /** The cancel button was touched: the queue's running job, else the editor's work before it. */
    internal fun cancelRequested() {
        val running = queueRunning
        Log.i(TAG, "Cancel requested: ${running?.let { "queue job ${it.jobId.value}" } ?: if (onCancel != null) "the editor's export" else "nothing running"}")
        if (running != null) queueCancel?.invoke(running.jobId) else onCancel?.invoke()
    }

    /** Android's time limit for this kind of background work was reached: the running job cannot go on. */
    internal fun timedOut() {
        val running = queueRunning
        if (running != null) {
            queueInterrupt?.invoke(running.jobId, "Android's time limit for background exports was reached. Retry to render it again from the beginning.")
        } else {
            onCancel?.invoke()
        }
    }

    /** The notification of what runs now, or null when nothing does. */
    internal fun progressNotification(): Notification? = current()?.let(::build)

    /** What the notification shows: the queue's running job first, else the editor's own step. */
    private fun current(): Progress? {
        val running = queueRunning
        val waiting = (queueActive - (if (running != null) 1 else 0)).coerceAtLeast(0)
        if (running != null) {
            val stage = running.progress?.message?.let { name -> ConversionStage.entries.firstOrNull { it.name == name } }
                ?: ConversionStage.ENCODING
            val label = running.label ?: app.getString(R.string.app_name)
            return Progress(
                if (waiting > 0) app.getString(R.string.export_queue_more, label, waiting) else label,
                stage,
                running.progress?.fraction,
                queueRunningSince,
            )
        }
        progress?.let { return it }
        if (queueActive > 0) return Progress(app.getString(R.string.export_queue_waiting, queueActive), ConversionStage.PREPARING, null, 0L)
        return null
    }

    /** How a production render ended, when the app is not on screen to show it. */
    private fun postRenderResult(job: RenderJobSnapshot) {
        if (isAppVisible()) return
        val name = job.label ?: app.getString(R.string.app_name)
        when (job.status) {
            RenderJobStatus.SUCCEEDED -> postResult(
                R.drawable.ic_notification_done,
                app.getString(R.string.export_done_title),
                app.getString(R.string.export_done_text, name),
            )
            RenderJobStatus.FAILED, RenderJobStatus.INTERRUPTED -> postResult(
                R.drawable.ic_notification_export,
                app.getString(R.string.export_failed_title),
                app.getString(R.string.export_failed_text, name),
            )
            else -> Unit
        }
    }

    /**
     * A quiet notification for the service to hold for a moment, when the export
     * is over before the service got to start (Android asks a service started in
     * the foreground to show one before it may go, or the app is closed).
     */
    internal fun closingNotification(): Notification {
        ensureChannels()
        return Notification.Builder(app, PROGRESS_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_export)
            .setContentTitle(app.getString(R.string.app_name))
            .setOnlyAlertOnce(true)
            .build()
    }

    /** Shows the progress again: at once with [force], else at most a few times a second. */
    private fun post(force: Boolean) {
        val current = current() ?: return
        val now = SystemClock.elapsedRealtime()
        val percent = current.fraction?.let { (it * 100).roundToInt() } ?: -1
        if (!force && (percent == lastPercent || now - lastPostMs < MIN_UPDATE_MS)) return
        lastPostMs = now
        lastPercent = percent
        try {
            manager.notify(PROGRESS_ID, build(current))
        } catch (e: SecurityException) {
            // Notifications refused: the export goes on regardless.
        }
    }

    private fun build(current: Progress): Notification {
        val stage = app.getString(
            when (current.stage) {
                ConversionStage.PREPARING -> R.string.export_stage_preparing
                ConversionStage.ANALYZING -> R.string.export_stage_analyzing
                ConversionStage.ENCODING -> R.string.export_stage_encoding
                ConversionStage.PACKING -> R.string.export_stage_packing
                ConversionStage.MARKING -> R.string.export_stage_marking
            },
        )
        return LiveProgress.build(
            app,
            LiveProgress.Spec(
                channel = PROGRESS_CHANNEL,
                icon = R.drawable.ic_notification_export,
                title = app.getString(R.string.export_notification_title, current.name),
                text = stage,
                fraction = current.fraction,
                endsAtMs = endsAt(current),
                cancel = ExportCancelReceiver.intent(app),
                cancelLabel = app.getString(R.string.export_action_cancel),
                open = LiveProgress.openApp(app),
                promote = liveUpdates(),
            ),
        )
    }

    /**
     * When the export should be over (wall clock), once the encoding has run long
     * enough to tell; steadied, so that the countdown does not jump at every update.
     */
    private fun endsAt(current: Progress): Long? {
        val fraction = current.fraction
        if ((current.stage != ConversionStage.ENCODING && current.stage != ConversionStage.MARKING) || fraction == null || fraction < MIN_FRACTION_FOR_ETA || fraction >= 1f) {
            shownEndsAt = null
            return null
        }
        val elapsed = SystemClock.elapsedRealtime() - current.encodingSince
        if (elapsed < MIN_ELAPSED_FOR_ETA_MS) return null
        val now = System.currentTimeMillis()
        val estimate = now + (elapsed * (1f - fraction) / fraction).toLong()
        val shown = shownEndsAt
        if (shown == null || abs(estimate - shown) > maxOf(ETA_SLACK_MS, (shown - now) / 10)) shownEndsAt = estimate
        return shownEndsAt
    }

    private fun postResult(icon: Int, title: String, text: String) {
        val notification = Notification.Builder(app, RESULT_CHANNEL)
            .setSmallIcon(icon)
            .setColor(LiveProgress.ACCENT)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(LiveProgress.openApp(app))
            .build()
        try {
            manager.notify(RESULT_ID, notification)
        } catch (e: SecurityException) {
            // Notifications refused.
        }
    }

    internal fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(PROGRESS_CHANNEL, app.getString(R.string.export_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = app.getString(R.string.export_channel_description)
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(RESULT_CHANNEL, app.getString(R.string.export_result_channel_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = app.getString(R.string.export_result_channel_description)
            },
        )
    }

    internal companion object {
        const val TAG = "ExportNotifier"
        const val PROGRESS_ID = 4101
        const val RESULT_ID = 4102
        const val PROGRESS_CHANNEL = "export_progress"
        const val RESULT_CHANNEL = "export_result"

        /** The system drops updates that come too often; a few a second are plenty. */
        const val MIN_UPDATE_MS = 400L
        const val MIN_FRACTION_FOR_ETA = 0.03f
        const val MIN_ELAPSED_FOR_ETA_MS = 3_000L
        const val ETA_SLACK_MS = 5_000L
    }
}
