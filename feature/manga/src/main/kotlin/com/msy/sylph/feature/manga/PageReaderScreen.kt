@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.manga

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Page
import com.msy.sylph.core.model.PageBook
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext



/** How pages follow each other (TachiyomiSY's reading modes). */
enum class PageMode(val label: String) {
    LEFT_TO_RIGHT("Paged (left to right)"),
    RIGHT_TO_LEFT("Paged (right to left)"),
    VERTICAL("Paged (vertical)"),
    WEBTOON("Long strip"),
    WEBTOON_GAPS("Long strip with gaps"),
    ;

    /** Read as one scrolling strip, not page by page. */
    val isStrip: Boolean get() = this == WEBTOON || this == WEBTOON_GAPS
}

/** The reading mode per book, and the default for comics and for PDFs. */
class PageReaderSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pages", Context.MODE_PRIVATE)

    private val _reader = MutableStateFlow(ReaderPrefs.read(prefs))

    /** The reader's settings for every book (the settings sheet and the menu). */
    val reader: StateFlow<ReaderPrefs> = _reader.asStateFlow()

    fun updateReader(change: (ReaderPrefs) -> ReaderPrefs) {
        val next = _reader.updateAndGet(change)
        prefs.edit().also { next.write(it) }.apply()
    }

    /** Back to the default reading mode for comics (or PDFs). */
    fun clearMode(key: String) {
        prefs.edit().remove("mode:$key").apply()
    }

    fun rotationFor(key: String): ReaderRotation =
        prefs.getString("rotation:$key", null)?.let { n -> ReaderRotation.entries.firstOrNull { it.name == n } } ?: ReaderRotation.DEFAULT

    fun setRotation(key: String, rotation: ReaderRotation) {
        prefs.edit().apply { if (rotation == ReaderRotation.DEFAULT) remove("rotation:$key") else putString("rotation:$key", rotation.name) }.apply()
    }

    /** This series' tap zones; null follows the reader's default for its mode. */
    fun tapZonesFor(key: String): TapZones? = prefs.getString("tap:$key", null)?.let { n -> TapZones.entries.firstOrNull { it.name == n } }

    fun setTapZones(key: String, zones: TapZones?) {
        prefs.edit().apply { if (zones == null) remove("tap:$key") else putString("tap:$key", zones.name) }.apply()
    }

    /** Whether this series' borders are cropped; null follows the default. */
    fun cropFor(key: String): Boolean? = if (prefs.contains("crop:$key")) prefs.getBoolean("crop:$key", false) else null

    fun setCrop(key: String, crop: Boolean?) {
        prefs.edit().apply { if (crop == null) remove("crop:$key") else putBoolean("crop:$key", crop) }.apply()
    }

    fun modeFor(key: String, kind: MediaKind): PageMode =
        prefs.getString("mode:$key", null)?.let(::modeOf) ?: defaultFor(kind)

    fun defaultFor(kind: MediaKind): PageMode =
        prefs.getString("default:${kind.name}", null)?.let(::modeOf)
            ?: if (kind == MediaKind.MANGA) PageMode.RIGHT_TO_LEFT else PageMode.LEFT_TO_RIGHT

    fun setMode(key: String, mode: PageMode) {
        prefs.edit().putString("mode:$key", mode.name).apply()
    }

    /** The book has a reading mode of its own (chosen, or found to be a webtoon). */
    fun hasModeFor(key: String) = prefs.contains("mode:$key")

    /**
     * TachiyomiSY's "auto webtoon mode": manhwa, manhua and webtoons (by their genres, or pages
     * far taller than wide) open as a long strip unless a mode was chosen for them.
     */
    var autoWebtoon: Boolean
        get() = _reader.value.autoWebtoon
        set(value) = updateReader { it.copy(autoWebtoon = value) }

    companion object {
        private val WEBTOON_GENRES = listOf("long strip", "webtoon", "manhwa", "manhua")

        /** Whether [genres] say the series is read as a long strip. */
        fun looksLikeWebtoon(genres: List<String>) = genres.any { g -> WEBTOON_GENRES.any { g.contains(it, ignoreCase = true) } }
    }

    fun setDefault(kind: MediaKind, mode: PageMode) {
        prefs.edit().putString("default:${kind.name}", mode.name).apply()
    }

    private fun modeOf(name: String) = PageMode.entries.firstOrNull { it.name == name }
}


