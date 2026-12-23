@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.msy.sylph.feature.player

import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent as AndroidKeyEvent
import android.view.LayoutInflater
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.AudioTrack
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.VideoChapter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How the picture fills the screen; pinching zooms on top of it. */
internal enum class Aspect(val label: String) { FIT("Fit"), CROP("Crop"), STRETCH("Stretch"), ORIGINAL("100%"), CUSTOM("Custom") }

/** The player's choices, kept between videos (SharedPreferences "video_player"). */
@Stable
internal class PlayerSettings(private val p: SharedPreferences) {
    var skipSeconds by pref(p.getInt("skipSeconds", 85)) { p.edit().putInt("skipSeconds", it).apply() }
    var tapSeconds by pref(p.getInt("doubleTapSeconds", 10)) { p.edit().putInt("doubleTapSeconds", it).apply() }
    var aspect by pref(Aspect.entries.getOrElse(p.getInt("aspect", 0)) { Aspect.FIT }) { p.edit().putInt("aspect", it.ordinal).apply() }
    var speed by pref(p.getFloat("speed", 1f)) { p.edit().putFloat("speed", it).apply() }
    var holdSpeed by pref(p.getFloat("holdSpeed", 2f)) { p.edit().putFloat("holdSpeed", it).apply() }
    var subtitleScale by pref(p.getFloat("subtitleScale", 1f)) { p.edit().putFloat("subtitleScale", it).apply() }
    var subtitleBackground by pref(p.getBoolean("subtitleBackground", false)) { p.edit().putBoolean("subtitleBackground", it).apply() }
    var autoNext by pref(p.getBoolean("autoNext", true)) { p.edit().putBoolean("autoNext", it).apply() }
    /** The picture's size with Custom chosen: 1 = fitted to the screen. */
    var customZoom by pref(p.getFloat("customZoom", 1f)) { p.edit().putFloat("customZoom", it).apply() }

    private fun <T> pref(initial: T, save: (T) -> Unit) = object : ReadWriteProperty<Any?, T> {
        val state = mutableStateOf(initial)
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            save(value)
        }
    }
}

private enum class Sheet { SUBTITLES, AUDIO, VIDEO, PICTURE, SPEED, CHAPTERS, SKIP }

