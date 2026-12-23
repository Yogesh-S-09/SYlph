@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.msy.sylph.feature.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
import androidx.media3.session.MediaSessionService
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.StreamBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The application gives the audiobook service its player. */
interface AudiobookHost {
    val audiobooks: Audiobooks
}

/** What the audiobook screen and the mini player show. */
data class AudiobookState(
    val key: String? = null,
    val title: String = "",
    val authors: List<String> = emptyList(),
    val coverUrl: String? = null,
    val chapters: List<Installment> = emptyList(),
    val chapter: Int = 0,
    val playing: Boolean = false,
    val loading: Boolean = false,
    /** Within the chapter. */
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    /** When the sleep timer pauses playback (wall-clock time). */
    val sleepAt: Long? = null,
    val error: String? = null,
) {
    val active: Boolean get() = key != null
}

/**
 * Audiobooks (M4B, M4A, MP3 …): one player for the whole app, so listening goes on in the
 * background with its notification, lock-screen and headset controls. A chapter of a single
 * file is a clipped media item; where listening stops is saved like a reading position
 * (the chapter, and the milliseconds into it as the character offset).
 */
class Audiobooks(
    private val context: Context,
    private val repo: LibraryRepository,
    private val scope: CoroutineScope,
    /** Called before playing: read-aloud stops. */
    private val beforePlay: () -> Unit = {},
) {
    private val _state = MutableStateFlow(AudiobookState())
    val state: StateFlow<AudiobookState> = _state.asStateFlow()

    private var exo: ExoPlayer? = null
    private var ticker: Job? = null
    private var sleep: Job? = null
    private var playingSince: Long? = null

    /**
     * A controller connected to [AudiobookService] while a book is loaded. Android shows a
     * session's media controls (the notification, the media panel in quick settings, the lock
     * screen) only once something has connected to it; starting the service alone isn't enough.
     */
    private var controller: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    private fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, AudiobookService::class.java))
        controller = MediaController.Builder(context, token).buildAsync()
    }

    private fun disconnect() {
        controller?.let(MediaController::releaseFuture)
        controller = null
    }

    /** The player, made on first use (the service wraps it in a media session). */
    fun player(): ExoPlayer = exo ?: ExoPlayer.Builder(context)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(SKIP_MS)
        .setSeekForwardIncrementMs(SKIP_MS)
        .build()
        .also { p ->
            exo = p
            p.addListener(listener)
        }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(playing = isPlaying) }
            countTime(isPlaying)
            if (!isPlaying) save()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val s = _state.value
            val key = s.key ?: return
            val index = exo?.currentMediaItemIndex ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && index > 0) {
                scope.launch { repo.setChaptersRead(key, listOf(index - 1), true) }
            }
            _state.update { it.copy(chapter = index, positionMs = 0) }
            s.chapters.getOrNull(index)?.let { scope.launch { repo.recordVisit(key, index, it.title, VisitMode.LISTEN) } }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val key = _state.value.key ?: return
                val last = _state.value.chapters.lastIndex
                scope.launch { repo.saveProgress(key, last, 0, 0, 1f) }
            }
        }
    }

    /** Plays [key] from [chapter] (its saved place), or from where it was left. */
    fun play(key: String, chapter: Int? = null) {
        val current = _state.value
        if (current.key == key && chapter == null) {
            player().play()
            return
        }
        beforePlay()
        _state.update { it.copy(loading = true, error = null) }
        scope.launch {
            val book = repo.open(key).getOrNull() as? StreamBook
            if (book == null) {
                _state.update { it.copy(loading = false, error = "This audiobook couldn't be opened") }
                return@launch
            }
            val saved = repo.progress(key)
            val start = (chapter ?: saved?.chapterIndex ?: 0).coerceIn(0, (book.installments.size - 1).coerceAtLeast(0))
            val at = saved?.takeIf { it.chapterIndex == start && it.chapterFraction < 0.995f }?.charOffset?.toLong() ?: 0L
            val items = book.installments.mapNotNull { installment ->
                val stream = book.streams(installment).getOrNull()?.streams?.firstOrNull() ?: return@mapNotNull null
                MediaItem.Builder()
                    .setUri(stream.url)
                    .setMediaId("$key#${installment.key}")
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(stream.startMs ?: 0)
                            .apply { stream.endMs?.let { setEndPositionMs(it) } }
                            .build(),
                    )
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(installment.title)
                            .setArtist(book.entry.title)
                            .setAlbumTitle(book.entry.title)
                            .setArtworkUri(book.entry.coverUrl?.let(Uri::parse))
                            .build(),
                    )
                    .build()
            }
            if (items.isEmpty()) {
                _state.update { it.copy(loading = false, error = "This audiobook has nothing to play") }
                return@launch
            }
            val info = repo.withLibraryInfo(book.entry)
            _state.value = AudiobookState(
                key = key,
                title = info.title,
                authors = info.authors,
                coverUrl = info.coverUrl,
                chapters = book.installments,
                chapter = start,
                speed = current.speed,
            )
            connect()
            val p = player()
            p.setMediaItems(items, start, at)
            p.setPlaybackSpeed(current.speed)
            p.prepare()
            p.play()
            repo.recordVisit(key, start, book.installments[start].title, VisitMode.LISTEN)
            startTicker()
        }
    }

    fun toggle() {
        val p = exo ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun pause() {
        exo?.pause()
    }

    fun seekTo(positionMs: Long) {
        exo?.seekTo(positionMs.coerceAtLeast(0))
        _state.update { it.copy(positionMs = positionMs) }
    }

    fun skip(byMs: Long) {
        val p = exo ?: return
        seekTo((p.currentPosition + byMs).coerceIn(0, p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
    }

    fun chapter(index: Int) {
        val p = exo ?: return
        if (index in 0 until p.mediaItemCount) p.seekTo(index, 0)
    }

    fun setSpeed(speed: Float) {
        exo?.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    /** Pauses after [minutes] (null: no timer). */
    fun sleepIn(minutes: Int?) {
        sleep?.cancel()
        if (minutes == null) {
            _state.update { it.copy(sleepAt = null) }
            return
        }
        val at = System.currentTimeMillis() + minutes * 60_000L
        _state.update { it.copy(sleepAt = at) }
        sleep = scope.launch {
            delay(minutes * 60_000L)
            exo?.pause()
            _state.update { it.copy(sleepAt = null) }
        }
    }

    /** Stops and forgets the book (the notification goes). */
    fun stop() {
        save()
        exo?.stop()
        exo?.clearMediaItems()
        disconnect()
        ticker?.cancel()
        sleep?.cancel()
        _state.value = AudiobookState(speed = _state.value.speed)
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            var n = 0
            while (isActive) {
                delay(TICK_MS)
                val p = exo ?: continue
                _state.update { it.copy(positionMs = p.currentPosition, durationMs = p.duration.coerceAtLeast(0)) }
                if (p.isPlaying && ++n % (SAVE_MS / TICK_MS).toInt() == 0) save()
            }
        }
    }

    private fun save() {
        val p = exo ?: return
        val key = _state.value.key ?: return
        val index = p.currentMediaItemIndex
        val position = p.currentPosition
        val duration = p.duration
        if (duration <= 0) return
        scope.launch { repo.saveProgress(key, index, 0, position.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), position.toFloat() / duration) }
    }

    private fun countTime(playing: Boolean) {
        val key = _state.value.key ?: return
        if (playing) {
            playingSince = System.currentTimeMillis()
        } else {
            val since = playingSince ?: return
            playingSince = null
            scope.launch { repo.addTime(key, VisitMode.LISTEN, System.currentTimeMillis() - since) }
        }
    }

    companion object {
        const val SKIP_MS = 30_000L
        private const val TICK_MS = 500L
        private const val SAVE_MS = 5_000L
    }
}

/** Keeps audiobooks playing in the background, with their notification and media controls. */
class AudiobookService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val books = (application as AudiobookHost).audiobooks
        val builder = MediaSession.Builder(this, books.player()).setId("audiobook")
        // Tapping the media controls opens Sylph (where the audiobook's mini player is).
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            launch.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            builder.setSessionActivity(PendingIntent.getActivity(this, 1, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        session = builder.build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        // The player belongs to [Audiobooks] and is kept; only the session goes.
        session?.release()
        session = null
        super.onDestroy()
    }
}