class PageReaderViewModel(
    private val repo: LibraryRepository,
    private val settings: PageReaderSettings,
    private val key: String,
    startChapter: Int?,
    startPage: Int?,
) : ViewModel() {
    data class State(
        val title: String = "",
        val kind: MediaKind = MediaKind.MANGA,
        val chapters: List<Installment> = emptyList(),
        val chapter: Int = 0,
        val pages: List<Page>? = null,
        /** The page to show when the chapter opens. */
        val startPage: Int = 0,
        /** The page shown now. */
        val page: Int = 0,
        /** A page the slider asked for; [jumpId] changes with each request. */
        val jumpTo: Int = 0,
        val jumpId: Int = 0,
        val error: String? = null,
        val mode: PageMode = PageMode.RIGHT_TO_LEFT,
        /** This series' own reading mode (null: the default). */
        val seriesMode: PageMode? = null,
        val rotation: ReaderRotation = ReaderRotation.DEFAULT,
        /** This series' own tap zones and border cropping (null: the defaults). */
        val tapZones: TapZones? = null,
        val crop: Boolean? = null,
        /** Grows with each "Retry all": failed pages load again. */
        val retryAll: Int = 0,
        /** Pages asked to load at once ("Boost page"). */
        val boosted: Set<Int> = emptySet(),
        /**
         * The long strip's chapters, in order (TachiyomiSY's continuous strip): the next one is
         * added as the end comes near, the previous one at the start. [stripSession] changes
         * when the strip starts over (a chapter picked, a jump to another chapter).
         */
        val strip: List<Int> = emptyList(),
        val stripPages: Map<Int, List<Page>> = emptyMap(),
        val stripSession: Int = 0,
        /** Chapters of hidden scanlators (the series page's filter): the reader steps over them. */
        val skip: Set<Int> = emptySet(),
    ) {
        /** The chapter after (or before) [from] that isn't hidden; null at the end. */
        fun step(from: Int, by: Int): Int? {
            var c = from + by
            while (c in chapters.indices) {
                if (c !in skip) return c
                c += by
            }
            return null
        }

        val next: Int? get() = step(chapter, 1)
        val previous: Int? get() = step(chapter, -1)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var book: PageBook? = null
    private var loading: Job? = null
    private var openedAt = System.currentTimeMillis()

    init {
        viewModelScope.launch {
            val opened = repo.open(key).getOrElse { e ->
                _state.update { it.copy(error = e.message ?: "The book couldn't be opened") }
                return@launch
            }
            val pages = opened as? PageBook ?: run {
                _state.update { it.copy(error = "${opened.entry.title} has no pages") }
                return@launch
            }
            book = pages
            val kind = runCatching { repo.book(key).first()?.kind }.getOrNull() ?: pages.entry.kind
            val saved = repo.progress(key)
            val chapter = (startChapter ?: saved?.chapterIndex ?: 0).coerceIn(0, (pages.installments.size - 1).coerceAtLeast(0))
            val page = startPage ?: saved?.takeIf { it.chapterIndex == chapter }?.blockIndex ?: 0
            val mode = if (!settings.hasModeFor(key) && settings.autoWebtoon && PageReaderSettings.looksLikeWebtoon(pages.entry.genres)) {
                PageMode.WEBTOON
            } else {
                settings.modeFor(key, kind)
            }
            _state.update {
                it.copy(
                    title = pages.entry.title, kind = kind, chapters = pages.installments, mode = mode,
                    seriesMode = if (settings.hasModeFor(key)) mode else null, rotation = settings.rotationFor(key),
                    tapZones = settings.tapZonesFor(key), crop = settings.cropFor(key),
                )
            }
            load(chapter, page)
        }
    }

    /** Opens [chapter] at [page]; -1 is its last page. */
    fun load(chapter: Int, page: Int = 0) {
        val book = book ?: return
        val installment = book.installments.getOrNull(chapter) ?: return
        loading?.cancel()
        // A slider jump belongs to the chapter it was made in.
        _state.update { it.copy(chapter = chapter, pages = null, error = null, jumpTo = 0, jumpId = 0, boosted = emptySet()) }
        loading = viewModelScope.launch {
            book.pages(installment)
                .onSuccess { content ->
                    val start = if (page < 0) content.pages.lastIndex else page.coerceIn(0, (content.pages.size - 1).coerceAtLeast(0))
                    _state.update {
                        it.copy(
                            pages = content.pages, startPage = start,
                            strip = listOf(chapter), stripPages = mapOf(chapter to content.pages), stripSession = it.stripSession + 1,
                        )
                    }
                    repo.recordVisit(key, chapter, installment.title, VisitMode.READ)
                    onPage(start)
                }
                .onFailure { e -> _state.update { it.copy(error = e.message ?: "The chapter couldn't be loaded") } }
        }
    }

    private var stripLoading: Job? = null

    /** Adds the chapter after the strip's last one (its end is coming into view). */
    fun stripAppend() = stripLoad(next = true)

    /** Adds the chapter before the strip's first one (its start is in view). */
    fun stripPrepend() = stripLoad(next = false)

    private fun stripLoad(next: Boolean) {
        val book = book ?: return
        if (stripLoading?.isActive == true) return
        val s = _state.value
        val edge = (if (next) s.strip.lastOrNull() else s.strip.firstOrNull()) ?: return
        val chapter = s.step(edge, if (next) 1 else -1) ?: return
        val installment = book.installments.getOrNull(chapter) ?: return
        stripLoading = viewModelScope.launch {
            val pages = book.pages(installment).getOrNull()?.pages?.takeIf { it.isNotEmpty() } ?: return@launch
            _state.update { st ->
                if (chapter in st.strip) return@update st
                var strip = if (next) st.strip + chapter else listOf(chapter) + st.strip
                var map = st.stripPages + (chapter to pages)
                // At most three chapters in memory: the far end goes (never the one being read).
                while (strip.size > MAX_STRIP_CHAPTERS) {
                    val drop = if (next) strip.first() else strip.last()
                    if (drop == st.chapter) break
                    strip = strip - drop
                    map = map - drop
                }
                st.copy(strip = strip, stripPages = map)
            }
        }
    }

    /** The long strip shows [page] of [chapter] at the top: that chapter is the one being read now. */
    fun stripAt(chapter: Int, page: Int) {
        val s = _state.value
        if (chapter != s.chapter) {
            val pages = s.stripPages[chapter] ?: return
            _state.update { it.copy(chapter = chapter, pages = pages, startPage = page, boosted = emptySet(), jumpTo = 0, jumpId = 0) }
            book?.installments?.getOrNull(chapter)?.let { viewModelScope.launch { repo.recordVisit(key, chapter, it.title, VisitMode.READ) } }
        }
        onPage(page)
    }

    /** A page far taller than wide: a webtoon, read as a long strip unless a mode was chosen. */
    fun pageIsTall() {
        if (_state.value.mode.isStrip || settings.hasModeFor(key) || !settings.autoWebtoon) return
        settings.setMode(key, PageMode.WEBTOON)
        _state.update { it.copy(mode = PageMode.WEBTOON, seriesMode = PageMode.WEBTOON) }
    }

    /** Goes to [page] of this chapter (the slider). */
    fun jump(page: Int) = _state.update { it.copy(jumpTo = page, jumpId = it.jumpId + 1) }

    fun onPage(page: Int) {
        val s = _state.value
        val count = s.pages?.size ?: return
        if (count == 0 || page !in 0 until count) return
        _state.update { it.copy(page = page) }
        viewModelScope.launch { repo.saveProgress(key, s.chapter, page, 0, (page + 1f) / count) }
    }

    /** This series' reading mode; null goes back to the default. */
    fun setSeriesMode(mode: PageMode?) {
        if (mode == null) {
            settings.clearMode(key)
            _state.update { it.copy(seriesMode = null, mode = settings.defaultFor(it.kind)) }
        } else {
            settings.setMode(key, mode)
            _state.update { it.copy(seriesMode = mode, mode = mode) }
        }
    }

    fun setRotation(rotation: ReaderRotation) {
        settings.setRotation(key, rotation)
        _state.update { it.copy(rotation = rotation) }
    }

    /** Hidden scanlators (the series page's filter): their chapters are stepped over. */
    fun setHiddenScanlators(hidden: Set<String>) {
        _state.update { s -> s.copy(skip = if (hidden.isEmpty()) emptySet() else s.chapters.indices.filterTo(HashSet()) { s.chapters[it].group in hidden }) }
    }

    fun setTapZones(zones: TapZones?) {
        settings.setTapZones(key, zones)
        _state.update { it.copy(tapZones = zones) }
    }

    fun setCrop(crop: Boolean?) {
        settings.setCrop(key, crop)
        _state.update { it.copy(crop = crop) }
    }

    fun retryAll() = _state.update { it.copy(retryAll = it.retryAll + 1) }

    fun boost(page: Int) = _state.update { it.copy(boosted = it.boosted + page) }

    suspend fun webUrl(): String? = repo.chapterWebUrl(key, _state.value.chapter)

    /** Uses [bitmap] as the series' cover. */
    fun setCover(bitmap: Bitmap, done: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.Default) {
                ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
            }
            done(repo.setCustomCover(key) { bytes.inputStream() })
        }
    }

    /** Time spent reading, for the statistics. */
    fun paused() {
        val now = System.currentTimeMillis()
        val spent = now - openedAt
        openedAt = now
        viewModelScope.launch { repo.addTime(key, VisitMode.READ, spent) }
    }

    fun resumed() {
        openedAt = System.currentTimeMillis()
    }
}

