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
import com.msy.sylph.MainActivity
import com.msy.sylph.OpenBookActivity
import com.msy.sylph.R
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.LibraryUpdater
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The library update in a notification, as TachiyomiSY's: "Checking for new chapters" with its
 * progress and the series being checked, and Cancel. It keeps the update going in the background
 * (ColorOS freezes apps otherwise). When it ends: what is new, and what couldn't be checked
 * (tap for More › Library update errors).
 */
class LibraryUpdateService : Service() {
    private val scope = MainScope()
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SylphApplication
        if (intent?.action == ACTION_CANCEL) {
            app.libraryUpdater.cancel()
            return START_NOT_STICKY
        }
        startInForeground(progressNotification(app.libraryUpdater.progress.value))
        if (!watching) {
            watching = true
            val manager = getSystemService(NotificationManager::class.java)
            scope.launch {
                app.libraryUpdater.progress.collect { p ->
                    if (p == null) stop() else manager.notify(PROGRESS_ID, progressNotification(p))
                }
            }
            scope.launch { app.libraryUpdater.results.collect { result(it) } }
        }
        return START_NOT_STICKY
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { ServiceCompat.startForeground(this, PROGRESS_ID, notification, type) }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        (application as SylphApplication).libraryUpdater.cancel()
        stop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun openApp(request: Int, extra: Intent.() -> Unit = {}): PendingIntent = PendingIntent.getActivity(
        this, request, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).apply(extra),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun progressNotification(p: LibraryUpdater.Progress?): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, LibraryUpdateService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val total = p?.total ?: 0
        val done = p?.done ?: 0
        val current = p?.current.orEmpty()
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_refresh)
            .setContentTitle(if (total > 0) "Checking for new chapters ($done/$total)" else "Checking for new chapters")
            .setContentText(current.firstOrNull())
            .setStyle(NotificationCompat.InboxStyle().also { s -> current.take(5).forEach(s::addLine) })
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp(0))
            .addAction(0, "Cancel", cancel)
            .build()
    }

    private fun result(r: LibraryRepository.OnlineUpdate) {
        val manager = getSystemService(NotificationManager::class.java)
        val found = r.updated.sumOf { it.second }
        if (found > 0) {
            manager.notify(
                RESULT_ID,
                NotificationCompat.Builder(this, CHANNEL_RESULTS)
                    .setSmallIcon(R.drawable.ic_refresh)
                    .setContentTitle("$found new chapter${if (found == 1) "" else "s"}")
                    .setContentText(r.updated.joinToString { it.first })
                    .setStyle(NotificationCompat.InboxStyle().also { s -> r.updated.take(7).forEach { (t, n) -> s.addLine("$t: $n new") } })
                    .setAutoCancel(true)
                    .setContentIntent(openApp(2))
                    .build(),
            )
        }
        if (r.failed.isNotEmpty()) {
            manager.notify(
                ERRORS_ID,
                NotificationCompat.Builder(this, CHANNEL_RESULTS)
                    .setSmallIcon(R.drawable.ic_refresh)
                    .setContentTitle("Couldn't update ${r.failed.size} series")
                    .setContentText("Tap to see the errors")
                    .setAutoCancel(true)
                    .setContentIntent(openApp(3) { putExtra(OpenBookActivity.EXTRA_BOOK_KEY, UPDATE_ERRORS) })
                    .build(),
            )
        }
    }

    companion object {
        private const val CHANNEL_PROGRESS = "library_update"
        private const val CHANNEL_RESULTS = "library_update_results"
        private const val PROGRESS_ID = 7302
        private const val RESULT_ID = 7303
        private const val ERRORS_ID = 7304
        private const val ACTION_CANCEL = "com.msy.sylph.CANCEL_LIBRARY_UPDATE"

        /** What a notification asks the app to open: More › Library update errors. */
        const val UPDATE_ERRORS = "screen:update-errors"

        fun start(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_PROGRESS) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_PROGRESS, "Library update", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Progress while the library is checked for new chapters"
                        setShowBadge(false)
                    },
                )
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_RESULTS, "New chapters", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "New chapters found, and series that couldn't be checked"
                    },
                )
            }
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LibraryUpdateService::class.java)) }
        }
    }
}
