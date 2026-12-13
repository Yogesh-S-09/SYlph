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
import androidx.media3.common.Player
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
import kotlinx.coroutines.flow.combine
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

        val hub = host.listenHub
        val sessionPlayer = SessionPlayer(player, hub, host.speechSettings)
        val builder = MediaSession.Builder(this, sessionPlayer)
            .setCallback(SessionCallback(hub, host.speechSettings, ::feederOrNull))
            .setMediaButtonPreferences(buttons(host.speechSettings.settings.value, hub.sleepClock.value != null))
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

        feeder = SpeechFeeder(
            this, player, host.listenHub, host.speechSettings.settings, host::createTtsEngine, scope,
            displayDuration = { sessionPlayer.progress().second },
        ).also { it.start() }
        host.onPlaybackServiceCreated()
        if (host.deferAudioFocus) deferAudioFocus(player, host)

        // While the player doesn't hold audio focus, calls are noticed here instead. A call
        // that ends is always reported, in case focus handling came back during it.
        calls = CallWatcher(this) { inCall -> if (!inCall || !handleAudioFocus) feeder?.onCall(inCall) }.also { it.start() }

        // The extra buttons follow the settings (and the speed and the timer they show).
        scope.launch {
            combine(host.speechSettings.settings, hub.sleepClock) { s, clock -> buttons(s, clock != null) }
                .distinctUntilChanged()
                .drop(1)
                .collect { session?.setMediaButtonPreferences(it) }
        }
        // The progress bar's length changed (the timer was set or changed, another choice):
        // the controls take it from the playing item's metadata.
        scope.launch {
            combine(host.speechSettings.settings, hub.sleepClock) { s, clock -> s.mediaProgress to clock }
                .distinctUntilChanged()
                .collect { feeder?.refreshMetadata() }
        }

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

    private fun feederOrNull(): SpeechFeeder? = feeder

    /**
     * The player the session and so every controller sees: the notification, the lock screen,
     * Bluetooth and the app. Resume and skip go through the feeder (paragraph restart) and count
     * as user actions (they reset the sleep timer). The position and length it reports are the
     * progress bar's (the sleep timer or the chapter, see [MediaProgress]), not those of the
     * sentence being played; the feeder follows the real player itself.
     */
    private inner class SessionPlayer(
        player: ExoPlayer,
        private val hub: ListenHub,
        private val store: SpeechSettingsStore,
    ) : ForwardingPlayer(player) {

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

        // Previous / next of the media controls and headsets skip what the settings say.
        override fun seekToNext() = skip(+1)

        override fun seekToPrevious() = skip(-1)

        // The app's own buttons always skip a sentence.
        override fun seekToNextMediaItem() {
            hub.userAction(UserAction.SKIP)
            super.seekToNextMediaItem()
        }

        override fun seekToPreviousMediaItem() {
            hub.userAction(UserAction.SKIP)
            super.seekToPreviousMediaItem()
        }

        private fun skip(by: Int) {
            hub.userAction(UserAction.SKIP)
            val f = feeder
            when (store.settings.value.skipStep) {
                SkipStep.SENTENCE -> when {
                    by < 0 -> super.seekToPrevious()
                    // After the chapter's last sentence comes the next chapter.
                    f?.atLastSentence == true -> hub.command(AppCommand.NEXT_CHAPTER)
                    else -> super.seekToNext()
                }
                SkipStep.PARAGRAPH -> if (f?.skipParagraph(by) == false && by > 0) hub.command(AppCommand.NEXT_CHAPTER)
                SkipStep.CHAPTER -> hub.command(if (by > 0) AppCommand.NEXT_CHAPTER else AppCommand.PREVIOUS_CHAPTER)
            }
        }

        // Next and previous stay available at the ends of the playlist: they reach other chapters.
        override fun getAvailableCommands(): Player.Commands {
            val commands = super.getAvailableCommands()
            if (mediaItemCount == 0) return commands
            return commands.buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS).build()
        }

        override fun isCommandAvailable(command: Int): Boolean =
            super.isCommandAvailable(command) ||
                ((command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_PREVIOUS) && mediaItemCount > 0)

        /**
         * The progress bar: (position, length) in milliseconds. The sleep timer while one counts
         * (or is held), else the chapter; (0, unset) hides it. Lengths are rounded so the
         * controls aren't sent new metadata for every small change of the estimate.
         */
        fun progress(): Pair<Long, Long> {
            val s = store.settings.value
            if (s.mediaProgress == MediaProgress.HIDDEN) return 0L to C.TIME_UNSET
            val clock = hub.sleepClock.value
            if (s.mediaProgress == MediaProgress.TIMER && clock != null && !clock.endOfChapter && clock.lengthMs > 0) {
                return (clock.lengthMs - clock.left(System.currentTimeMillis())) to clock.lengthMs
            }
            val (at, length) = feeder?.chapterProgress() ?: return 0L to C.TIME_UNSET
            val rounded = ((length + LENGTH_STEP_MS - 1) / LENGTH_STEP_MS * LENGTH_STEP_MS).coerceAtLeast(LENGTH_STEP_MS)
            return at.coerceIn(0, rounded) to rounded
        }

        override fun getDuration(): Long = progress().second

        override fun getContentDuration(): Long = duration

        override fun getCurrentPosition(): Long = progress().first

        override fun getContentPosition(): Long = currentPosition

        override fun getBufferedPosition(): Long = currentPosition

        override fun getContentBufferedPosition(): Long = currentPosition

        override fun getTotalBufferedDuration(): Long = 0

        override fun getBufferedPercentage(): Int = 0

        /**
         * The progress bar was dragged: on the sleep timer, the time left becomes what the bar
         * shows; on the chapter, speech goes on from that sentence.
         */
        override fun seekTo(positionMs: Long) {
            val s = store.settings.value
            val clock = hub.sleepClock.value
            if (s.mediaProgress == MediaProgress.TIMER && clock != null && !clock.endOfChapter && clock.lengthMs > 0) {
                val left = clock.left(System.currentTimeMillis())
                hub.adjustTimer((clock.lengthMs - positionMs.coerceIn(0, clock.lengthMs)) - left)
                return
            }
            if (s.mediaProgress == MediaProgress.HIDDEN) return
            hub.userAction(UserAction.SKIP)
            feeder?.seekInChapter(positionMs)
        }
    }

    /** The extra buttons beside previous / next, as chosen in the settings. */
    private fun buttons(s: SpeechSettings, timerOn: Boolean): List<CommandButton> = listOfNotNull(
        button(s.leftButton, CommandButton.SLOT_BACK_SECONDARY, s.rate, timerOn),
        button(s.rightButton, CommandButton.SLOT_FORWARD_SECONDARY, s.rate, timerOn).takeIf { s.rightButton != s.leftButton },
    )

    private fun button(kind: MediaButton, slot: Int, rate: Float, timerOn: Boolean): CommandButton? {
        if (kind == MediaButton.NONE) return null
        val icon = when (kind) {
            MediaButton.TIMER_MINUS -> CommandButton.ICON_MINUS
            MediaButton.TIMER_PLUS -> CommandButton.ICON_PLUS
            MediaButton.SPEED -> speedIcon(rate)
            MediaButton.PARAGRAPH_BACK -> CommandButton.ICON_SKIP_BACK
            MediaButton.PARAGRAPH_NEXT -> CommandButton.ICON_SKIP_FORWARD
            MediaButton.CHAPTER_BACK -> CommandButton.ICON_REWIND
            MediaButton.CHAPTER_NEXT -> CommandButton.ICON_FAST_FORWARD
            MediaButton.BOOKMARK -> CommandButton.ICON_BOOKMARK_UNFILLED
            MediaButton.STOP -> CommandButton.ICON_STOP
            else -> CommandButton.ICON_UNDEFINED
        }
        val customIcon = when (kind) {
            MediaButton.TIMER_MINUS -> R.drawable.ic_timer_minus
            MediaButton.TIMER_PLUS -> R.drawable.ic_timer_plus
            // The icon shows the timer's state; the name says what a tap does.
            MediaButton.TIMER -> if (timerOn) R.drawable.ic_timer else R.drawable.ic_timer_off
            else -> 0
        }
        val name = when (kind) {
            MediaButton.SPEED -> "Speed ${"%.2f".format(rate).trimEnd('0').trimEnd('.')}×"
            MediaButton.TIMER -> if (timerOn) "Turn the sleep timer off" else "Turn the sleep timer on"
            else -> kind.label
        }
        return CommandButton.Builder(icon)
            .apply { if (customIcon != 0) setCustomIconResId(customIcon) }
            .setDisplayName(name)
            .setSessionCommand(SessionCommand(ACTION_PREFIX + kind.name, Bundle.EMPTY))
            .setSlots(slot, CommandButton.SLOT_OVERFLOW)
            .build()
    }

    private fun speedIcon(rate: Float): Int {
        fun near(v: Float) = kotlin.math.abs(rate - v) < 0.01f
        return when {
            near(0.5f) -> CommandButton.ICON_PLAYBACK_SPEED_0_5
            near(0.8f) -> CommandButton.ICON_PLAYBACK_SPEED_0_8
            near(1f) -> CommandButton.ICON_PLAYBACK_SPEED_1_0
            near(1.2f) -> CommandButton.ICON_PLAYBACK_SPEED_1_2
            near(1.5f) -> CommandButton.ICON_PLAYBACK_SPEED_1_5
            near(1.8f) -> CommandButton.ICON_PLAYBACK_SPEED_1_8
            near(2f) -> CommandButton.ICON_PLAYBACK_SPEED_2_0
            else -> CommandButton.ICON_PLAYBACK_SPEED
        }
    }

    /** Lets controllers (the notification, the system's media controls) use the extra buttons. */
    private class SessionCallback(
        private val hub: ListenHub,
        private val store: SpeechSettingsStore,
        private val feeder: () -> SpeechFeeder?,
    ) : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().apply {
                MediaButton.entries.filter { it != MediaButton.NONE }.forEach { add(SessionCommand(ACTION_PREFIX + it.name, Bundle.EMPTY)) }
            }.build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val kind = MediaButton.entries.firstOrNull { ACTION_PREFIX + it.name == customCommand.customAction }
                ?: return super.onCustomCommand(session, controller, customCommand, args)
            when (kind) {
                MediaButton.NONE -> Unit
                MediaButton.TIMER_MINUS -> hub.adjustTimer(-TIMER_STEP_MS)
                MediaButton.TIMER_PLUS -> hub.adjustTimer(TIMER_STEP_MS)
                MediaButton.TIMER -> hub.command(AppCommand.TOGGLE_TIMER)
                MediaButton.SPEED -> store.update { it.copy(rate = MediaButton.nextSpeed(it.rate)) }
                MediaButton.PARAGRAPH_BACK, MediaButton.PARAGRAPH_NEXT -> {
                    hub.userAction(UserAction.SKIP)
                    val forward = kind == MediaButton.PARAGRAPH_NEXT
                    if (feeder()?.skipParagraph(if (forward) 1 else -1) == false && forward) hub.command(AppCommand.NEXT_CHAPTER)
                }
                MediaButton.CHAPTER_BACK -> {
                    hub.userAction(UserAction.SKIP)
                    hub.command(AppCommand.PREVIOUS_CHAPTER)
                }
                MediaButton.CHAPTER_NEXT -> {
                    hub.userAction(UserAction.SKIP)
                    hub.command(AppCommand.NEXT_CHAPTER)
                }
                MediaButton.BOOKMARK -> hub.command(AppCommand.BOOKMARK)
                MediaButton.STOP -> hub.command(AppCommand.STOP)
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
        /** Custom session commands: this prefix and the [MediaButton]'s name. */
        const val ACTION_PREFIX = "com.msy.sylph.BUTTON_"
        const val TIMER_STEP_MS = 5 * 60_000L

        /** The chapter's length on the progress bar is rounded up to this. */
        const val LENGTH_STEP_MS = 10_000L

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
