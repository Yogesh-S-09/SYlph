package com.msy.sylph.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.msy.sylph.R
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.data.WebLibrary
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps chapter downloads going while Sylph is in the background, as TachiyomiSY's download
 * service does: phones such as OPPO's (ColorOS) freeze apps in the background otherwise. It runs
 * only while something downloads, shows the progress, and stops when the queue is empty.
 */
class DownloadService : Service() {
    private val scope = MainScope()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SylphApplication
        if (intent?.action == ACTION_CANCEL) {
            app.library.cancelAllDownloads()
            stop()
            return START_NOT_STICKY
        }
        startInForeground(notification(app.library.downloads.value, app))
        if (!watching) {
            watching = true
            scope.launch {
                app.library.downloads.collect { queue ->
                    if (queue.isEmpty()) {
                        stop()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(queue, app))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private var watching = false

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type) }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15 limits background data work to 6 hours a day; downloads then wait for the app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(queue: Map<String, WebLibrary.DownloadProgress>, app: SylphApplication): Notification {
        val done = queue.values.sumOf { it.done }
        val total = queue.values.sumOf { it.total }.coerceAtLeast(1)
        val current = queue.values.firstOrNull { !it.waiting }?.chapter
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(if (queue.size == 1) "Downloading 1 book" else "Downloading ${queue.size} books")
            .setContentText(listOfNotNull(current, "$done of $total chapters").joinToString(" · "))
            .setProgress(total, done, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Cancel all", cancel)
            .build()
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION_ID = 7301
        private const val ACTION_CANCEL = "com.msy.sylph.CANCEL_DOWNLOADS"

        /** Starts the service when downloads begin (from the app, in the foreground). */
        fun start(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Chapters being downloaded"
                        setShowBadge(false)
                    },
                )
            }
            // Android refuses to start it from the background; downloads then go on while they can.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
        }
    }
}
