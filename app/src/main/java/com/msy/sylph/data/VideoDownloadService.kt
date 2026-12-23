package com.msy.sylph.data

import android.app.Notification
import android.app.PendingIntent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.msy.sylph.R
import com.msy.sylph.SylphApplication

/**
 * Keeps anime episode downloads going in the background, with their progress in a
 * notification; Media3 runs it while something downloads and stops it after.
 */
@OptIn(UnstableApi::class)
class VideoDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL,
    R.string.video_downloads_channel,
    R.string.video_downloads_channel_description,
) {
    private val notifications by lazy { DownloadNotificationHelper(this, CHANNEL) }

    override fun getDownloadManager(): DownloadManager = (application as SylphApplication).videoDownloads.manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val running = downloads.count { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED }
        val message = when (running) {
            0 -> null
            1 -> "1 episode"
            else -> "$running episodes"
        }
        return notifications.buildProgressNotification(this, R.drawable.ic_download, open, message, downloads, notMetRequirements)
    }

    private companion object {
        const val NOTIFICATION_ID = 7302
        const val CHANNEL = "video_downloads"
    }
}