/**
 * The video and Sylph's own controls over it, after Aniyomi's player: title and track buttons
 * (subtitles, audio, video, speed) on top; previous / seek / play / next in the middle; a seek
 * bar split at the video's chapters, lock, picture size, rotation, picture-in-picture and a
 * skip button below. Gestures: tap shows the controls, double tap seeks (middle: pause), hold
 * plays faster, vertical swipes set brightness (left) and volume (right; the phone's own
 * volume panel stays away, the volume keys too), each shown across the screen from the finger, horizontal swipes seek, pinch zooms.
 */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun VideoPlayerUi(
    player: ExoPlayer,
    settings: PlayerSettings,
    title: String,
    episodeTitle: String?,
    chapters: List<VideoChapter>,
    streams: List<Stream>,
    chosen: Int,
    externalAudio: List<AudioTrack>,
    ask: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onChooseStream: (Int) -> Unit,
    onAsk: (Boolean) -> Unit,
    onOpenElsewhere: () -> Unit,
    onPictureInPicture: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    val maxVolume = remember(audio) { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    var shown by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var unlockShown by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var menu by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var level by remember { mutableStateOf<Pair<Boolean, Float>?>(null) } // brightness?, 0..1
    var holding by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var layoutTick by remember { mutableIntStateOf(0) }

    var position by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var buffering by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf(player.currentTracks) }
    var videoSize by remember { mutableStateOf(player.videoSize) }
    var inPip by remember { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }

            override fun onTracksChanged(t: Tracks) {
                tracks = t
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }
        }
        player.addListener(listener)
        player.setPlaybackSpeed(settings.speed)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (isActive) {
            position = player.currentPosition
            duration = player.duration.takeIf { it > 0 } ?: 0
            buffered = player.bufferedPosition
            delay(POLL_MS)
        }
    }
    DisposableEffect(activity) {
        val a = activity as? ComponentActivity
        val listener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        a?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { a?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    // The controls hide themselves while the video plays.
    LaunchedEffect(shown, playing, sheet, menu, touchedAt, scrubMs) {
        if (shown && playing && sheet == null && !menu && scrubMs == null) {
            delay(HIDE_AFTER_MS)
            shown = false
        }
    }
    LaunchedEffect(unlockShown, touchedAt) {
        if (unlockShown) {
            delay(HIDE_AFTER_MS)
            unlockShown = false
        }
    }
    LaunchedEffect(hint, level) {
        if (hint != null || level != null) {
            delay(HINT_MS)
            hint = null
            level = null
        }
    }

    fun seekTo(ms: Long) {
        val end = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo(ms.coerceIn(0, end))
        position = player.currentPosition
    }

    fun setVolume(value: Float) {
        val v = value.coerceIn(0f, maxVolume.toFloat())
        // No FLAG_SHOW_UI: the phone's volume panel would cover the video.
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v.roundToInt(), 0)
        level = false to v / maxVolume
    }

    fun brightnessNow(): Float = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 }
        ?: runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f).coerceIn(0.01f, 1f)

    fun setBrightness(value: Float) {
        val window = activity?.window ?: return
        val v = value.coerceIn(0.01f, 1f)
        window.attributes = window.attributes.apply { screenBrightness = v }
        level = true to v
    }

    val currentChapter = chapterAt(chapters, scrubMs ?: position)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    // What each gesture started from.
    var dragFrom by remember { mutableFloatStateOf(0f) }
    var seekFrom by remember { mutableLongStateOf(0L) }
    var tapSeek by remember { mutableIntStateOf(0) }
    var speedBefore by remember { mutableFloatStateOf(1f) }
    val gestures = rememberUpdatedState(
        object : PlayerGestures {
            override val active get() = sheet == null && !locked && !inPip
            override val locked get() = locked

            override fun tap() {
                touchedAt = System.nanoTime()
                if (locked) unlockShown = !unlockShown else shown = !shown
            }

            override fun doubleTap(side: Int, streak: Boolean) {
                touchedAt = System.nanoTime()
                if (side == 0) {
                    if (player.isPlaying) player.pause() else player.play()
                    return
                }
                tapSeek = if (streak && (tapSeek > 0) == (side > 0)) tapSeek + side * settings.tapSeconds else side * settings.tapSeconds
                seekTo(player.currentPosition + side * settings.tapSeconds * 1000L)
                hint = (if (tapSeek > 0) "▸▸  +" else "◂◂  −") + "${abs(tapSeek)} s"
            }

            override fun hold(on: Boolean) {
                holding = on
                if (on) {
                    speedBefore = player.playbackParameters.speed
                    player.setPlaybackSpeed(settings.holdSpeed)
                    if (!player.isPlaying) player.play()
                } else {
                    player.setPlaybackSpeed(speedBefore)
                }
            }

            override fun vertical(left: Boolean, fraction: Float, first: Boolean) {
                // As Aniyomi: brightness on the left, volume on the right.
                if (left) {
                    if (first) dragFrom = brightnessNow()
                    setBrightness(dragFrom + fraction)
                } else {
                    if (first) dragFrom = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    setVolume(dragFrom + fraction * maxVolume * 1.2f)
                }
            }

            override fun horizontal(fraction: Float, first: Boolean) {
                if (first) seekFrom = player.currentPosition
                val target = (seekFrom + (fraction * SWIPE_SEEK_MS).toLong()).coerceIn(0, duration.coerceAtLeast(0))
                scrubMs = target
                val delta = (target - seekFrom) / 1000
                hint = "${if (delta >= 0) "+" else "−"}${abs(delta)} s  ·  ${formatTime(target)}"
            }

            override fun horizontalEnd() {
                scrubMs?.let(::seekTo)
                scrubMs = null
            }

            override fun zoom(by: Float) {
                if (settings.aspect == Aspect.CUSTOM) {
                    // Custom: the pinch sets the size that is kept for the next videos.
                    settings.customZoom = (settings.customZoom * by).coerceIn(CUSTOM_ZOOM_MIN, CUSTOM_ZOOM_MAX)
                    hint = "Zoom ${zoomText(settings.customZoom)}"
                    return
                }
                zoom = (zoom * by).coerceIn(0.5f, 4f)
                hint = "Zoom ${"%.1f".format(Locale.ROOT, zoom)}×"
            }
        },
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                // The volume keys move Sylph's own volume bar, not the phone's panel.
                val code = e.key.nativeKeyCode
                if (code != AndroidKeyEvent.KEYCODE_VOLUME_UP && code != AndroidKeyEvent.KEYCODE_VOLUME_DOWN) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) {
                    val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    setVolume(now + if (code == AndroidKeyEvent.KEYCODE_VOLUME_UP) 1 else -1)
                }
                true
            }
            .playerGestures(gestures),
    ) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.sylph_video_view, null) as PlayerView).also { v ->
                    v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutTick++ }
                }
            },
            update = { v ->
                if (v.player !== player) v.player = player
                v.resizeMode = when (settings.aspect) {
                    Aspect.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    Aspect.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                val surface = v.videoSurfaceView
                @Suppress("UNUSED_EXPRESSION") layoutTick
                val base = when {
                    settings.aspect == Aspect.ORIGINAL && videoSize.width > 0 && (surface?.width ?: 0) > 0 -> videoSize.width / surface!!.width.toFloat()
                    settings.aspect == Aspect.CUSTOM -> settings.customZoom
                    else -> 1f
                }
                surface?.scaleX = base * zoom
                surface?.scaleY = base * zoom
                v.subtitleView?.apply {
                    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * settings.subtitleScale)
                    setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            if (settings.subtitleBackground) 0x99000000.toInt() else android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            if (settings.subtitleBackground) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null,
                        ),
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center).size(56.dp), color = Color.White)
        if (!inPip) {

        AnimatedVisibility(visible = shown && !locked, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                // Top: back, titles, tracks.
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                        .safeDrawingPadding()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        // The episode, and the picture's resolution as it plays (it changes with Auto quality).
                        val second = listOfNotNull(episodeTitle?.takeIf { it.isNotBlank() }, resolutionLabel(videoSize.width, videoSize.height)).joinToString("  ·  ")
                        if (second.isNotEmpty()) {
                            Text(second, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    TopButton(PlayerIcons.Subtitles, "Subtitles") { sheet = Sheet.SUBTITLES }
                    TopButton(PlayerIcons.Audio, "Audio") { sheet = Sheet.AUDIO }
                    TopButton(PlayerIcons.Quality, "Video and quality") { sheet = Sheet.VIDEO }
                    TopButton(PlayerIcons.Speed, "Speed") { sheet = Sheet.SPEED }
                    Box {
                        TopButton(SylphIcons.MoreVert, "More") { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Play the next episode by itself") },
                                leadingIcon = { if (settings.autoNext) Icon(SylphIcons.Check, contentDescription = null) },
                                onClick = { settings.autoNext = !settings.autoNext },
                            )
                            DropdownMenuItem(
                                text = { Text("Skip and double-tap lengths") },
                                onClick = {
                                    menu = false
                                    sheet = Sheet.SKIP
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open in another player") },
                                leadingIcon = { Icon(SylphIcons.OpenInNew, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    onOpenElsewhere()
                                },
                            )
                        }
                    }
                }

                // Middle: previous, back, play, forward, next.
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundButton(SylphIcons.SkipPrevious, "Previous episode", enabled = hasPrevious, onClick = onPrevious)
                    RoundButton(PlayerIcons.Rewind, "Back ${settings.tapSeconds} seconds") { seekTo(player.currentPosition - settings.tapSeconds * 1000L) }
                    Box(
                        Modifier
                            .size(72.dp)
                            .background(Color.Black.copy(alpha = 0.4f), CircleShape)
                            .clickable { if (player.isPlaying) player.pause() else player.play() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!buffering) {
                            Icon(if (playing) SylphIcons.Pause else SylphIcons.Play, contentDescription = if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(44.dp))
                        }
                    }
                    RoundButton(PlayerIcons.Forward, "Forward ${settings.tapSeconds} seconds") { seekTo(player.currentPosition + settings.tapSeconds * 1000L) }
                    RoundButton(SylphIcons.SkipNext, "Next episode", enabled = hasNext, onClick = onNext)
                }

                // Bottom: times, seek bar, the row of tools.
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
                        .safeDrawingPadding()
                        .padding(horizontal = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(scrubMs ?: position), color = Color.White, style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        Text(formatTime(duration), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                    SeekBar(
                        positionMs = scrubMs ?: position,
                        durationMs = duration,
                        bufferedMs = buffered,
                        chapters = chapters,
                        scrubbing = scrubMs != null,
                        onScrub = { scrubMs = it },
                        onSeek = { seekTo(it); scrubMs = null },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TopButton(PlayerIcons.Lock, "Lock the controls") {
                            locked = true
                            shown = false
                        }
                        TopButton(PlayerIcons.Aspect, "Picture size: ${settings.aspect.label}") {
                            settings.aspect = Aspect.entries[(settings.aspect.ordinal + 1) % Aspect.entries.size]
                            zoom = 1f
                            hint = settings.aspect.label
                            // Custom opens a small panel with its zoom slider.
                            if (settings.aspect == Aspect.CUSTOM) sheet = Sheet.PICTURE
                        }
                        TopButton(PlayerIcons.Rotate, "Rotate") {
                            activity?.let { a ->
                                a.requestedOrientation = if (a.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                }
                            }
                        }
                        if (chapters.isNotEmpty()) {
                            Row(
                                Modifier
                                    .padding(start = 4.dp)
                                    .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(50))
                                    .clickable { sheet = Sheet.CHAPTERS }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(PlayerIcons.Chapters, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Text(
                                    chapters.getOrNull(currentChapter)?.title ?: "Chapters",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 6.dp).widthIn(max = 200.dp),
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (onPictureInPicture != null) TopButton(PlayerIcons.PictureInPicture, "Picture-in-picture", onClick = onPictureInPicture)
                        val skip = settings.skipSeconds
                        Text(
                            "+$skip s",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(50))
                                .combinedClickable(
                                    onClickLabel = "Skip $skip seconds",
                                    onLongClick = { sheet = Sheet.SKIP },
                                    onClick = { seekTo(player.currentPosition + skip * 1000L) },
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        // An opening, ending or recap: one tap past it, controls shown or not.
        chapters.getOrNull(currentChapter)?.takeIf { it.kind != VideoChapter.Kind.OTHER && !locked }?.let { c ->
            val end = chapterEnd(chapters, currentChapter, duration)
            if (end != null && position < end - 1_000) {
                Surface(
                    color = Color.Black.copy(alpha = 0.7f),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .safeDrawingPadding()
                        // One place, controls shown or not: above the seek bar, clear of the +85 s button.
                        .padding(end = 16.dp, bottom = 120.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(50))
                        .clickable { seekTo(end) },
                ) {
                    Text(
                        when (c.kind) {
                            VideoChapter.Kind.OPENING -> "Skip opening"
                            VideoChapter.Kind.ENDING -> "Skip ending"
                            VideoChapter.Kind.RECAP -> "Skip recap"
                            VideoChapter.Kind.OTHER -> "Skip"
                        } + "  ▸▸",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }

        if (locked && unlockShown) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .safeDrawingPadding()
                    .padding(start = 24.dp)
                    .size(56.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                    .clickable {
                        locked = false
                        unlockShown = false
                        shown = true
                    },
                contentAlignment = Alignment.Center,
            ) { Icon(PlayerIcons.LockOpen, contentDescription = "Unlock the controls", tint = Color.White) }
        }

        if (holding) {
            Pill("${speedText(settings.holdSpeed)}  ▸▸", Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 24.dp))
        }
        hint?.let { Pill(it, Modifier.align(Alignment.Center).padding(bottom = 140.dp)) }
        level?.let { (brightness, value) ->
            LevelBar(
                icon = when {
                    brightness -> PlayerIcons.Brightness
                    value <= 0f -> PlayerIcons.VolumeOff
                    else -> PlayerIcons.Volume
                },
                value = value,
                modifier = Modifier
                    .align(if (brightness) Alignment.CenterEnd else Alignment.CenterStart) // across from the finger, so the hand doesn't cover it
                    .safeDrawingPadding()
                    .padding(horizontal = 40.dp),
            )
        }

        /** Fit, Crop, Stretch, 100% and Custom with its zoom slider: in the Video panel and its own. */
        val pictureOptions: @Composable ColumnScope.(heading: Boolean) -> Unit = { heading ->
            if (heading) Label("Picture")
            Chips(Aspect.entries, settings.aspect, { it.label }) {
                settings.aspect = it
                zoom = 1f
            }
            if (settings.aspect == Aspect.CUSTOM) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Zoom ${zoomText(settings.customZoom)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(96.dp))
                    Slider(
                        value = settings.customZoom,
                        onValueChange = { settings.customZoom = (Math.round(it * 20) / 20f).coerceIn(CUSTOM_ZOOM_MIN, CUSTOM_ZOOM_MAX) },
                        valueRange = CUSTOM_ZOOM_MIN..CUSTOM_ZOOM_MAX,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(Modifier.padding(horizontal = 8.dp)) {
                    listOf(1f, 1.25f, 1.5f, 2f).forEach { z ->
                        androidx.compose.material3.TextButton(onClick = { settings.customZoom = z }) { Text(zoomText(z)) }
                    }
                }
                Note("Pinch the video to change it too; Sylph keeps it for the next videos.")
            }
            if (zoom != 1f) OptionRow("Undo the zoom (${"%.1f".format(Locale.ROOT, zoom)}×)", selected = false) { zoom = 1f }
        }
        when (sheet) {
            null -> Unit
            Sheet.SUBTITLES -> SidePanel("Subtitles", onDismiss = { sheet = null }) {
                val options = trackOptions(tracks, C.TRACK_TYPE_TEXT, emptyList())
                val off = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || options.none { it.selected }
                OptionRow("Off", selected = off) { player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() }
                options.forEach { o -> OptionRow(o.label, o.detail, selected = o.selected && !off, enabled = o.supported) { player.select(o) } }
                if (options.isEmpty()) Note("This video has no subtitles.")
                Divider()
                Label("Text size")
                Chips(listOf(0.75f, 1f, 1.25f, 1.5f, 2f), settings.subtitleScale, { "${(it * 100).roundToInt()} %" }) { settings.subtitleScale = it }
                SwitchRow("Dark background", settings.subtitleBackground) { settings.subtitleBackground = it }
            }
            Sheet.AUDIO -> SidePanel("Audio", onDismiss = { sheet = null }) {
                val options = trackOptions(tracks, C.TRACK_TYPE_AUDIO, externalAudio)
                options.forEach { o -> OptionRow(o.label, o.detail, selected = o.selected, enabled = o.supported) { player.select(o) } }
                when {
                    options.isEmpty() -> Note("No audio track was found.")
                    options.size == 1 -> Note("This video has one audio track.")
                }
                if (options.any { !it.supported }) Note("Tracks shown dimmed are in a format this phone can't play; another player may.")
            }
            Sheet.VIDEO -> SidePanel("Video", onDismiss = { sheet = null }) {
                if (streams.size > 1) {
                    Label("Videos")
                    streams.forEachIndexed { i, s -> OptionRow(s.label, selected = i == chosen) { onChooseStream(i); sheet = null } }
                    SwitchRow("Ask which video to play", ask, onAsk)
                    Divider()
                }
                val options = trackOptions(tracks, C.TRACK_TYPE_VIDEO, emptyList())
                if (options.size > 1) {
                    Label("Quality")
                    val auto = player.trackSelectionParameters.overrides.keys.none { it.type == C.TRACK_TYPE_VIDEO }
                    OptionRow("Auto", options.firstOrNull { it.selected }?.detail?.let { "Now $it" }, selected = auto) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
                    }
                    options.forEach { o -> OptionRow(o.label, o.detail, selected = !auto && o.selected, enabled = o.supported) { player.select(o) } }
                    Divider()
                }
                pictureOptions(true)
                if (videoSize.width > 0) Note("${videoSize.width} × ${videoSize.height}")
            }
            Sheet.PICTURE -> SidePanel("Picture", onDismiss = { sheet = null }) {
                pictureOptions(false)
                if (videoSize.width > 0) Note("${videoSize.width} × ${videoSize.height}")
            }
            Sheet.SPEED -> SidePanel("Speed", onDismiss = { sheet = null }) {
                Chips(listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f), settings.speed, ::speedText) {
                    settings.speed = it
                    player.setPlaybackSpeed(it)
                }
                Divider()
                Label("While you hold the screen")
                Chips(listOf(1.5f, 2f, 2.5f, 3f, 4f), settings.holdSpeed, ::speedText) { settings.holdSpeed = it }
            }
            Sheet.CHAPTERS -> SidePanel("Chapters", onDismiss = { sheet = null }) {
                chapters.forEachIndexed { i, c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (i == currentChapter) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable {
                                seekTo(c.startMs)
                                sheet = null
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(formatTime(c.startMs), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp))
                        Text(c.title, color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Sheet.SKIP -> SidePanel("Skipping", onDismiss = { sheet = null }) {
                Label("The skip button")
                Chips(listOf(10, 30, 60, 85, 90, 120), settings.skipSeconds, { "+$it s" }) { settings.skipSeconds = it }
                Label("Double tap")
                Chips(listOf(5, 10, 15, 30), settings.tapSeconds, { "$it s" }) { settings.tapSeconds = it }
                Note("Hold the skip button to come back here.")
            }
        }
        }
    }
}

/** What the gesture layer asks of the player screen. */
private interface PlayerGestures {
    val active: Boolean
    val locked: Boolean
    fun tap()
    fun doubleTap(side: Int, streak: Boolean)
    fun hold(on: Boolean)
    fun vertical(left: Boolean, fraction: Float, first: Boolean)
    fun horizontal(fraction: Float, first: Boolean)
    fun horizontalEnd()
    fun zoom(by: Float)
}

/**
 * Taps (one shows the controls; two on a side seek, and more taps soon after keep seeking),
 * holding, swipes and pinching, read by hand so they can share the screen.
 */
private fun Modifier.playerGestures(handler: androidx.compose.runtime.State<PlayerGestures>): Modifier = pointerInput(Unit) {
    val input = this
    coroutineScope {
        var pending: Job? = null
        var lastUpAt = 0L
        var lastUpX = 0f
        var streakUntil = 0L
        input.awaitEachGesture {
            val g = handler.value
            val down = awaitFirstDown(requireUnconsumed = false)
            val start = down.position
            var outcome = 0 // 1 lifted, 2 moved, 3 two fingers, 4 taken by a control
            val waited = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (outcome == 0) {
                    val event = awaitPointerEvent()
                    val c = event.changes.firstOrNull { it.id == down.id }
                    outcome = when {
                        event.changes.any { it.isConsumed } -> 4
                        event.changes.count { it.pressed } > 1 -> 3
                        c == null || !c.pressed -> 1
                        (c.position - start).getDistance() > viewConfiguration.touchSlop -> 2
                        else -> 0
                    }
                }
                true
            }
            when {
                outcome == 4 -> Unit
                waited == null -> {
                    // Held without moving: faster while the finger stays.
                    val held = g.active
                    if (held) g.hold(true)
                    do {
                        val event = awaitPointerEvent()
                    } while (event.changes.any { it.pressed })
                    if (held) handler.value.hold(false)
                }
                outcome == 1 -> {
                    val now = System.currentTimeMillis()
                    val side = when {
                        g.locked || !g.active -> 0
                        start.x < size.width * 0.35f -> -1
                        start.x > size.width * 0.65f -> 1
                        else -> 0
                    }
                    if (!g.active || g.locked) {
                        g.tap()
                    } else if (side != 0 && now < streakUntil) {
                        pending?.cancel()
                        g.doubleTap(side, true)
                        streakUntil = now + STREAK_MS
                    } else if (pending?.isActive == true && now - lastUpAt < DOUBLE_TAP_MS && abs(start.x - lastUpX) < size.width * 0.25f) {
                        pending?.cancel()
                        g.doubleTap(side, false)
                        streakUntil = if (side != 0) now + STREAK_MS else 0
                    } else {
                        pending = launch {
                            delay(DOUBLE_TAP_MS)
                            handler.value.tap()
                        }
                    }
                    lastUpAt = now
                    lastUpX = start.x
                }
                outcome == 2 && g.active -> {
                    val now = currentEvent.changes.firstOrNull { it.id == down.id }?.position ?: start
                    val d = now - start
                    val vertical = abs(d.y) > abs(d.x)
                    // A swipe from the very top or bottom is the phone's (status bar, home).
                    val edge = start.y < size.height * 0.08f || start.y > size.height * 0.92f
                    if (vertical && edge) return@awaitEachGesture
                    val left = start.x < size.width / 2f
                    var first = true
                    while (true) {
                        val event = awaitPointerEvent()
                        val c = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        if (vertical) {
                            g.vertical(left, (start.y - c.position.y) / size.height.coerceAtLeast(1), first)
                        } else {
                            g.horizontal((c.position.x - start.x) / size.width.coerceAtLeast(1), first)
                        }
                        first = false
                    }
                    if (!vertical) g.horizontalEnd()
                }
                outcome == 3 && g.active -> {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val z = event.calculateZoom()
                        if (z != 1f) g.zoom(z)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
    }
}

/** A seek bar split where the video's chapters start and end, with what is buffered. */
@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    chapters: List<VideoChapter>,
    scrubbing: Boolean,
    onScrub: (Long?) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val cuts = remember(chapters, durationMs) { chapterCuts(chapters, durationMs) }
    val scrub = rememberUpdatedState(onScrub)
    val seek = rememberUpdatedState(onSeek)
    var dragged by remember { mutableStateOf<Long?>(null) }
    Column {
        if (scrubbing) {
            chapters.getOrNull(chapterAt(chapters, positionMs))?.let {
                Text(it.title, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .pointerInput(durationMs) {
                    fun at(x: Float) = (x / size.width.coerceAtLeast(1) * durationMs).toLong().coerceIn(0, durationMs.coerceAtLeast(0))
                    detectTapGestures { seek.value(at(it.x)) }
                }
                .pointerInput(durationMs) {
                    fun at(x: Float) = (x / size.width.coerceAtLeast(1) * durationMs).toLong().coerceIn(0, durationMs.coerceAtLeast(0))
                    detectHorizontalDragGestures(
                        onDragStart = { dragged = at(it.x); scrub.value(dragged) },
                        onDragEnd = { dragged?.let { seek.value(it) }; dragged = null },
                        onDragCancel = { dragged = null; scrub.value(null) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragged = at(change.position.x)
                            scrub.value(dragged)
                        },
                    )
                },
        ) {
            val h = (if (scrubbing) 6.dp else 4.dp).toPx()
            val y = size.height / 2 - h / 2
            val gap = 2.dp.toPx()
            val total = durationMs.coerceAtLeast(1).toFloat()
            fun x(ms: Long) = ms / total * size.width
            val bounds = listOf(0L) + cuts + listOf(durationMs.coerceAtLeast(1))
            for (i in 0 until bounds.size - 1) {
                val from = x(bounds[i]) + if (i > 0) gap / 2 else 0f
                val to = x(bounds[i + 1]) - if (i < bounds.size - 2) gap / 2 else 0f
                if (to <= from) continue
                fun bar(until: Float, color: Color) {
                    val end = until.coerceIn(from, to)
                    if (end > from) drawRoundRect(color, Offset(from, y), Size(end - from, h), CornerRadius(h / 2))
                }
                bar(to, Color.White.copy(alpha = 0.3f))
                bar(x(bufferedMs), Color.White.copy(alpha = 0.5f))
                bar(x(positionMs), accent)
            }
            drawCircle(accent, radius = (if (scrubbing) 9.dp else 7.dp).toPx(), center = Offset(x(positionMs).coerceIn(0f, size.width), size.height / 2))
        }
    }
}

/** Where the bar is split: chapters' starts and ends inside the video, in order. */
internal fun chapterCuts(chapters: List<VideoChapter>, durationMs: Long): List<Long> {
    if (durationMs <= 0) return emptyList()
    return chapters.flatMap { listOfNotNull(it.startMs, it.endMs) }
        .filter { it in 1 until durationMs }
        .distinct()
        .sorted()
}

/** The chapter playing at [ms] (-1: before the first, or past the end of a marked part). */
internal fun chapterAt(chapters: List<VideoChapter>, ms: Long): Int {
    val i = chapters.indexOfLast { it.startMs <= ms }
    if (i < 0) return -1
    val end = chapters[i].endMs
    return if (end != null && ms >= end && chapters.getOrNull(i + 1)?.startMs != end) -1 else i
}

/** Where chapter [i] ends: its own end, else where the next starts, else the video's end. */
internal fun chapterEnd(chapters: List<VideoChapter>, i: Int, durationMs: Long): Long? =
    chapters.getOrNull(i)?.endMs ?: chapters.getOrNull(i + 1)?.startMs ?: durationMs.takeIf { it > 0 }

internal fun formatTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

/** A picture's resolution as people name it: 1080p, 720p, 4K … (by width, so wide films aren't "800p"). */
internal fun resolutionLabel(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return null
    val w = maxOf(width, height)
    return when {
        w >= 3800 -> "4K"
        w >= 2500 -> "1440p"
        w >= 1900 -> "1080p"
        w >= 1260 -> "720p"
        w >= 850 -> "480p"
        w >= 630 -> "360p"
        else -> "${minOf(width, height)}p"
    }
}

internal fun zoomText(zoom: Float): String = "%.2f".format(Locale.ROOT, zoom).trimEnd('0').trimEnd('.') + "×"

private const val CUSTOM_ZOOM_MIN = 0.5f
private const val CUSTOM_ZOOM_MAX = 3f

internal fun speedText(speed: Float): String = (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()) + "×"

/** One track of a kind, as the track buttons list it. */
private data class TrackOption(
    val group: Tracks.Group,
    val index: Int,
    val label: String,
    val detail: String?,
    val supported: Boolean,
    val selected: Boolean,
)

private fun trackOptions(tracks: Tracks, type: Int, external: List<AudioTrack>): List<TrackOption> {
    val found = tracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).map { i ->
            val f = g.getTrackFormat(i)
            // Audio files of their own come after the video's (MergingMediaSource names them "n:…").
            val file = g.mediaTrackGroup.id.substringBefore(':', "").toIntOrNull()?.takeIf { it > 0 }?.let { external.getOrNull(it - 1) }
            val language = languageName(f.language) ?: file?.language
            TrackOption(
                group = g,
                index = i,
                label = f.label?.takeIf { it.isNotBlank() } ?: file?.label ?: language ?: "",
                detail = trackDetail(f, type, language.takeIf { f.label != null && f.label != language }),
                supported = g.isTrackSupported(i),
                selected = g.isTrackSelected(i),
            )
        }
    }
    return found.mapIndexed { n, o -> if (o.label.isBlank()) o.copy(label = "Track ${n + 1}") else o }
}

private fun trackDetail(f: Format, type: Int, language: String?): String? = when (type) {
    C.TRACK_TYPE_AUDIO -> listOfNotNull(
        language,
        codecName(f.sampleMimeType),
        when (f.channelCount) {
            Format.NO_VALUE -> null
            1 -> "Mono"
            2 -> "Stereo"
            6 -> "5.1"
            8 -> "7.1"
            else -> "${f.channelCount} channels"
        },
    )
    C.TRACK_TYPE_VIDEO -> listOfNotNull(
        f.height.takeIf { it > 0 }?.let { "${it}p" },
        f.bitrate.takeIf { it > 0 }?.let { "%.1f Mbps".format(Locale.ROOT, it / 1_000_000f) },
        codecName(f.sampleMimeType),
    )
    else -> listOfNotNull(
        language,
        "forced".takeIf { f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 },
        codecName(f.sampleMimeType ?: f.containerMimeType),
    )
}.joinToString(" · ").ifBlank { null }

private fun codecName(mime: String?): String? = when (mime) {
    null -> null
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_AC3 -> "Dolby Digital"
    MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"
    MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
    MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_FLAC -> "FLAC"
    MimeTypes.AUDIO_VORBIS -> "Vorbis"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.TEXT_SSA -> "ASS"
    MimeTypes.APPLICATION_SUBRIP -> "SRT"
    MimeTypes.TEXT_VTT -> "WebVTT"
    MimeTypes.APPLICATION_PGS -> "PGS"
    else -> null
}

private fun languageName(code: String?): String? {
    if (code.isNullOrBlank() || code == C.LANGUAGE_UNDETERMINED || code == "und") return null
    val l = Locale.forLanguageTag(code)
    return l.getDisplayName(Locale.getDefault()).takeIf { it.isNotBlank() && it != code } ?: code
}

private fun ExoPlayer.select(o: TrackOption) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(o.group.type, false)
        .setOverrideForType(TrackSelectionOverride(o.group.mediaTrackGroup, o.index))
        .build()
}

@Composable
private fun TopButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = description, tint = Color.White) }
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(52.dp)) {
        Icon(icon, contentDescription = description, tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier) {
    Surface(color = Color.Black.copy(alpha = 0.65f), contentColor = Color.White, shape = RoundedCornerShape(50), modifier = modifier) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
}

/** Sylph's own brightness / volume bar, in place of the phone's. */
@Composable
private fun LevelBar(icon: ImageVector, value: Float, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(color = Color.Black.copy(alpha = 0.6f), contentColor = Color.White, shape = RoundedCornerShape(24.dp), modifier = modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${(value * 100).roundToInt()}", style = MaterialTheme.typography.labelLarge)
            Canvas(Modifier.padding(vertical = 10.dp).width(8.dp).height(150.dp)) {
                drawRoundRect(Color.White.copy(alpha = 0.3f), cornerRadius = CornerRadius(size.width / 2))
                val filled = size.height * value.coerceIn(0f, 1f)
                drawRoundRect(accent, Offset(0f, size.height - filled), Size(size.width, filled), CornerRadius(size.width / 2))
            }
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * The player before its video plays: its top bar with the titles, and the Video panel, finding
 * the episode's videos and then offering them when there are several to choose from.
 */
@Composable
internal fun PlayerLoading(
    title: String,
    episodeTitle: String?,
    /** The videos to choose from, or null while there's nothing to choose. */
    streams: List<Stream>?,
    /** Still asking the source for the episode's videos. */
    finding: Boolean,
    onChoose: (Int) -> Unit,
    onBack: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                if (!episodeTitle.isNullOrBlank()) {
                    Text(episodeTitle, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        val panel = finding || streams != null
        // The spinner sits in the part of the screen the panel leaves free.
        Box(Modifier.fillMaxHeight().fillMaxWidth(if (panel) 0.58f else 1f), contentAlignment = Alignment.Center) {
            // While finding, the panel's own spinner says so; one spinner is enough.
            if (!panel) CircularProgressIndicator(color = Color.White)
        }
        if (panel) {
            Surface(
                color = Color(0xF01C1B1F),
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(0.42f)
                    .widthIn(min = 280.dp),
            ) {
                Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    Text("Video", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    if (streams == null) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Finding this episode's videos…", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        Label("Choose a video")
                        streams.forEachIndexed { i, s ->
                            OptionRow(s.label, detail = "Preferred by the source".takeIf { i == 0 }, selected = false) { onChoose(i) }
                        }
                    }
                }
            }
        }
    }
}

/** A panel on the right for the track buttons; tapping beside it closes it. */
@Composable
private fun SidePanel(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.3f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
    ) {
        Surface(
            color = Color(0xF01C1B1F),
            contentColor = Color.White,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.42f)
                .widthIn(min = 280.dp)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                content()
            }
        }
    }
}

@Composable
private fun OptionRow(text: String, detail: String? = null, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = if (enabled) onClick else null, enabled = enabled, colors = RadioButtonDefaults.colors(unselectedColor = Color.White.copy(alpha = 0.7f)))
        Column(Modifier.weight(1f)) {
            Text(text, color = Color.White.copy(alpha = if (enabled) 1f else 0.4f), style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(detail, "Not playable on this phone".takeIf { !enabled }).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = Color.White.copy(alpha = if (enabled) 0.65f else 0.4f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Color.White, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { v ->
            FilterChip(
                selected = v == selected,
                onClick = { onSelect(v) },
                label = { Text(label(v)) },
                colors = FilterChipDefaults.filterChipColors(labelColor = Color.White),
            )
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = 0.15f))
}

private const val POLL_MS = 250L
private const val HIDE_AFTER_MS = 3_500L
private const val HINT_MS = 900L
private const val DOUBLE_TAP_MS = 280L
private const val STREAK_MS = 700L
private const val SWIPE_SEEK_MS = 120_000f