/** Grayscale and inverted pages (Custom filter), for every page drawn. */
private val LocalPageFilter = compositionLocalOf<ColorFilter?> { null }

/** How a page is drawn: its transforms and whether it may be loaded ahead of the line. */
private data class PageLook(val crop: Boolean, val rotateWide: Boolean, val retry: Int)

/**
 * Comics and PDFs, page by page (right to left, left to right or vertically, with pinch
 * and double-tap zoom) or as a long strip, with TachiyomiSY's reader menu: autoscroll, Retry
 * all, Boost page, the chapter list, WebView and the reader settings.
 */
@Composable
fun PageReaderScreen(
    repo: LibraryRepository,
    settings: PageReaderSettings,
    images: PageImages,
    bookKey: String,
    chapter: Int?,
    onBack: () -> Unit,
    page: Int? = null,
    /** Opens a web page in the app's WebView (null: no WebView button). */
    onOpenWeb: ((url: String, title: String) -> Unit)? = null,
    /** The series' hidden scanlators (its page's filter). */
    hiddenScanlators: Set<String> = emptySet(),
) {
    val vm: PageReaderViewModel = viewModel(key = "pages:$bookKey#$chapter#$page") { PageReaderViewModel(repo, settings, bookKey, chapter, page) }
    val state by vm.state.collectAsStateWithLifecycle()
    val prefs by settings.reader.collectAsStateWithLifecycle()
    LaunchedEffect(hiddenScanlators, state.chapters) { vm.setHiddenScanlators(hiddenScanlators) }
    var controls by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var chapterList by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<Int?>(null) }
    val cache = remember { PageCache.sized() }
    val loader = remember(images) { PageLoader(images) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }

    DisposableEffect(Unit) {
        vm.resumed()
        onDispose { vm.paused() }
    }
    DisposableEffect(prefs.keepScreenOn) {
        view.keepScreenOn = prefs.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    // Rotation, for this series.
    val rotation = if (state.rotation == ReaderRotation.DEFAULT) prefs.defaultRotation else state.rotation
    DisposableEffect(rotation, activity) {
        activity?.requestedOrientation = rotation.orientation
        onDispose { activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    // Fullscreen: the system bars come back with the menu.
    DisposableEffect(prefs.fullscreen, controls, activity) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, view) }
        if (insets != null) {
            // Pages are often white: the bars' icons stay light on the reader's dark bars.
            insets.isAppearanceLightStatusBars = false
            insets.isAppearanceLightNavigationBars = false
            if (prefs.fullscreen && !controls) {
                insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                insets.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                insets.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            insets?.show(WindowInsetsCompat.Type.systemBars())
            // The app's own theme sets the icons again on its next frame.
            if (insets != null && activity != null) {
                val light = (activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES
                insets.isAppearanceLightStatusBars = light
                insets.isAppearanceLightNavigationBars = light
            }
        }
    }
    // Custom brightness above zero is the screen's own brightness; below, a dark veil.
    DisposableEffect(prefs.customBrightness, prefs.brightness, activity) {
        val window = activity?.window
        window?.attributes = window?.attributes?.apply {
            screenBrightness = if (prefs.customBrightness && prefs.brightness > 0) prefs.brightness / 100f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        onDispose {
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    BackHandler(enabled = controls) { controls = false }

    val pageFilter = remember(prefs.grayscale, prefs.inverted) { pageColorFilter(prefs.grayscale, prefs.inverted) }
    val background = when (prefs.background) {
        ReaderBackground.BLACK, ReaderBackground.AUTO -> Color.Black
        ReaderBackground.GRAY -> Color(0xFF424242)
        ReaderBackground.WHITE -> Color.White
    }
    val look = PageLook(state.crop ?: prefs.cropBorders(state.mode), prefs.rotateWidePages, state.retryAll)

    // Out of fullscreen, pages start below the status bar, which stays solid black.
    Box(Modifier.fillMaxSize().background(Color.Black).then(if (prefs.fullscreen) Modifier else Modifier.statusBarsPadding())) {
    Box(Modifier.fillMaxSize().background(background)) {
        // The pages and the color filter over them, composited together so blend modes apply.
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            CompositionLocalProvider(LocalPageFilter provides pageFilter) {
                val pages = state.pages
                when {
                    state.error != null -> Message(state.error!!, onRetry = { vm.load(state.chapter) }, onBack = onBack)
                    pages == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    pages.isEmpty() -> Message("This chapter has no pages", onRetry = null, onBack = onBack)
                    else -> {
                        val hasNext = state.next != null
                        val hasPrevious = state.previous != null
                        val onLongTap: ((Int) -> Unit)? = if (prefs.longTapActions) { i -> actionsFor = i } else null
                        if (state.mode.isStrip) {
                            Strip(
                                state, prefs, loader, cache, look,
                                autoScroll = prefs.autoScroll && !controls && !sheet && !chapterList,
                                onAt = vm::stripAt,
                                onMenu = { controls = !controls },
                                onAppend = vm::stripAppend,
                                onPrepend = vm::stripPrepend,
                                onLongTap = onLongTap,
                            )
                        } else {
                            Paged(
                                state, prefs, pages, loader, cache, look,
                                autoScroll = prefs.autoScroll && !controls && !sheet && !chapterList,
                                onPage = vm::onPage,
                                onMenu = { controls = !controls },
                                onNextChapter = { state.next?.let { vm.load(it) } },
                                onPreviousChapter = { state.previous?.let { vm.load(it, -1) } },
                                hasNext = hasNext,
                                hasPrevious = hasPrevious,
                                onTall = vm::pageIsTall,
                                onLongTap = onLongTap,
                            )
                        }
                    }
                }
            }
            if (prefs.customColorFilter && (prefs.filterColor ushr 24) > 0) {
                val color = Color(prefs.filterColor)
                Canvas(Modifier.fillMaxSize()) { drawRect(color, blendMode = prefs.filterBlend.mode) }
            }
        }
        if (prefs.customBrightness && prefs.brightness < 0) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = -prefs.brightness / 100f)))
        }

        // Flash on page change (for e-ink screens).
        var flash by remember { mutableStateOf(false) }
        var lastPage by remember { mutableIntStateOf(-1) }
        LaunchedEffect(state.page, state.chapter) {
            if (prefs.flashOnPageChange && lastPage >= 0) {
                flash = true
                delay(FLASH_MS)
                flash = false
            }
            lastPage = state.page
        }
        if (flash) Box(Modifier.fillMaxSize().background(if (background == Color.White) Color.Black else Color.White))

        val count = state.pages?.size ?: 0
        if (prefs.showPageNumber && !controls && count > 0) {
            Text(
                "${state.page + 1} / $count",
                style = TextStyle(color = Color.White, fontSize = MaterialTheme.typography.labelMedium.fontSize, shadow = Shadow(Color.Black, blurRadius = 6f)),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 6.dp),
            )
        }

        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Column {
                // A solid status bar, so its icons never sit on a white page.
                if (prefs.fullscreen) Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.surface))
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    title = {
                        Column {
                            Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            state.chapters.getOrNull(state.chapter)?.let {
                                Text(it.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
                )
                ReaderTopPanel(
                    autoScroll = prefs.autoScroll,
                    seconds = prefs.autoScrollSeconds,
                    onAutoScroll = { on -> settings.updateReader { it.copy(autoScroll = on) } },
                    onSeconds = { s -> settings.updateReader { it.copy(autoScrollSeconds = s) } },
                    onRetryAll = vm::retryAll,
                    onBoost = { vm.boost(state.page) },
                )
            }
        }

        val vertical = state.mode in prefs.verticalNavigator
        if (vertical) {
            AnimatedVisibility(
                controls && count > 0,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(if (prefs.verticalNavigatorLeft) Alignment.CenterStart else Alignment.CenterEnd),
            ) {
                VerticalNavigator(state, prefs.verticalNavigatorHeight / 100f, vm)
            }
        }
        AnimatedVisibility(controls && state.pages != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), contentColor = MaterialTheme.colorScheme.onSurface) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                    if (!vertical) ChapterSlider(state, vm)
                    ReaderBottomBar(
                        onChapters = { chapterList = true },
                        onWebView = if (onOpenWeb != null && state.kind == MediaKind.MANGA) {
                            {
                                scope.launch {
                                    val url = vm.webUrl()
                                    if (url == null) {
                                        Toast.makeText(context, "This chapter has no web page", Toast.LENGTH_SHORT).show()
                                    } else {
                                        onOpenWeb(url, state.chapters.getOrNull(state.chapter)?.title ?: state.title)
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        onSettings = { sheet = true },
                    )
                }
            }
        }
    }

    }

    if (sheet) {
        ReaderSettingsSheet(
            prefs = prefs,
            onChange = settings::updateReader,
            seriesMode = state.seriesMode,
            mode = state.mode,
            onSeriesMode = vm::setSeriesMode,
            rotation = state.rotation,
            onRotation = vm::setRotation,
            tapZones = state.tapZones,
            onTapZones = vm::setTapZones,
            crop = state.crop,
            onCrop = vm::setCrop,
            onDismiss = { sheet = false },
        )
    }
    if (chapterList) {
        ChapterListSheet(state.chapters, state.chapter, onPick = { i ->
            chapterList = false
            controls = false
            if (i != state.chapter) vm.load(i)
        }, onDismiss = { chapterList = false })
    }
    actionsFor?.let { index ->
        val page = state.pages?.getOrNull(index)
        if (page == null) {
            actionsFor = null
        } else {
            val width = widthPx()
            fun withBitmap(action: (Bitmap) -> Unit) {
                scope.launch {
                    val bitmap = runCatching { loader.bitmap(page, width, boost = true) }.getOrNull()
                    if (bitmap == null) Toast.makeText(context, "The page isn't loaded", Toast.LENGTH_SHORT).show() else action(bitmap)
                }
            }
            PageActionsDialog(
                page = index,
                onSetCover = {
                    withBitmap { b ->
                        vm.setCover(b) { r -> Toast.makeText(context, if (r.isSuccess) "Cover set" else "The cover couldn't be set", Toast.LENGTH_SHORT).show() }
                    }
                },
                onShare = {
                    withBitmap { b ->
                        scope.launch {
                            val uri = savePicture(context, b, "${state.title} ${index + 1}")
                            if (uri == null) {
                                Toast.makeText(context, "Sharing needs Android 10 or newer", Toast.LENGTH_SHORT).show()
                            } else {
                                val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                context.startActivity(Intent.createChooser(send, "Share page"))
                            }
                        }
                    }
                },
                onSave = {
                    withBitmap { b ->
                        scope.launch {
                            val uri = savePicture(context, b, "${state.title} ${index + 1}")
                            Toast.makeText(context, if (uri != null) "Saved in Pictures/Sylph" else "Saving needs Android 10 or newer", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onDismiss = { actionsFor = null },
            )
        }
    }
}

/** Previous chapter, the page slider between page numbers, next chapter (as TachiyomiSY). */
@Composable
private fun ChapterSlider(state: PageReaderViewModel.State, vm: PageReaderViewModel) {
    val count = state.pages?.size ?: 0
    var dragging by remember { mutableStateOf<Float?>(null) }
    val rtl = state.mode == PageMode.RIGHT_TO_LEFT
    // Right to left reads from the right: the whole bar is laid out that way, as in Mihon.
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.previous?.let { vm.load(it) } }, enabled = state.previous != null) {
                Icon(if (rtl) SylphIcons.SkipNext else SylphIcons.SkipPrevious, contentDescription = "Previous chapter")
            }
            val shown = ((dragging ?: state.page.toFloat()).roundToInt() + 1).coerceIn(1, count.coerceAtLeast(1))
            Text("$shown", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 4.dp))
            if (count > 1) {
                Slider(
                    value = dragging ?: state.page.toFloat(),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { vm.jump(it.roundToInt()) }
                        dragging = null
                    },
                    valueRange = 0f..(count - 1).toFloat(),
                    steps = (count - 2).coerceIn(0, 200),
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text("$count", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 4.dp))
            IconButton(onClick = { state.next?.let { vm.load(it) } }, enabled = state.next != null) {
                Icon(if (rtl) SylphIcons.SkipPrevious else SylphIcons.SkipNext, contentDescription = "Next chapter")
            }
        }
    }
}

