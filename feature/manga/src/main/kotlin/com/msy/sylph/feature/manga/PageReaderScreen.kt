@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.manga

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How pages follow each other. */
enum class PageMode(val label: String) {
    RIGHT_TO_LEFT("Right to left (manga)"),
    LEFT_TO_RIGHT("Left to right (comics)"),
    VERTICAL("Vertical pages"),
    WEBTOON("Long strip (webtoon)"),
}

/** The reading mode per book, and the default for comics and for PDFs. */
class PageReaderSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pages", Context.MODE_PRIVATE)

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
        get() = prefs.getBoolean("autoWebtoon", true)
        set(value) {
            prefs.edit().putBoolean("autoWebtoon", value).apply()
        }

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
        /** Manhwa and webtoons open as a long strip. */
        val autoWebtoon: Boolean = true,
        /** A page the slider asked for; [jumpId] changes with each request. */
        val jumpTo: Int = 0,
        val jumpId: Int = 0,
        val error: String? = null,
        val mode: PageMode = PageMode.RIGHT_TO_LEFT,
    )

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
                it.copy(title = pages.entry.title, kind = kind, chapters = pages.installments, mode = mode, autoWebtoon = settings.autoWebtoon)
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
        _state.update { it.copy(chapter = chapter, pages = null, error = null, jumpTo = 0, jumpId = 0) }
        loading = viewModelScope.launch {
            book.pages(installment)
                .onSuccess { content ->
                    val start = if (page < 0) content.pages.lastIndex else page.coerceIn(0, (content.pages.size - 1).coerceAtLeast(0))
                    _state.update { it.copy(pages = content.pages, startPage = start) }
                    repo.recordVisit(key, chapter, installment.title, VisitMode.READ)
                    onPage(start)
                }
                .onFailure { e -> _state.update { it.copy(error = e.message ?: "The chapter couldn't be loaded") } }
        }
    }

    /** The page now shown: saved as where reading continues; the last page marks the chapter read. */
    /** A page far taller than wide: a webtoon, read as a long strip unless a mode was chosen. */
    fun pageIsTall() {
        if (_state.value.mode == PageMode.WEBTOON || settings.hasModeFor(key) || !settings.autoWebtoon) return
        settings.setMode(key, PageMode.WEBTOON)
        _state.update { it.copy(mode = PageMode.WEBTOON) }
    }

    fun setAutoWebtoon(on: Boolean) {
        settings.autoWebtoon = on
        _state.update { it.copy(autoWebtoon = on) }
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

    fun setMode(mode: PageMode) {
        settings.setMode(key, mode)
        _state.update { it.copy(mode = mode) }
    }

    fun setDefaultMode(mode: PageMode) {
        settings.setDefault(_state.value.kind, mode)
        setMode(mode)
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

/**
 * Comics and PDFs, page by page (right to left, left to right or vertically, with pinch
 * and double-tap zoom) or as a long strip. Tap the sides to turn pages and the middle for
 * the controls.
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
) {
    val vm: PageReaderViewModel = viewModel(key = "pages:$bookKey#$chapter#$page") { PageReaderViewModel(repo, settings, bookKey, chapter, page) }
    val state by vm.state.collectAsStateWithLifecycle()
    var controls by remember { mutableStateOf(false) }
    val cache = remember { PageCache(48 * 1024 * 1024) }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        vm.resumed()
        onDispose {
            view.keepScreenOn = false
            vm.paused()
        }
    }
    BackHandler(enabled = controls) { controls = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val pages = state.pages
        when {
            state.error != null -> Message(state.error!!, onRetry = { vm.load(state.chapter) }, onBack = onBack)
            pages == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            pages.isEmpty() -> Message("This chapter has no pages", onRetry = null, onBack = onBack)
            else -> {
                val hasNext = state.chapter < state.chapters.lastIndex
                val hasPrevious = state.chapter > 0
                val tap: (Zone) -> Unit = { zone ->
                    when (zone) {
                        Zone.MENU -> controls = !controls
                        else -> Unit
                    }
                }
                if (state.mode == PageMode.WEBTOON) {
                    Strip(
                        state, pages, images, cache,
                        onPage = vm::onPage,
                        onMenu = { controls = !controls },
                        onNextChapter = { if (hasNext) vm.load(state.chapter + 1) },
                        hasNext = hasNext,
                    )
                } else {
                    Paged(
                        state, pages, images, cache,
                        onPage = vm::onPage,
                        onTap = tap,
                        onNextChapter = { if (hasNext) vm.load(state.chapter + 1) },
                        onPreviousChapter = { if (hasPrevious) vm.load(state.chapter - 1, -1) },
                        hasNext = hasNext,
                        onTall = vm::pageIsTall,
                    )
                }
            }
        }

        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            var menu by remember { mutableStateOf(false) }
            TopAppBar(
                title = {
                    Column {
                        Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        state.chapters.getOrNull(state.chapter)?.let {
                            Text(it.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(SylphIcons.Settings, contentDescription = "Reading mode") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            for (mode in PageMode.entries) {
                                DropdownMenuItem(
                                    text = { Text(mode.label) },
                                    leadingIcon = { if (mode == state.mode) Icon(SylphIcons.Check, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        vm.setMode(mode)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Long strip for manhwa and webtoons") },
                                leadingIcon = { if (state.autoWebtoon) Icon(SylphIcons.Check, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    vm.setAutoWebtoon(!state.autoWebtoon)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Use for every ${if (state.kind == MediaKind.MANGA) "comic" else "PDF"}") },
                                onClick = {
                                    menu = false
                                    vm.setDefaultMode(state.mode)
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
            )
        }
        AnimatedVisibility(controls && state.pages != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                // As TachiyomiSY: previous chapter, the page slider between page numbers, next chapter.
                val count = state.pages?.size ?: 0
                var dragging by remember { mutableStateOf<Float?>(null) }
                val rtl = state.mode == PageMode.RIGHT_TO_LEFT
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    if (state.chapters.size > 1) {
                        Text(
                            "Chapter ${state.chapter + 1} of ${state.chapters.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // Right to left reads from the right: the whole bar is laid out that way, as in Mihon.
                    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { vm.load(state.chapter - 1) }, enabled = state.chapter > 0) {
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
                        IconButton(onClick = { vm.load(state.chapter + 1) }, enabled = state.chapter < state.chapters.lastIndex) {
                            Icon(if (rtl) SylphIcons.SkipPrevious else SylphIcons.SkipNext, contentDescription = "Next chapter")
                        }
                    }
                    }
                }
            }
        }
    }
}

private enum class Zone { PREVIOUS, MENU, NEXT }

@Composable
private fun Paged(
    state: PageReaderViewModel.State,
    pages: List<Page>,
    images: PageImages,
    cache: PageCache,
    onPage: (Int) -> Unit,
    onTap: (Zone) -> Unit,
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit,
    hasNext: Boolean,
    onTall: () -> Unit = {},
) {
    // One more page at the end: the chapter's end, with the way to the next one.
    val pager = rememberPagerState(initialPage = state.startPage) { pages.size + 1 }
    LaunchedEffect(state.jumpId) { if (state.jumpId > 0) pager.scrollToPage(state.jumpTo.coerceIn(0, pages.size)) }
    val scope = rememberCoroutineScope()
    var zoomed by remember { mutableStateOf(false) }
    LaunchedEffect(pager, pages) {
        snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { onPage(it) }
    }
    Preload(pages, images, cache, pager.currentPage)
    val turn: (Int) -> Unit = { by ->
        val target = pager.currentPage + by
        when {
            target < 0 -> onPreviousChapter()
            target > pages.size -> onNextChapter()
            else -> scope.launch { pager.scrollToPage(target) }
        }
    }
    val rtl = state.mode == PageMode.RIGHT_TO_LEFT
    val tap: (Offset, IntSize) -> Unit = { at, size ->
        val third = if (state.mode == PageMode.VERTICAL) at.y / size.height else at.x / size.width
        when {
            third < 1f / 3 -> turn(if (rtl) 1 else -1)
            third > 2f / 3 -> turn(if (rtl) -1 else 1)
            else -> onTap(Zone.MENU)
        }
    }
    val content: @Composable (Int) -> Unit = { index ->
        if (index == pages.size) {
            ChapterEnd(hasNext, onNextChapter, onTap = { onTap(Zone.MENU) })
        } else {
            ZoomablePage(pages[index], images, cache, onTap = tap, onZoom = { zoomed = it }, onTall = onTall)
        }
    }
    if (state.mode == PageMode.VERTICAL) {
        VerticalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { it }) { content(it) }
    } else {
        HorizontalPager(pager, Modifier.fillMaxSize(), reverseLayout = rtl, userScrollEnabled = !zoomed, key = { it }) { content(it) }
    }
}

@Composable
private fun Strip(
    state: PageReaderViewModel.State,
    pages: List<Page>,
    images: PageImages,
    cache: PageCache,
    onPage: (Int) -> Unit,
    onMenu: () -> Unit,
    onNextChapter: () -> Unit,
    hasNext: Boolean,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.startPage)
    LaunchedEffect(state.jumpId) { if (state.jumpId > 0) list.scrollToItem(state.jumpTo.coerceIn(0, pages.size)) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(list, pages) {
        snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect { if (it < pages.size) onPage(it) }
    }
    Preload(pages, images, cache, list.firstVisibleItemIndex)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = with(LocalDensity.current) { maxHeight.toPx() }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { at ->
                    val part = at.y / size.height
                    when {
                        part < 1f / 3 -> scope.launch { list.animateScrollBy(-height * 0.8f) }
                        part > 2f / 3 -> scope.launch { list.animateScrollBy(height * 0.8f) }
                        else -> onMenu()
                    }
                }
            },
        ) {
            itemsIndexed(pages, key = { i, p -> "$i:${p.imageUrl}" }) { _, page -> StripPage(page, images, cache) }
            item { ChapterEnd(hasNext, onNextChapter, onTap = onMenu) }
        }
    }
}

/** Loads the next pages ahead. */
@Composable
private fun Preload(pages: List<Page>, images: PageImages, cache: PageCache, current: Int) {
    val width = widthPx()
    LaunchedEffect(pages, current) {
        for (i in current + 1..minOf(current + PRELOAD, pages.lastIndex)) {
            val p = pages[i]
            if (cache[p.imageUrl] == null) runCatching { images.bitmap(p, width) }.getOrNull()?.let { cache[p.imageUrl] = it }
        }
    }
}

@Composable
private fun widthPx(): Int = LocalContext.current.resources.displayMetrics.widthPixels.coerceAtLeast(480)

@Composable
private fun loadPage(page: Page, images: PageImages, cache: PageCache, attempt: Int): PageLoad {
    val width = widthPx()
    val result by produceState<PageLoad>(cache[page.imageUrl]?.let { PageLoad.Ready(it) } ?: PageLoad.Loading, page.imageUrl, attempt) {
        if (value is PageLoad.Ready) return@produceState
        value = PageLoad.Loading
        value = runCatching { images.bitmap(page, width) }.fold(
            { b -> b?.also { cache[page.imageUrl] = it }?.let { PageLoad.Ready(it) } ?: PageLoad.Failed("The page couldn't be loaded") },
            { e -> PageLoad.Failed(e.message ?: "The page couldn't be loaded") },
        )
    }
    return result
}

private sealed interface PageLoad {
    data object Loading : PageLoad
    data class Ready(val bitmap: Bitmap) : PageLoad
    data class Failed(val message: String) : PageLoad
}

@Composable
private fun ZoomablePage(
    page: Page,
    images: PageImages,
    cache: PageCache,
    onTap: (Offset, IntSize) -> Unit,
    onZoom: (Boolean) -> Unit,
    /** The page is far taller than wide (a webtoon's strip). */
    onTall: () -> Unit = {},
) {
    var attempt by remember { mutableIntStateOf(0) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun clamp(o: Offset): Offset {
        val maxX = size.width * (scale - 1) / 2
        val maxY = size.height * (scale - 1) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                size = this.size
                detectTapGestures(
                    onDoubleTap = { at ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = DOUBLE_TAP_ZOOM
                            offset = clamp((Offset(size.width / 2f, size.height / 2f) - at) * (DOUBLE_TAP_ZOOM - 1))
                        }
                        onZoom(scale > 1f)
                    },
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
        when (val load = loadPage(page, images, cache, attempt)) {
            PageLoad.Loading -> CircularProgressIndicator()
            is PageLoad.Failed -> PageError(load.message) { attempt++ }
            is PageLoad.Ready -> {
                LaunchedEffect(load.bitmap) { if (load.bitmap.height > load.bitmap.width * TALL_PAGE) onTall() }
                Image(
                    load.bitmap.asImageBitmap(),
                    contentDescription = "Page ${page.index + 1}",
                    contentScale = ContentScale.Fit,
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
private fun StripPage(page: Page, images: PageImages, cache: PageCache) {
    var attempt by remember { mutableIntStateOf(0) }
    when (val load = loadPage(page, images, cache, attempt)) {
        PageLoad.Loading -> Box(Modifier.fillMaxWidth().aspectRatio(0.7f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is PageLoad.Failed -> Box(Modifier.fillMaxWidth().aspectRatio(0.7f)) { PageError(load.message) { attempt++ } }
        is PageLoad.Ready -> Image(
            load.bitmap.asImageBitmap(),
            contentDescription = "Page ${page.index + 1}",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().aspectRatio(load.bitmap.width.toFloat() / load.bitmap.height.coerceAtLeast(1)),
        )
    }
}

@Composable
private fun PageError(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = Color.White, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable
private fun ChapterEnd(hasNext: Boolean, onNext: () -> Unit, onTap: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().fillMaxSize().padding(32.dp).pointerInput(Unit) { detectTapGestures { onTap() } },
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (hasNext) "End of the chapter" else "You've reached the end", color = Color.White, style = MaterialTheme.typography.titleMedium)
        if (hasNext) Button(onClick = onNext) { Text("Next chapter") }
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

/** A page this many times taller than wide is a webtoon's strip. */
private const val TALL_PAGE = 2.5f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
