@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.msy.sylph.feature.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.core.app.NotificationManagerCompat
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.io.File

/**
 * The video player's media session, so Android's media controls (quick settings, the lock
 * screen, Bluetooth and watches) show the episode playing, with its series and cover.
 *
 * Android shows a session's controls only while its service has a connected controller and
 * posts the media notification; the player screen connects one while it has a player.
 */
class VideoSessionService : MediaSessionService() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Its own notification and channel: read-aloud and audiobooks use Media3's default (1001).
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId("video_playback")
                .setChannelName(R.string.video_playback_channel)
                .build(),
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = current

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The player belongs to the screen: with the app swiped away, nothing plays on.
        current?.player?.pause()
        stopSelf()
    }

    override fun onDestroy() {
        current?.let(::removeSession)
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** What the player screen holds while it shows a video; [close] it when the player goes. */
    class Link internal constructor(
        private val context: Context,
        private val session: MediaSession,
        private val controller: ListenableFuture<MediaController>,
    ) : AutoCloseable {
        override fun close() {
            if (current === session) current = null
            // Taken off the service first, so its notification goes with it (a paused one stays otherwise).
            instance?.let { if (it.isSessionAdded(session)) it.removeSession(session) }
            MediaController.releaseFuture(controller)
            session.release()
            context.stopService(Intent(context, VideoSessionService::class.java))
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 1003
        private var current: MediaSession? = null
        private var instance: VideoSessionService? = null

        fun attach(context: Context, player: Player, series: String, episode: String?, cover: String?): Link {
            current?.release()
            val app = context.applicationContext
            val metadata = MediaMetadata.Builder()
                .setTitle(episode?.takeIf { it.isNotBlank() } ?: series)
                .setArtist(series.takeIf { episode != null })
                .setAlbumTitle(series)
                .setArtworkUri(cover?.let { if (it.startsWith("/")) Uri.fromFile(File(it)) else Uri.parse(it) })
                .build()
            val shown = object : ForwardingSimpleBasePlayer(player) {
                override fun getState(): State {
                    val state = super.getState()
                    val items = state.playlist.map { it.buildUpon().setMediaMetadata(metadata).build() }
                    return state.buildUpon().setPlaylist(items).build()
                }
            }
            val builder = MediaSession.Builder(app, shown).setId("video")
            app.packageManager.getLaunchIntentForPackage(app.packageName)?.let { launch ->
                launch.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                builder.setSessionActivity(PendingIntent.getActivity(app, 2, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            val session = builder.build()
            current = session
            val token = SessionToken(app, ComponentName(app, VideoSessionService::class.java))
            return Link(app, session, MediaController.Builder(app, token).buildAsync())
        }
    }
}
