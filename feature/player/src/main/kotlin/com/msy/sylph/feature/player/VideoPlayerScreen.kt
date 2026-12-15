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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.StreamBook
import com.msy.sylph.core.model.SubtitleTrack
import kotlin.math.abs
import kotlinx.coroutines.delay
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
) : ViewModel() {
    data class State(
        val title: String = "",
        val episodes: List<Installment> = emptyList(),
        val episode: Int = 0,
        /** The streams to choose from (a source's qualities); the first plays. */
        val streams: List<Stream> = emptyList(),
        val subtitles: List<SubtitleTrack> = emptyList(),
        val chosen: Int = 0,
        val startMs: Long = 0,
        val error: String? = null,
        val loading: Boolean = true,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var book: StreamBook? = null
    private var watchedSince = System.currentTimeMillis()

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
            val saved = repo.progress(key)
            val episode = (startEpisode ?: saved?.chapterIndex ?: 0).coerceIn(0, (streams.installments.size - 1).coerceAtLeast(0))
            // A finished episode starts over; otherwise where it was left.
            val at = saved?.takeIf { it.chapterIndex == episode && it.chapterFraction < 0.98f }?.charOffset?.toLong() ?: 0L
            load(episode, at)
        }
    }

    fun load(episode: Int, startMs: Long = 0) {
        val book = book ?: return
        val installment = book.installments.getOrNull(episode) ?: return
        _state.update { it.copy(episode = episode, loading = true, error = null, streams = emptyList()) }
        viewModelScope.launch {
            book.streams(installment)
                .onSuccess { content ->
                    if (content.streams.isEmpty()) {
                        _state.update { it.copy(loading = false, error = "No video was found for this episode") }
                    } else {
                        _state.update { it.copy(loading = false, streams = content.streams, subtitles = content.subtitles, chosen = 0, startMs = startMs) }
                        repo.recordVisit(key, episode, installment.title, VisitMode.WATCH)
                    }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "The episode couldn't be loaded") } }
        }
    }

    fun choose(index: Int, positionMs: Long) = _state.update { it.copy(chosen = index, startMs = positionMs) }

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
    }
}

/**
 * Plays a video file or a source's episode with Media3: tracks and speed in the player's
 * settings, swipes for brightness (left) and volume (right), picture-in-picture, the next
 * episode after this one, and "Open in another player".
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
    val vm: VideoPlayerViewModel = viewModel(key = "video:$bookKey#$episode") { VideoPlayerViewModel(repo, bookKey, episode) }
    val state by vm.state.collectAsStateWithLifecycle()
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var menu by remember { mutableStateOf(false) }
    var playError by remember { mutableStateOf<String?>(null) }

    // Landscape and full screen while watching.
    DisposableEffect(activity) {
        val window = activity?.window
        val before = activity?.requestedOrientation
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
    val stream = state.streams.getOrNull(state.chosen)
    DisposableEffect(stream, state.subtitles) {
        if (stream == null) return@DisposableEffect onDispose { }
        playError = null
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(stream.headers)
        stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { http.setUserAgent(it.value) }
        val exo = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        exo.setMediaItem(mediaItem(stream, state.subtitles, state.title), state.startMs)
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    vm.save(exo.duration, exo.duration)
                    if (state.episode < state.episodes.lastIndex) vm.load(state.episode + 1)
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
            state.loading || stream == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            setShowSubtitleButton(true)
                            setShowNextButton(false)
                            setShowPreviousButton(false)
                            keepScreenOn = true
                            setOnTouchListener(swipeControls(ctx, this))
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize(),
                )
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        // A shade behind the title and buttons, so white icons show on bright pictures.
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(state.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        if (state.episodes.size > 1) {
                            Text(
                                state.episodes.getOrNull(state.episode)?.title.orEmpty(),
                                color = Color.White.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    if (state.episode < state.episodes.lastIndex) {
                        IconButton(onClick = { vm.load(state.episode + 1) }) { Icon(SylphIcons.SkipNext, contentDescription = "Next episode", tint = Color.White) }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More", tint = Color.White) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (state.streams.size > 1) {
                                state.streams.forEachIndexed { i, s ->
                                    DropdownMenuItem(
                                        text = { Text(s.label) },
                                        leadingIcon = { if (i == state.chosen) Icon(SylphIcons.Check, contentDescription = null) },
                                        onClick = {
                                            menu = false
                                            vm.choose(i, player?.currentPosition ?: 0)
                                        },
                                    )
                                }
                            }
                            DropdownMenuItem(
                                text = { Text("Open in another player") },
                                leadingIcon = { Icon(SylphIcons.OpenInNew, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    val position = player?.currentPosition ?: 0
                                    player?.pause()
                                    try {
                                        external.launch(Intent.createChooser(externalIntent(stream, state.title, position), "Play with"))
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(context, "No other video player is installed", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                                DropdownMenuItem(
                                    text = { Text("Picture-in-picture") },
                                    onClick = {
                                        menu = false
                                        val size = player?.videoSize
                                        val ratio = if (size != null && size.width > 0 && size.height > 0) {
                                            Rational(size.width, size.height).coerceRatio()
                                        } else {
                                            Rational(16, 9)
                                        }
                                        runCatching { activity.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
                                    },
                                )
                            }
                        }
                    }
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

/** Vertical swipes: brightness on the left half, volume on the right; taps go to the player. */
private fun swipeControls(context: Context, view: PlayerView): (android.view.View, MotionEvent) -> Boolean {
    val activity = context.findActivity()
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    var swiping = false
    var brightness = -1f
    var volume = 0f
    val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                swiping = false
                brightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.5f
                volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                return false
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                val start = e1 ?: return false
                val travelled = start.y - e2.y
                if (!swiping && (abs(travelled) < SWIPE_SLOP || abs(e2.x - start.x) > abs(travelled))) return false
                swiping = true
                val share = travelled / view.height.coerceAtLeast(1)
                if (start.x < view.width / 2f) {
                    val window = activity?.window ?: return true
                    window.attributes = window.attributes.apply { screenBrightness = (brightness + share).coerceIn(0.01f, 1f) }
                } else {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (volume + share * max).toInt().coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
                }
                return true
            }
        },
    )
    return { _, event ->
        detector.onTouchEvent(event)
        if (swiping) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) swiping = false
            true
        } else {
            // Taps go on to the player, which shows and hides its controls.
            false
        }
    }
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
private const val SWIPE_SLOP = 40f
