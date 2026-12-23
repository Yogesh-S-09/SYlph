@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.msy.sylph.feature.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.withFfmpegSubtitles
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.VideoChapter
import com.msy.sylph.core.model.StreamBook
import com.msy.sylph.core.model.SubtitleTrack
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class VideoPlayerViewModel(
    private val repo: LibraryRepository,
    private val key: String,
    startEpisode: Int?,
    private val prefs: android.content.SharedPreferences? = null,
) : ViewModel() {
    data class State(
        val title: String = "",
        /** The series' cover (a file or an address), for Android's media controls. */
        val cover: String? = null,
        val episodes: List<Installment> = emptyList(),
        val episode: Int = 0,
        /** The streams to choose from (a source's qualities); the first plays. */
        val streams: List<Stream> = emptyList(),
        val subtitles: List<SubtitleTrack> = emptyList(),
        val chosen: Int = 0,
        val startMs: Long = 0,
        val error: String? = null,
        val loading: Boolean = true,
        /** Several videos and none chosen yet: the list to choose from shows. */
        val picking: Boolean = false,
        /** Ask which video to play when an episode has several (the player's menu turns it off). */
        val ask: Boolean = true,
        /** The episode is downloaded: it plays from the phone. */
        val offline: VideoDownloader.Offline? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var book: StreamBook? = null
    private var watchedSince = System.currentTimeMillis()

    /** The video last chosen by hand: the next episodes play the one of the same name (else quality), unasked. */
    private var lastChoice: Stream? = null

    init {
        _state.update { it.copy(ask = prefs?.getBoolean(ASK, true) ?: true) }
    }

    fun setAsk(ask: Boolean) {
        prefs?.edit()?.putBoolean(ASK, ask)?.apply()
        _state.update { it.copy(ask = ask) }
    }

    init {
        viewModelScope.launch {
            val opened = repo.open(key).getOrElse { e ->
                _state.update { it.copy(loading = false, error = e.message ?: "The video couldn't be opened") }
                return@launch
            }
            val streams = opened as? StreamBook ?: run {
                _state.update { it.copy(loading = false, error = "${opened.entry.title} isn't a video") }
                return@launch
            }
            book = streams
            _state.update { it.copy(title = streams.entry.title, episodes = streams.installments) }
            val cover = repo.coverPath(key) ?: streams.entry.coverUrl
            _state.update { it.copy(cover = cover) }
            val saved = repo.progress(key)
            val episode = (startEpisode ?: saved?.chapterIndex ?: 0).coerceIn(0, (streams.installments.size - 1).coerceAtLeast(0))
            load(episode)
        }
    }

    /**
     * Where [episode] starts: where it was left, but from the beginning once it's watched (or
     * was left in its ending), so a watched episode plays again instead of stopping at its end.
     */
    private suspend fun startOf(episode: Int): Long {
        val mine = repo.chapterProgress(key, episode)
        if (mine?.read == true) return 0L
        val last = repo.progress(key)?.takeIf { it.chapterIndex == episode }
        if (last != null) return if (last.chapterFraction >= STARTS_OVER) 0L else last.charOffset.toLong()
        return mine?.takeIf { it.furthest < STARTS_OVER }?.charOffset?.toLong() ?: 0L
    }

    /** Plays [episode] from [startMs], or from where it was left ([startOf]). */
    fun load(episode: Int, startMs: Long? = null) {
        val book = book ?: return
        val installment = book.installments.getOrNull(episode) ?: return
        _state.update { it.copy(episode = episode, loading = true, error = null, streams = emptyList(), offline = null) }
        viewModelScope.launch {
            @Suppress("NAME_SHADOWING")
            val startMs = startMs ?: startOf(episode)
            (repo.episodeDownloads as? VideoDownloader)?.offline(key, installment.key)?.let { offline ->
                val uri = offline.item.localConfiguration?.uri?.toString().orEmpty()
                _state.update {
                    it.copy(loading = false, streams = listOf(Stream(uri, "Downloaded · ${offline.label}")), subtitles = emptyList(), chosen = 0, startMs = startMs, picking = false, offline = offline)
                }
                repo.recordVisit(key, episode, installment.title, VisitMode.WATCH)
                return@launch
            }
            book.streams(installment)
                .onSuccess { content ->
                    if (content.streams.isEmpty()) {
                        _state.update { it.copy(loading = false, error = "No video was found for this episode") }
                    } else {
                        val same = lastChoice?.let { last ->
                            content.streams.indexOfFirst { it.label == last.label }.takeIf { it >= 0 }
                                ?: last.quality?.let { q -> content.streams.indexOfFirst { it.quality == q } }?.takeIf { it >= 0 }
                        }
                        val pick = _state.value.ask && content.streams.size > 1 && same == null
                        _state.update {
                            it.copy(loading = false, streams = content.streams, subtitles = content.subtitles, chosen = same ?: 0, startMs = startMs, picking = pick)
                        }
                        repo.recordVisit(key, episode, installment.title, VisitMode.WATCH)
                    }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "The episode couldn't be loaded") } }
        }
    }

    fun choose(index: Int, positionMs: Long) {
        lastChoice = _state.value.streams.getOrNull(index)
        _state.update { it.copy(chosen = index, startMs = if (it.picking) it.startMs else positionMs, picking = false) }
    }

    /** Where watching continues; the last seconds count as finished. */
    fun save(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val s = _state.value
        val fraction = if (durationMs - positionMs < FINISHED_MS) 1f else positionMs.toFloat() / durationMs
        viewModelScope.launch {
            repo.saveProgress(key, s.episode, 0, positionMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), fraction)
        }
    }

    fun watched() {
        val now = System.currentTimeMillis()
        val spent = now - watchedSince
        watchedSince = now
        viewModelScope.launch { repo.addTime(key, VisitMode.WATCH, spent) }
    }

    fun resumed() {
        watchedSince = System.currentTimeMillis()
    }

    private companion object {
        const val FINISHED_MS = 20_000L
        /** Left this far into an episode (its ending), it plays from the start next time. */
        const val STARTS_OVER = 0.9f
        const val ASK = "askWhichVideo"
    }
}