/** The chapter navigator standing on the side of the screen ("vertical chapter navigator"). */
@Composable
private fun VerticalNavigator(state: PageReaderViewModel.State, heightFraction: Float, vm: PageReaderViewModel) {
    val count = state.pages?.size ?: 0
    var dragging by remember { mutableStateOf<Float?>(null) }
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), contentColor = MaterialTheme.colorScheme.onSurface, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(8.dp)) {
        Column(
            Modifier.fillMaxHeight(heightFraction).width(56.dp).padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconButton(onClick = { state.previous?.let { vm.load(it) } }, enabled = state.previous != null) { Icon(SylphIcons.ArrowUp, contentDescription = "Previous chapter") }
            Text("${((dragging ?: state.page.toFloat()).roundToInt() + 1).coerceIn(1, count.coerceAtLeast(1))}", style = MaterialTheme.typography.labelMedium)
            if (count > 1) {
                Slider(
                    value = dragging ?: state.page.toFloat(),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { vm.jump(it.roundToInt()) }
                        dragging = null
                    },
                    valueRange = 0f..(count - 1).toFloat(),
                    modifier = Modifier.weight(1f).vertical(),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text("$count", style = MaterialTheme.typography.labelMedium)
            IconButton(onClick = { state.next?.let { vm.load(it) } }, enabled = state.next != null) { Icon(SylphIcons.ArrowDown, contentDescription = "Next chapter") }
        }
    }
}

