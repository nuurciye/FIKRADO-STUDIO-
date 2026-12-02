package com.cuscus.ffmpeggui.export

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.cuscus.ffmpeggui.FfmpegGuiApp

/**
 * The Cancel button of the export notification (Phase F). A broadcast, not a service
 * start: Android refuses to start a service for an app in the background (seen on
 * the Android 15 emulator when the queue's job had to run without its foreground
 * service), but always delivers this broadcast. It cancels the queue's running job
 * (or the editor's export being prepared), as the in-app Cancel does.
 */
class ExportCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val notifier = (context.applicationContext as? FfmpegGuiApp)?.container?.exportNotifier as? AndroidExportNotifier
        Log.i(TAG, "Cancel from the notification (notifier ${if (notifier == null) "missing" else "found"})")
        notifier?.cancelRequested()
    }

    companion object {
        private const val TAG = "ExportCancel"

        /** What the notification's Cancel button sends. */
        fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            2,
            Intent(context, ExportCancelReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
