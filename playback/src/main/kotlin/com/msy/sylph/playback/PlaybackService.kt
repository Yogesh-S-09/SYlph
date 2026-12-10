package com.msy.sylph.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns the player, the media session and therefore the media notification, lock-screen
 * and Bluetooth controls. Speech is produced by [SpeechFeeder] from requests on the
 * [ListenHub].
 */
@OptIn(UnstableApi::class) // ForwardingPlayer, button slots and playback resumption are "unstable" in Media3.
class PlaybackService : MediaSessionService() {

    private val scope = MainScope()
    private var session: MediaSession? = null
    private var feeder: SpeechFeeder? = null
    private var calls: CallWatcher? = null

    override fun onCreate() {
        super.onCreate()
        val host = application as PlaybackHost

        val attributes = attributesFor(host.speechSettings.settings.value.pauseOnNotification)
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(attributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        // Resume and skip go through the feeder (paragraph restart) and count as user actions
        // (they reset the sleep timer), from the app, the notification or a headset alike.
        val hub = host.listenHub
        val sessionPlayer = object : ForwardingPlayer(player) {
            override fun play() {
                hub.userAction(UserAction.RESUME)
                feeder?.resume() ?: super.play()
            }

            override fun pause() {
                feeder?.onPauseCommand()
                super.pause()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) play() else pause()
            }

            // A play button pressed after the chapter ended would first jump back into the
            // last sentence; the feeder continues with what follows instead.
            override fun seekToDefaultPosition() {
                if (feeder?.holdsPosition != true) super.seekToDefaultPosition()
            }

            override fun stop() {
                super.stop()
                feeder?.onStopCommand()
            }

            override fun seekToNext() {
                hub.userAction(UserAction.SKIP)
                super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                hub.userAction(UserAction.SKIP)
                super.seekToNextMediaItem()
            }

            override fun seekToPrevious() {
                hub.userAction(UserAction.SKIP)
                super.seekToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                hub.userAction(UserAction.SKIP)
                super.seekToPreviousMediaItem()
            }
        }
        val builder = MediaSession.Builder(this, sessionPlayer)
            .setCallback(SessionCallback(hub))
            .setMediaButtonPreferences(listOf(timerButton(TIMER_MINUS), timerButton(TIMER_PLUS)))
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            launch.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            builder.setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, launch,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        session = builder.build()

        feeder = SpeechFeeder(this, player, host.listenHub, host.speechSettings.settings, host::createTtsEngine, scope)
            .also { it.start() }
        host.onPlaybackServiceCreated()
        if (host.deferAudioFocus) deferAudioFocus(player, host)

        // While the player doesn't hold audio focus, calls are noticed here instead. A call
        // that ends is always reported, in case focus handling came back during it.
        calls = CallWatcher(this) { inCall -> if (!inCall || !handleAudioFocus) feeder?.onCall(inCall) }.also { it.start() }

        // "Pause on notification": speech content pauses on a duckable focus loss (a
        // notification sound); music content is ducked instead.
        scope.launch {
            host.speechSettings.settings.map { it.pauseOnNotification }.distinctUntilChanged().drop(1).collect { pause ->
                player.setAudioAttributes(attributesFor(pause), handleAudioFocus)
            }
        }
    }

    /** Whether the player currently manages audio focus (off while [deferAudioFocus] waits). */
    private var handleAudioFocus = true

    private fun attributesFor(pauseOnNotification: Boolean): AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(if (pauseOnNotification) C.AUDIO_CONTENT_TYPE_SPEECH else C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    /**
     * Plays without audio focus until one of the app's screens is visible again, then turns
     * focus handling back on. Android 15 denies audio focus to an app the user hasn't
     * opened since its process restarted, even to its foreground service, and a denied
     * request would pause the player.
     */
    private fun deferAudioFocus(player: ExoPlayer, host: PlaybackHost) {
        handleAudioFocus = false
        player.setAudioAttributes(player.audioAttributes, /* handleAudioFocus = */ false)
        scope.launch {
            // Until a screen of the app is visible, or Android grants focus to the service
            // (asked now and then: once it runs in the foreground it usually may).
            var wait = FIRST_FOCUS_PROBE_MS
            while (true) {
                if (withTimeoutOrNull(wait) { host.listenHub.appVisible.first { it } } != null) {
                    delay(500)
                    break
                }
                if (focusGranted()) break
                wait = FOCUS_PROBE_MS
            }
            handleAudioFocus = true
            player.setAudioAttributes(player.audioAttributes, /* handleAudioFocus = */ true)
            host.onAudioFocusHandled()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Asks for audio focus once and gives it back: whether the player may have it now. */
    private fun focusGranted(): Boolean {
        val audio = getSystemService(AudioManager::class.java) ?: return false
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener { }
            .build()
        val granted = runCatching { audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }.getOrDefault(false)
        runCatching { audio.abandonAudioFocusRequest(request) }
        return granted
    }

    /** Sleep timer -5 / +5 minutes, shown beside previous / next in the media controls. */
    private fun timerButton(action: String): CommandButton {
        val plus = action == TIMER_PLUS
        return CommandButton.Builder(if (plus) CommandButton.ICON_PLUS else CommandButton.ICON_MINUS)
            .setCustomIconResId(if (plus) R.drawable.ic_timer_plus else R.drawable.ic_timer_minus)
            .setDisplayName(if (plus) "Sleep timer +5 min" else "Sleep timer -5 min")
            .setSessionCommand(SessionCommand(action, Bundle.EMPTY))
            .setSlots(if (plus) CommandButton.SLOT_FORWARD_SECONDARY else CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
    }

    /** Lets controllers (the notification, the system's media controls) use the timer buttons. */
    private class SessionCallback(private val hub: ListenHub) : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(TIMER_MINUS, Bundle.EMPTY))
                .add(SessionCommand(TIMER_PLUS, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                TIMER_MINUS -> hub.adjustTimer(-TIMER_STEP_MS)
                TIMER_PLUS -> hub.adjustTimer(TIMER_STEP_MS)
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /**
         * Play with nothing loaded: a headset, Bluetooth or car button after Android stopped the
         * app (the media button receiver started this service), or play after speech stopped.
         * Speech is made chapter by chapter, so there is no playlist to hand back: an empty one
         * lets the play command through, and the feeder, with nothing loaded, asks the app to
         * continue the last book from its saved position.
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET))
    }

    private companion object {
        const val TIMER_MINUS = "com.msy.sylph.TIMER_MINUS_5"
        const val TIMER_PLUS = "com.msy.sylph.TIMER_PLUS_5"
        const val TIMER_STEP_MS = 5 * 60_000L

        /** Focus is asked for this long after a resume in the background, then every [FOCUS_PROBE_MS]. */
        const val FIRST_FOCUS_PROBE_MS = 3_000L
        const val FOCUS_PROBE_MS = 30_000L
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        calls?.stop()
        feeder?.release()
        session?.run {
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