/** Lays a horizontal control out standing up, its start at the top. */
private fun Modifier.vertical() = graphicsLayer {
    rotationZ = 90f
    transformOrigin = TransformOrigin(0f, 0f)
}.layout { measurable, constraints ->
    val placeable = measurable.measure(
        Constraints(minWidth = constraints.minHeight, maxWidth = constraints.maxHeight, minHeight = constraints.minWidth, maxHeight = constraints.maxWidth),
    )
    layout(placeable.height, placeable.width) { placeable.place(0, -placeable.height) }
}

@Composable
private fun Paged(
    state: PageReaderViewModel.State,
    prefs: ReaderPrefs,
    pages: List<Page>,
    loader: PageLoader,
    cache: PageCache,
    look: PageLook,
    autoScroll: Boolean,
    onPage: (Int) -> Unit,
    onMenu: () -> Unit,
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit,
    hasNext: Boolean,
    hasPrevious: Boolean,
    onTall: () -> Unit,
    onLongTap: ((Int) -> Unit)?,
) {
    // As TachiyomiSY: a transition page on each side of the chapter, and one step past it the
    // next (or previous) chapter itself. Without "Always show chapter transition", reaching the
    // transition page goes on straight away.
    val layout = remember(pages.size, hasNext, hasPrevious, prefs.alwaysShowTransition) {
        PagedLayout(pages.size, hasPrevious, hasNext, prefs.alwaysShowTransition)
    }
    val pager = rememberPagerState(initialPage = state.startPage + layout.lead) { layout.count }
    LaunchedEffect(state.jumpId) { if (state.jumpId > 0) pager.scrollToPage(state.jumpTo.coerceIn(0, pages.lastIndex) + layout.lead) }
    val scope = rememberCoroutineScope()
    var zoomed by remember { mutableStateOf(false) }
    val rtl = state.mode == PageMode.RIGHT_TO_LEFT
    // Split wide pages: which half of each wide page is shown (0 first, 1 second).
    val wide = remember(pages) { mutableStateMapOf<Int, Boolean>() }
    val halves = remember(pages) { mutableStateMapOf<Int, Int>() }
    LaunchedEffect(pager, layout) {
        var previous = pager.currentPage
        snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { now ->
            val page = now - layout.lead
            // Coming back to a split page starts at its second half.
            if (prefs.splitWidePages && page in pages.indices) halves[page] = if (now < previous && wide[page] == true) 1 else 0
            previous = now
            if (page in pages.indices) onPage(page)
        }
    }
    LaunchedEffect(pager, layout) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { settled ->
            when (layout.kind(settled)) {
                PagedItem.PREVIOUS_CHAPTER -> onPreviousChapter()
                PagedItem.NEXT_CHAPTER -> onNextChapter()
                PagedItem.PREVIOUS_TRANSITION -> if (!prefs.alwaysShowTransition) onPreviousChapter()
                PagedItem.NEXT_TRANSITION -> if (!prefs.alwaysShowTransition && hasNext) onNextChapter()
                PagedItem.PAGE -> Unit
            }
        }
    }
    Preload(pages, loader, cache, look, (pager.currentPage - layout.lead).coerceIn(0, pages.lastIndex))
    suspend fun go(target: Int) = if (prefs.animatePages) pager.animateScrollToPage(target) else pager.scrollToPage(target)
    val turn: (Int) -> Unit = turn@{ by ->
        val i = pager.currentPage
        val page = i - layout.lead
        if (prefs.splitWidePages && wide[page] == true) {
            val h = halves[page] ?: 0
            if (by > 0 && h == 0) {
                halves[page] = 1
                return@turn
            }
            if (by < 0 && h == 1) {
                halves[page] = 0
                return@turn
            }
        }
        val target = i + by
        when {
            target < 0 -> onPreviousChapter()
            target >= layout.count -> onNextChapter()
            else -> scope.launch { go(target) }
        }
    }
    if (autoScroll) {
        LaunchedEffect(prefs.autoScrollSeconds, pages) {
            while (isActive) {
                delay((prefs.autoScrollSeconds * 1000).toLong().coerceAtLeast(500))
                turn(1)
            }
        }
    }
    val tap: (Offset, IntSize) -> Unit = { at, size ->
        val x = (at.x / size.width).let { if (rtl) 1 - it else it }
        when (tapAction(state.tapZones ?: prefs.pagedTapZones, state.mode, x, at.y / size.height)) {
            TapAction.PREVIOUS -> turn(-1)
            TapAction.NEXT -> turn(1)
            TapAction.MENU -> onMenu()
        }
    }
    val content: @Composable (Int) -> Unit = { index ->
        when (layout.kind(index)) {
            PagedItem.PREVIOUS_CHAPTER, PagedItem.NEXT_CHAPTER -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            PagedItem.PREVIOUS_TRANSITION -> ChapterTransition(state, next = false, onTap = onMenu)
            PagedItem.NEXT_TRANSITION -> ChapterTransition(state, next = true, onTap = onMenu)
            PagedItem.PAGE -> {
                val page = index - layout.lead
                ZoomablePage(
                    page, pages[page], loader, cache, look,
                    boosted = page in state.boosted,
                    half = if (prefs.splitWidePages && wide[page] == true) halves[page] ?: 0 else null,
                    rtl = rtl,
                    autoBackground = prefs.background == ReaderBackground.AUTO,
                    doubleTapZoom = prefs.doubleTapZoom,
                    onTap = tap,
                    onZoom = { zoomed = it },
                    onLoaded = { b ->
                        if (b.height > b.width * TALL_PAGE) onTall()
                        wide[page] = PageTransforms.isWide(b)
                    },
                    onLongTap = onLongTap?.let { { it(page) } },
                )
            }
        }
    }
    if (state.mode == PageMode.VERTICAL) {
        // The next page is laid out ahead, so a swipe shows it already drawn.
        VerticalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1, key = { it }) { content(it) }
    } else {
        HorizontalPager(pager, Modifier.fillMaxSize(), reverseLayout = rtl, userScrollEnabled = !zoomed, beyondViewportPageCount = 1, key = { it }) { content(it) }
    }
}

private enum class PagedItem { PREVIOUS_CHAPTER, PREVIOUS_TRANSITION, PAGE, NEXT_TRANSITION, NEXT_CHAPTER }

/**
 * The pager's items: [previous chapter] [previous transition] pages… [next transition]
 * [next chapter]. The chapter items are only there when transitions are always shown (else
 * the transition itself moves on).
 */