/**
 * Plays a video file or a source's episode with Media3 under Sylph's own controls
 * ([VideoPlayerUi]): the source's dubs in files of their own play along, the next episode
 * follows, and "Open in another player" hands it on.
 */
@Composable
fun VideoPlayerScreen(
    repo: LibraryRepository,
    bookKey: String,
    episode: Int?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val vm: VideoPlayerViewModel = viewModel(key = "video:$bookKey#$episode") {
        VideoPlayerViewModel(repo, bookKey, episode, context.getSharedPreferences("video_player", android.content.Context.MODE_PRIVATE))
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings = remember(context) { PlayerSettings(context.getSharedPreferences("video_player", android.content.Context.MODE_PRIVATE)) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playError by remember { mutableStateOf<String?>(null) }

    // Landscape and full screen while watching.
    DisposableEffect(activity) {
        val window = activity?.window
        // Entered again before leaving (a screen transition), this would be our own landscape: never go back to that.
        val before = activity?.requestedOrientation?.takeUnless { it == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(WindowInsetsCompat.Type.systemBars())
        vm.resumed()
        onDispose {
            insets?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            activity?.requestedOrientation = before ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            vm.watched()
        }
    }

    // The player, made again for each stream (headers differ between sources' hosters).
    val stream = state.streams.getOrNull(state.chosen)?.takeUnless { state.picking }
    DisposableEffect(stream, state.subtitles, state.offline) {
        if (stream == null) return@DisposableEffect onDispose { }
        playError = null
        val offline = state.offline
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(stream.headers)
        stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { http.setUserAgent(it.value) }
        val dataSource = offline?.dataSource ?: DefaultDataSource.Factory(context, http)
        val plain = DefaultMediaSourceFactory(dataSource)
        // Styled (ASS) subtitles in the file are drawn by libass, as mpv does: signs, karaoke and
        // drawings in their places, instead of ExoPlayer printing their codes as text.
        val factory = plain.withFfmpegSubtitles(dataSource)
        val exo = ExoPlayer.Builder(context)
            // A decoder the phone has trouble with gives way to another (a software one) instead of failing.
            .setRenderersFactory(
                // The phone's decoders first; FFmpeg for audio it can't decode (E-AC-3, DTS, TrueHD), as mpv does in Aniyomi.
                NextRenderersFactory(context)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                    .setEnableDecoderFallback(true),
            )
            .setMediaSourceFactory(factory)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        if (offline != null) {
            exo.setMediaItem(offline.item, state.startMs)
        } else {
            val main = factory.createMediaSource(mediaItem(stream, stream.subtitles.ifEmpty { state.subtitles }, state.title))
            // Dubs in files of their own play along with the video; the Audio button chooses between them.
            val dubs = stream.audio.map { a ->
                plain.createMediaSource(
                    MediaItem.Builder().setUri(a.url).apply { if (a.url.substringBefore('?').endsWith(".m3u8", true)) setMimeType(MimeTypes.APPLICATION_M3U8) }.build(),
                )
            }
            exo.setMediaSource(if (dubs.isEmpty()) main else MergingMediaSource(true, true, main, *dubs.toTypedArray()), state.startMs)
        }
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    vm.save(exo.duration, exo.duration)
                    if (settings.autoNext && state.episode < state.episodes.lastIndex) vm.load(state.episode + 1)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                playError = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                        "This phone can't decode this video's format. Try another player."
                    else -> error.message ?: "The video couldn't be played"
                }
            }
        })
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        onDispose {
            vm.save(exo.currentPosition, exo.duration)
            exo.release()
            if (player === exo) player = null
        }
    }

    // Android's media controls (quick settings, the lock screen, a watch) show the episode
    // while it plays, as for music.
    val episodeName = state.episodes.getOrNull(state.episode)?.title
    DisposableEffect(player, state.title, episodeName, state.cover) {
        val p = player ?: return@DisposableEffect onDispose { }
        val link = VideoSessionService.attach(context, p, state.title, episodeName, state.cover)
        onDispose { link.close() }
    }

    // Chapters the file itself carries (MKV), when the source sent none: mpv shows these in Aniyomi.
    var fileChapters by remember(stream, state.offline) { mutableStateOf<List<VideoChapter>>(emptyList()) }
    LaunchedEffect(stream, state.offline) {
        if (stream == null || stream.chapters.isNotEmpty()) return@LaunchedEffect
        val offline = state.offline
        val factory = offline?.dataSource ?: DefaultDataSource.Factory(
            context,
            DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(stream.headers).apply {
                stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { setUserAgent(it.value) }
            },
        )
        val uri = offline?.item?.localConfiguration?.uri?.toString() ?: stream.url
        fileChapters = withContext(Dispatchers.IO) { MatroskaChapters.read(factory, uri) }
    }

    // Where it is, every few seconds.
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (isActive) {
            delay(SAVE_EVERY_MS)
            if (p.isPlaying) vm.save(p.currentPosition, p.duration)
        }
    }

    val external = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // VLC and MX Player say where they stopped.
        val data = result.data ?: return@rememberLauncherForActivityResult
        val position = data.getLongExtra("extra_position", -1).takeIf { it >= 0 } ?: data.getIntExtra("position", -1).toLong().takeIf { it >= 0 }
        val duration = data.getLongExtra("extra_duration", -1).takeIf { it > 0 } ?: data.getIntExtra("duration", -1).toLong()
        if (position != null && duration > 0) vm.save(position, duration)
    }

    BackHandler { onBack() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            state.error != null -> Problem(state.error!!, onBack)
            // Until it plays: the player's own top bar, and its Video panel finding (or offering) the videos.
            state.picking || state.loading || stream == null || player == null -> PlayerLoading(
                title = state.title,
                episodeTitle = state.episodes.getOrNull(state.episode)?.title?.takeIf { state.episodes.size > 1 },
                streams = state.streams.takeIf { state.picking },
                finding = state.loading,
                onChoose = { vm.choose(it, 0) },
                onBack = onBack,
            )
            else -> {
                val p = player
                if (p != null) {
                    VideoPlayerUi(
                        player = p,
                        settings = settings,
                        title = state.title,
                        episodeTitle = state.episodes.getOrNull(state.episode)?.title?.takeIf { state.episodes.size > 1 },
                        chapters = stream.chapters.ifEmpty { fileChapters },
                        streams = state.streams,
                        chosen = state.chosen,
                        externalAudio = if (state.offline == null) stream.audio else emptyList(),
                        ask = state.ask,
                        hasPrevious = state.episode > 0,
                        hasNext = state.episode < state.episodes.lastIndex,
                        onPrevious = { vm.load(state.episode - 1) },
                        onNext = { vm.load(state.episode + 1) },
                        onChooseStream = { vm.choose(it, p.currentPosition) },
                        onAsk = vm::setAsk,
                        onOpenElsewhere = {
                            val position = p.currentPosition
                            p.pause()
                            try {
                                external.launch(Intent.createChooser(externalIntent(stream, state.title, position), "Play with"))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "No other video player is installed", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onPictureInPicture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                            {
                                val size = p.videoSize
                                val ratio = if (size.width > 0 && size.height > 0) Rational(size.width, size.height).coerceRatio() else Rational(16, 9)
                                runCatching { activity.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
                            }
                        } else {
                            null
                        },
                        onBack = onBack,
                    )
                }
                playError?.let { message ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    ) {
                        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onErrorContainer)
                            Row {
                                TextButton(onClick = {
                                    playError = null
                                    player?.prepare()
                                    player?.play()
                                }) { Text("Try again") }
                                TextButton(onClick = {
                                    external.launch(Intent.createChooser(externalIntent(stream, state.title, player?.currentPosition ?: 0), "Play with"))
                                }) { Text("Another player") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** PiP accepts ratios between 1:2.39 and 2.39:1. */
private fun Rational.coerceRatio(): Rational = when {
    toFloat() > 2.39f -> Rational(239, 100)
    toFloat() < 1 / 2.39f -> Rational(100, 239)
    else -> this
}

private fun mediaItem(stream: Stream, subtitles: List<SubtitleTrack>, title: String): MediaItem {
    val builder = MediaItem.Builder().setUri(stream.url).setMediaId(stream.url)
    builder.setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(title).build())
    when {
        stream.mimeType?.contains("mpegurl", true) == true || stream.url.substringBefore('?').endsWith(".m3u8", true) -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        stream.mimeType?.contains("dash", true) == true || stream.url.substringBefore('?').endsWith(".mpd", true) -> builder.setMimeType(MimeTypes.APPLICATION_MPD)
    }
    if (stream.startMs != null || stream.endMs != null) {
        builder.setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(stream.startMs ?: 0)
                .apply { stream.endMs?.let { setEndPositionMs(it) } }
                .build(),
        )
    }
    builder.setSubtitleConfigurations(
        subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(
                    when {
                        s.url.substringBefore('?').endsWith(".srt", true) -> MimeTypes.APPLICATION_SUBRIP
                        s.url.substringBefore('?').endsWith(".ass", true) || s.url.substringBefore('?').endsWith(".ssa", true) -> MimeTypes.TEXT_SSA
                        else -> MimeTypes.TEXT_VTT
                    },
                )
                .setLanguage(s.language)
                .setLabel(s.label)
                .build()
        },
    )
    return builder.build()
}

/**
 * VLC, mpv, MX Player and Just Player read these: title, start position, and (MX) the
 * request headers some hosters need.
 */
private fun externalIntent(stream: Stream, title: String, positionMs: Long): Intent =
    Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(stream.url), stream.mimeType?.takeIf { '*' !in it } ?: "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        putExtra("title", title)
        putExtra("position", positionMs.toInt())
        putExtra("return_result", true)
        putExtra("from_start", false)
        if (stream.headers.isNotEmpty()) putExtra("headers", stream.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
    }

@Composable
private fun Problem(message: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = Color.White, textAlign = TextAlign.Center)
        Button(onClick = onBack) { Text("Back") }
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private const val SAVE_EVERY_MS = 5_000L