private data class PagedLayout(val pages: Int, val hasPrevious: Boolean, val hasNext: Boolean, val alwaysTransition: Boolean) {
    private val previousChapter = hasPrevious && alwaysTransition
    private val nextChapter = hasNext && alwaysTransition
    val lead = (if (hasPrevious) 1 else 0) + (if (previousChapter) 1 else 0)
    val count = lead + pages + 1 + (if (nextChapter) 1 else 0)

    fun kind(index: Int): PagedItem = when {
        index < lead -> if (previousChapter && index == 0) PagedItem.PREVIOUS_CHAPTER else PagedItem.PREVIOUS_TRANSITION
        index < lead + pages -> PagedItem.PAGE
        index == lead + pages -> PagedItem.NEXT_TRANSITION
        else -> PagedItem.NEXT_CHAPTER
    }
}

/** One row of the continuous long strip. */
private sealed interface StripItem {
    val key: String

    /** Above the strip's first chapter: the way to the one before (loads it when seen). */
    data class Before(val chapter: Int) : StripItem {
        override val key get() = "before:$chapter"
    }

    data class PageItem(val chapter: Int, val index: Int, val page: Page) : StripItem {
        override val key get() = "c:$chapter:$index"
    }

    /** Between two chapters, or after the last one. */
    data class After(val chapter: Int, val nextLoaded: Boolean) : StripItem {
        override val key get() = "after:$chapter"
    }
}

/**
 * The long strip, continuous as TachiyomiSY's: the chapters follow one another as you scroll,
 * the next one fetched while the end of this one comes near (and the previous one at the
 * start), with a slim divider between them. The chapter at the top is the one being read.
 */
@Composable
private fun Strip(
    state: PageReaderViewModel.State,
    prefs: ReaderPrefs,
    loader: PageLoader,
    cache: PageCache,
    look: PageLook,
    autoScroll: Boolean,
    onAt: (chapter: Int, page: Int) -> Unit,
    onMenu: () -> Unit,
    onAppend: () -> Unit,
    onPrepend: () -> Unit,
    onLongTap: ((Int) -> Unit)?,
) {
    val items = remember(state.strip, state.stripPages, state.skip) {
        buildList {
            val first = state.strip.firstOrNull()
            if (first != null && state.step(first, -1) != null) add(StripItem.Before(first))
            state.strip.forEachIndexed { n, c ->
                state.stripPages[c].orEmpty().forEachIndexed { i, p -> add(StripItem.PageItem(c, i, p)) }
                add(StripItem.After(c, nextLoaded = n < state.strip.lastIndex))
            }
        }
    }
    val startIndex = remember(state.stripSession) {
        items.indexOfFirst { it is StripItem.PageItem && it.chapter == state.chapter && it.index == state.startPage }.coerceAtLeast(0)
    }
    val list = remember(state.stripSession) { LazyListState(firstVisibleItemIndex = startIndex) }
    val currentItems by rememberUpdatedState(items)
    val current by rememberUpdatedState(state)
    LaunchedEffect(state.jumpId) {
        if (state.jumpId > 0) {
            val at = currentItems.indexOfFirst { it is StripItem.PageItem && it.chapter == state.chapter && it.index == state.jumpTo }
            if (at >= 0) list.scrollToItem(at)
        }
    }
    val scope = rememberCoroutineScope()
    // Which page is at the top (its chapter becomes the one being read).
    LaunchedEffect(list) {
        snapshotFlow { currentItems.getOrNull(list.firstVisibleItemIndex) }.distinctUntilChanged().collect { item ->
            if (item is StripItem.PageItem) onAt(item.chapter, item.index)
        }
    }
    // The next chapter is fetched a few pages before this one ends; the previous one at the start.
    LaunchedEffect(list) {
        snapshotFlow {
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val tail = currentItems.lastIndex
            (last >= tail - STRIP_AHEAD) to tail
        }.distinctUntilChanged().map { it.first }.collect { nearEnd -> if (nearEnd && current.strip.lastOrNull()?.let { current.step(it, 1) } != null) onAppend() }
    }
    LaunchedEffect(list) {
        snapshotFlow { (list.firstVisibleItemIndex <= 1) to currentItems.size }.distinctUntilChanged().map { it.first }.collect { nearStart ->
            if (nearStart && current.strip.firstOrNull()?.let { current.step(it, -1) } != null) onPrepend()
        }
    }
    val pageItems = remember(items) { items.filterIsInstance<StripItem.PageItem>() }
    val flatIndex = remember(pageItems) { pageItems.map { it.page } }
    val top = currentItems.getOrNull(list.firstVisibleItemIndex)
    val here = (top as? StripItem.PageItem)?.let { t -> pageItems.indexOf(t) } ?: 0
    Preload(flatIndex, loader, cache, look, here.coerceAtLeast(0), slices = true, ahead = STRIP_PRELOAD)
    // Pages not loaded yet take the height of the last one seen, so the strip doesn't jump.
    var lastAspect by remember { mutableFloatStateOf(0.7f) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    val minScale = if (prefs.disableZoomOut) 1f else MIN_STRIP_ZOOM
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val height = with(density) { maxHeight.toPx() }
        val width = with(density) { maxWidth.toPx() }
        if (autoScroll) {
            LaunchedEffect(prefs.autoScrollSeconds, prefs.smoothAutoScroll, state.stripSession) {
                val seconds = prefs.autoScrollSeconds.coerceAtLeast(0.5f)
                if (prefs.smoothAutoScroll) {
                    // A screen's height every interval, a little each frame.
                    var last = 0L
                    while (isActive) {
                        val now = withFrameNanos { it }
                        if (last != 0L) list.scrollBy(height / seconds * ((now - last) / 1_000_000_000f))
                        last = now
                    }
                } else {
                    while (isActive) {
                        delay((seconds * 1000).toLong())
                        list.animateScrollBy(height * 0.9f)
                    }
                }
            }
        }
        val padding = with(density) { (width * prefs.sidePadding / 100f).toDp() }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(horizontal = padding),
            verticalArrangement = if (state.mode == PageMode.WEBTOON_GAPS) Arrangement.spacedBy(16.dp) else Arrangement.Top,
            modifier = Modifier
                .fillMaxWidth()
                // Zoomed out, the strip lays out more of itself so the screen stays full.
                .requiredHeight(maxHeight / scale.coerceAtMost(1f))
                .pointerInput(prefs.stripTapZones, state.tapZones, prefs.stripDoubleTapZoom, onLongTap) {
                    detectTapGestures(
                        onDoubleTap = if (prefs.stripDoubleTapZoom) {
                            {
                                scale = if (scale != 1f) 1f else STRIP_DOUBLE_TAP_ZOOM
                                offsetX = 0f
                            }
                        } else {
                            null
                        },
                        onLongPress = onLongTap?.let { action ->
                            { _ ->
                                (currentItems.getOrNull(list.firstVisibleItemIndex) as? StripItem.PageItem)
                                    ?.takeIf { it.chapter == state.chapter }?.let { action(it.index) }
                            }
                        },
                        onTap = { at ->
                            when (tapAction(state.tapZones ?: prefs.stripTapZones, state.mode, at.x / size.width, at.y / size.height)) {
                                TapAction.PREVIOUS -> scope.launch { list.animateScrollBy(-height * 0.8f) }
                                TapAction.NEXT -> scope.launch { list.animateScrollBy(height * 0.8f) }
                                TapAction.MENU -> onMenu()
                            }
                        },
                    )
                }
                .pointerInput(minScale) {
                    // Two fingers zoom the strip; zoomed in, one finger also pans sideways.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } >= 2) {
                                scale = (scale * event.calculateZoom()).coerceIn(minScale, MAX_STRIP_ZOOM)
                                val limit = width * (scale - 1).coerceAtLeast(0f) / 2
                                offsetX = (offsetX + event.calculatePan().x).coerceIn(-limit, limit)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (scale > 1f) {
                                val limit = width * (scale - 1) / 2
                                offsetX = (offsetX + event.calculatePan().x).coerceIn(-limit, limit)
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                },
        ) {
            items(items, key = { it.key }, contentType = { it::class }) { item ->
                when (item) {
                    is StripItem.Before -> StripDivider(state, finished = state.step(item.chapter, -1) ?: item.chapter, next = item.chapter, loading = true)
                    is StripItem.PageItem -> StripPage(
                        item.page, loader, cache, look,
                        boosted = item.chapter == state.chapter && item.index in state.boosted,
                        placeholderAspect = lastAspect,
                        onAspect = { lastAspect = it },
                    )
                    is StripItem.After -> {
                        val next = state.step(item.chapter, 1)
                        if (next == null) {
                            ChapterTransitionFor(state, item.chapter, onTap = onMenu)
                        } else {
                            StripDivider(state, finished = item.chapter, next = next, loading = !item.nextLoaded)
                        }
                    }
                }
            }
        }
    }
}

/** Between two chapters of the strip: "Finished" and "Next", as TachiyomiSY's divider. */
@Composable
private fun StripDivider(state: PageReaderViewModel.State, finished: Int, next: Int, loading: Boolean) {
    val label = MaterialTheme.typography.labelLarge.copy(color = Color.White.copy(alpha = 0.7f))
    val title = MaterialTheme.typography.titleSmall.copy(color = Color.White)
    Column(
        Modifier.fillMaxWidth().background(Color.Black).padding(horizontal = 32.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Finished:", style = label)
        Text(state.chapters.getOrNull(finished)?.title.orEmpty(), style = title)
        Spacer(Modifier.padding(4.dp))
        Text("Next:", style = label)
        Text(state.chapters.getOrNull(next)?.title.orEmpty(), style = title)
        if (loading) CircularProgressIndicator(Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally))
    }
}

/** After the last chapter: there's no next one. */
@Composable
private fun ChapterTransitionFor(state: PageReaderViewModel.State, chapter: Int, onTap: () -> Unit) {
    val label = MaterialTheme.typography.labelLarge.copy(color = Color.White.copy(alpha = 0.7f))
    val title = MaterialTheme.typography.titleMedium.copy(color = Color.White)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 64.dp).pointerInput(Unit) { detectTapGestures { onTap() } },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Finished:", style = label)
        Text(state.chapters.getOrNull(chapter)?.title.orEmpty(), style = title)
        Spacer(Modifier.padding(6.dp))
        Text("There's no next chapter", style = title)
    }
}

/** Loads the next pages ahead. */
@Composable
private fun Preload(
    pages: List<Page>,
    loader: PageLoader,
    cache: PageCache,
    look: PageLook,
    current: Int,
    slices: Boolean = false,
    ahead: Int = PRELOAD,
) {
    val width = widthPx()
    LaunchedEffect(pages, current, look) {
        for (i in current + 1..minOf(current + ahead, pages.lastIndex)) {
            val p = pages[i]
            val key = cacheKey(p, look, slices)
            if (cache[key] == null) runCatching { withContext(Dispatchers.Default) { fetch(loader, p, width, look, slices, false) } }.getOrNull()?.let { cache[key] = it }
        }
    }
}

private fun cacheKey(page: Page, look: PageLook, slices: Boolean) = "${page.imageUrl}|${look.crop}|${look.rotateWide}|$slices"

/**
 * A page as the reader draws it: one picture (paged), or full-resolution slices (the long
 * strip), with the settings' transforms. Uploaded to the GPU ahead of drawing.
 */
private suspend fun fetch(loader: PageLoader, page: Page, width: Int, look: PageLook, slices: Boolean, boost: Boolean): List<Bitmap>? {
    val parts = if (slices) {
        loader.parts(page, width, boost)?.let { p -> if (p.size == 1) listOf(transform(p[0], look)) else p }
    } else {
        loader.bitmap(page, width, boost)?.let { listOf(transform(it, look)) }
    }
    parts?.forEach { it.prepareToDraw() }
    return parts
}

/** The page as the settings want it drawn: borders cropped, a wide page turned to fit. */
private fun transform(bitmap: Bitmap, look: PageLook): Bitmap {
    var b = bitmap
    if (look.crop) b = PageTransforms.cropBorders(b)
    if (look.rotateWide && PageTransforms.isWide(b)) b = PageTransforms.rotate(b)
    return b
}

@Composable
private fun widthPx(): Int = LocalContext.current.resources.displayMetrics.widthPixels.coerceAtLeast(480)

@Composable
private fun loadPage(page: Page, loader: PageLoader, cache: PageCache, look: PageLook, attempt: Int, boosted: Boolean, slices: Boolean = false): PageLoad {
    val width = widthPx()
    val key = cacheKey(page, look, slices)
    val result by produceState<PageLoad>(cache[key]?.let { PageLoad.Ready(it) } ?: PageLoad.Loading, key, attempt, look.retry, boosted) {
        cache[key]?.let {
            value = PageLoad.Ready(it)
            return@produceState
        }
        value = PageLoad.Loading
        value = runCatching { withContext(Dispatchers.Default) { fetch(loader, page, width, look, slices, boosted) } }.fold(
            { b -> b?.also { cache[key] = it }?.let { PageLoad.Ready(it) } ?: PageLoad.Failed("The page couldn't be loaded") },
            { e -> PageLoad.Failed(e.message ?: "The page couldn't be loaded") },
        )
    }
    return result
}

private sealed interface PageLoad {
    data object Loading : PageLoad
    data class Ready(val parts: List<Bitmap>) : PageLoad {
        val bitmap: Bitmap get() = parts.first()
    }
    data class Failed(val message: String) : PageLoad
}

@Composable
private fun ZoomablePage(
    index: Int,
    page: Page,
    loader: PageLoader,
    cache: PageCache,
    look: PageLook,
    boosted: Boolean,
    /** Which half of a split wide page to show (null: the whole page). */
    half: Int?,
    rtl: Boolean,
    autoBackground: Boolean,
    doubleTapZoom: Boolean,
    onTap: (Offset, IntSize) -> Unit,
    onZoom: (Boolean) -> Unit,
    onLoaded: (Bitmap) -> Unit,
    onLongTap: (() -> Unit)?,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val load = loadPage(page, loader, cache, look, attempt, boosted)
    val ready = (load as? PageLoad.Ready)?.bitmap
    val light = remember(ready, autoBackground) { ready != null && autoBackground && PageTransforms.isLight(ready) }
    fun clamp(o: Offset): Offset {
        val maxX = size.width * (scale - 1) / 2
        val maxY = size.height * (scale - 1) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(if (light) Color.White else Color.Transparent)
            .pointerInput(doubleTapZoom, onLongTap) {
                size = this.size
                detectTapGestures(
                    onDoubleTap = if (doubleTapZoom) {
                        { at ->
                            if (scale > 1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = DOUBLE_TAP_ZOOM
                                offset = clamp((Offset(size.width / 2f, size.height / 2f) - at) * (DOUBLE_TAP_ZOOM - 1))
                            }
                            onZoom(scale > 1f)
                        }
                    } else {
                        null
                    },
                    onLongPress = onLongTap?.let { action -> { _ -> action() } },
                    onTap = { at -> onTap(at, size) },
                )
            }
            .pointerInput(Unit) {
                // Pinch to zoom; one finger pans only while zoomed (else the pager turns pages).
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || scale > 1f) {
                            val zoom = event.calculateZoom()
                            scale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                            offset = if (scale == 1f) Offset.Zero else clamp(offset + event.calculatePan())
                            onZoom(scale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (load) {
            PageLoad.Loading -> CircularProgressIndicator()
            is PageLoad.Failed -> PageError(load.message) { attempt++ }
            is PageLoad.Ready -> {
                LaunchedEffect(load.bitmap) { onLoaded(load.bitmap) }
                val shown = remember(load.bitmap, half, rtl) { if (half == null) load.bitmap else PageTransforms.half(load.bitmap, half == 0, rtl) }
                Image(
                    shown.asImageBitmap(),
                    contentDescription = "Page ${index + 1}",
                    contentScale = ContentScale.Fit,
                    colorFilter = LocalPageFilter.current,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                )
            }
        }
    }
}

@Composable
private fun StripPage(
    page: Page,
    loader: PageLoader,
    cache: PageCache,
    look: PageLook,
    boosted: Boolean,
    placeholderAspect: Float = 0.7f,
    onAspect: (Float) -> Unit = {},
) {
    var attempt by remember { mutableIntStateOf(0) }
    when (val load = loadPage(page, loader, cache, look, attempt, boosted, slices = true)) {
        PageLoad.Loading -> Box(Modifier.fillMaxWidth().aspectRatio(placeholderAspect), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is PageLoad.Failed -> Box(Modifier.fillMaxWidth().aspectRatio(placeholderAspect)) { PageError(load.message) { attempt++ } }
        is PageLoad.Ready -> {
            val w = load.parts.first().width
            val h = load.parts.sumOf { it.height }.coerceAtLeast(1)
            LaunchedEffect(load) { onAspect(w.toFloat() / h) }
            // A tall page comes in full-resolution slices, drawn one under the other.
            Column(Modifier.fillMaxWidth()) {
                for (part in load.parts) {
                    Image(
                        part.asImageBitmap(),
                        contentDescription = if (part === load.parts.first()) "Page ${page.index + 1}" else null,
                        contentScale = ContentScale.FillWidth,
                        colorFilter = LocalPageFilter.current,
                        modifier = Modifier.fillMaxWidth().aspectRatio(part.width.toFloat() / part.height.coerceAtLeast(1)),
                    )
                }
            }
        }
    }
}

/** Grayscale and/or inverted colors, as one color matrix. */
private fun pageColorFilter(grayscale: Boolean, inverted: Boolean): ColorFilter? {
    if (!grayscale && !inverted) return null
    val matrix = ColorMatrix()
    if (grayscale) matrix.setToSaturation(0f)
    if (inverted) {
        matrix *= ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }
    return ColorFilter.colorMatrix(matrix)
}

/** Saves [bitmap] in Pictures/Sylph; null before Android 10 (it would need a storage permission). */
private suspend fun savePicture(context: Context, bitmap: Bitmap, name: String): android.net.Uri? = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext null
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(80) + ".jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Sylph")
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
    runCatching { resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
        .getOrElse {
            resolver.delete(uri, null, null)
            return@withContext null
        }
    uri
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun PageError(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = Color.White, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

/**
 * Between two chapters, as TachiyomiSY: "Finished" and "Next" (or "Current" and "Previous"),
 * or that there is no chapter that way.
 */
@Composable
private fun ChapterTransition(state: PageReaderViewModel.State, next: Boolean, onTap: () -> Unit, modifier: Modifier = Modifier.fillMaxSize()) {
    val current = state.chapters.getOrNull(state.chapter)?.title.orEmpty()
    val other = (if (next) state.next else state.previous)?.let { state.chapters.getOrNull(it)?.title }
    val label = MaterialTheme.typography.labelLarge.copy(color = Color.White.copy(alpha = 0.7f))
    val title = MaterialTheme.typography.titleMedium.copy(color = Color.White)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp)
            .pointerInput(Unit) { detectTapGestures { onTap() } },
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        if (other == null) {
            Text(if (next) "Finished:" else "Current:", style = label)
            Text(current, style = title)
            Spacer(Modifier.padding(6.dp))
            Text(if (next) "There's no next chapter" else "There's no previous chapter", style = title)
        } else if (next) {
            Text("Finished:", style = label)
            Text(current, style = title)
            Spacer(Modifier.padding(6.dp))
            Text("Next:", style = label)
            Text(other, style = title)
        } else {
            Text("Previous:", style = label)
            Text(other, style = title)
            Spacer(Modifier.padding(6.dp))
            Text("Current:", style = label)
            Text(current, style = title)
        }
    }
}

@Composable
private fun Message(text: String, onRetry: (() -> Unit)?, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = Color.White, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onRetry != null) Button(onClick = onRetry) { Text("Try again") }
            TextButton(onClick = onBack) { Text("Back") }
        }
    }
}

private const val PRELOAD = 3

/** Pages loaded ahead in the long strip, and how near its end the next chapter is fetched. */
private const val STRIP_PRELOAD = 5
private const val STRIP_AHEAD = 4
private const val MAX_STRIP_CHAPTERS = 3

/** A page this many times taller than wide is a webtoon's strip. */
private const val TALL_PAGE = 2.5f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val STRIP_DOUBLE_TAP_ZOOM = 2f
private const val MIN_STRIP_ZOOM = 0.5f
private const val MAX_STRIP_ZOOM = 3f
private const val FLASH_MS = 100L
