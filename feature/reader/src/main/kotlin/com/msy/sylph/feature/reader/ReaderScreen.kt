package com.msy.sylph.feature.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.Bookmark
import com.msy.sylph.core.data.ChapterProgress
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.data.SleepTimerState
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.TextBlock
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.playback.ListenState
import com.msy.sylph.playback.SleepTimer
import com.msy.sylph.playback.SpeechSettingsStore
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A page on screen. [height] is the page height it was laid out for: when the pages are laid
 * out again for a new height (the listening window opening or closing), the page is swapped
 * in place, without the page-turn animation.
 */
private data class PageKey(val chapter: Int, val page: Int, val height: Int = 0) : Comparable<PageKey> {
    override fun compareTo(other: PageKey) = compareValuesBy(this, other, { it.chapter }, { it.page })
}

/**
 * Pages of one chapter for one layout. Pagination runs asynchronously, so for a frame or
 * two after a chapter or font change the last result belongs to the previous chapter or
 * layout; it is only used when it matches what is on screen. A new height alone is the
 * exception: the old pages stay up (clipped) until the new ones are ready.
 */
private class Paginated(
    val chapter: Int,
    val typography: ReaderTypography,
    val width: Int,
    val height: Int,
    val pages: List<ReaderPage>,
)

/** Page turning shared by taps, swipes and volume keys. */
private class PageNavigator {
    var next: () -> Unit = {}
    var previous: () -> Unit = {}
}

/**
 * Paginated e-reader. Tap zones (configurable like Mihon's), swipes and optionally the
 * volume keys turn pages; the menu holds chapter navigation, listening and settings.
 * While listening, the spoken sentence and word are highlighted and pages follow the voice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    repo: LibraryRepository,
    session: ListeningSession,
    settingsStore: ReaderSettingsStore,
    bookKey: String,
    chapter: Int?,
    onBack: () -> Unit,
    /** Open [chapter] exactly at this block / character (e.g. a bookmark). */
    block: Int? = null,
    char: Int? = null,
) {
    val vm: ReaderViewModel = viewModel(key = "$bookKey#$chapter#$block#$char") {
        ReaderViewModel(repo, session, settingsStore, bookKey, chapter, block, char)
    }
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val sleepTimer by session.sleepTimer.collectAsStateWithLifecycle()
    val speech by session.speechSettings.settings.collectAsStateWithLifecycle()
    var showSpeechSettings by remember { mutableStateOf(false) }
    var bookmarkDialog by remember { mutableStateOf(false) }
    /** Long-pressed text, and that text when it is being bookmarked. */
    var selection by remember { mutableStateOf<TextSelection?>(null) }
    var selectionBookmark by remember { mutableStateOf<TextSelection?>(null) }
    val hits = remember { PageHitMap() }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val listen by vm.listen.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val latestSettings by rememberUpdatedState(settings)
    val colors = settings.theme.colors()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    var menu by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    /** Settings sheet open on this tab (0 Text, 1 Display, 2 Navigation), or null. */
    var settingsTab by remember { mutableStateOf<Int?>(null) }
    val showSettings = settingsTab != null
    BackHandler(enabled = menu) { menu = false }
    // Time on screen, for statistics: counted while the reader is resumed.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, vm) {
        var since = if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) System.currentTimeMillis() else 0L
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> since = System.currentTimeMillis()
                Lifecycle.Event.ON_PAUSE -> if (since > 0) {
                    vm.addReadingTime(System.currentTimeMillis() - since)
                    since = 0L
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (since > 0) vm.addReadingTime(System.currentTimeMillis() - since)
        }
    }
    ImmersiveWhileReading(
        hideBars = settings.fullscreen && !menu,
        keepScreenOn = settings.keepScreenOn,
        useCutout = settings.fullscreen,
    )

    val listeningHere = listen.entry?.key == bookKey && listen.isListening
    // Listening window: shown when listening starts here or from the menu's TTS button. Open
    // from the start when listening, so the first pages are laid out above it.
    var ttsWindow by remember { mutableStateOf(listeningHere) }
    LaunchedEffect(listeningHere) { if (listeningHere) ttsWindow = true }
    // Where the window's room ends and, while the menu is open, where its bottom bar starts
    // (root pixels): the window is lifted above that bar.
    var windowSlotBottom by remember { mutableFloatStateOf(0f) }
    var menuBarTop by remember { mutableStateOf<Float?>(null) }
    val current = ui.chapter
    var pageInfo by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var currentPage by remember { mutableStateOf<ReaderPage?>(null) }
    val navigator = remember { PageNavigator() }

    // Tap-zone map: on every change of layout, and on open if enabled.
    var showZones by remember { mutableStateOf(false) }
    var zonesSeen by remember { mutableStateOf<Pair<TapZones, TapInvert>?>(null) }
    LaunchedEffect(settings.tapZones, settings.tapInvert) {
        val firstTime = zonesSeen == null
        zonesSeen = settings.tapZones to settings.tapInvert
        if (!firstTime || settings.showTapZonesOnOpen) {
            showZones = true
            delay(1600)
            showZones = false
        }
    }

    // Volume keys need key focus on the page.
    val focus = remember { FocusRequester() }
    LaunchedEffect(menu, showSettings, showToc) {
        if (!menu && !showSettings && !showToc) runCatching { focus.requestFocus() }
    }

    val atBoundary: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                val s = latestSettings
                if (!s.volumeKeys || menu) return@onPreviewKeyEvent false
                val forward = when (e.key) {
                    Key.VolumeDown -> true
                    Key.VolumeUp -> false
                    else -> return@onPreviewKeyEvent false
                }
                if (e.type == KeyEventType.KeyDown) {
                    if (forward != s.invertVolumeKeys) navigator.next() else navigator.previous()
                }
                true // consume down and up, so the volume does not change
            },
    ) {
        // Fullscreen: the reader draws its own status line in the band beside the camera
        // cutout, where the system bar was; the text starts right below it. Insets ignore
        // bar visibility, so showing the menu never re-paginates.
        val insets = if (settings.fullscreen) {
            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        } else {
            WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
        }
        val marginLeft = settings.marginLeft.dp
        val marginRight = settings.marginRight.dp
        Column(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
            val (infoPage, infoCount) = pageInfo ?: (0 to 1)
            val infoValues = InfoValues(
                chapterTitle = current?.installment?.title.orEmpty(),
                bookTitle = ui.title,
                page = infoPage,
                pageCount = infoCount,
                chapterIndex = current?.index ?: 0,
                chapterCount = ui.chapters.size,
            )
            fun slot(slot: InfoSlot) = InfoItem.entries.filter { settings.info[it] == slot }
            val top = listOf(InfoSlot.TOP_LEFT, InfoSlot.TOP_CENTER, InfoSlot.TOP_RIGHT).map(::slot)
            val bottom = listOf(InfoSlot.BOTTOM_LEFT, InfoSlot.BOTTOM_CENTER, InfoSlot.BOTTOM_RIGHT).map(::slot)
            if (settings.fullscreen) {
                val band = rememberCutoutBand()
                ReaderStatusRow(
                    top[0], top[1], top[2], infoValues,
                    colors = colors,
                    marginStart = marginLeft,
                    marginEnd = marginRight,
                    height = maxOf(band.height, 28.dp),
                    cutouts = band.cutouts,
                )
            } else if (top.any { it.isNotEmpty() }) {
                ReaderStatusRow(top[0], top[1], top[2], infoValues, colors = colors, marginStart = marginLeft, marginEnd = marginRight)
            } else {
                Spacer(Modifier.height(12.dp))
            }

            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .padding(
                        start = marginLeft,
                        end = marginRight,
                        top = settings.marginTop.dp,
                        bottom = settings.marginBottom.dp,
                    ),
            ) {
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val density = LocalDensity.current
                val fontResolver = LocalFontFamilyResolver.current
                val direction = LocalLayoutDirection.current
                // Keyed on text settings only: toggling tap zones or fullscreen must not re-paginate.
                val typography = remember(
                    settings.fontSize, settings.lineSpacing, settings.font, settings.justify, density, colors.text,
                ) { ReaderTypography(settings, density, colors.text) }

                val paginated by produceState<Paginated?>(null, current, typography, width, height) {
                    val ch = current ?: return@produceState
                    value = withContext(Dispatchers.Default) {
                        val measurer = TextMeasurer(fontResolver, density, direction, cacheSize = 0)
                        Paginated(ch.index, typography, width, height, paginate(ch.content.blocks, measurer, typography, width, height))
                    }
                }

                // Only the height changed (the listening window opened or closed): the old pages
                // stay up until the new ones are ready, instead of a flash of the spinner.
                val shown = paginated?.takeIf {
                    it.chapter == current?.index && it.typography === typography && it.width == width
                }
                val pos = ui.position
                if (current == null || shown == null || pos == null || pos.chapter != current.index) {
                    if (ui.error == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.accent)
                } else {
                    val list = shown.pages
                    val pageIndex = if (pos.atEnd) list.lastIndex else pageIndexFor(list, pos.block, pos.char)
                    val key = PageKey(current.index, pageIndex, shown.height)
                    SideEffect { hits.showPage(key) }
                    LaunchedEffect(key) { selection = null }
                    LaunchedEffect(key, list) {
                        pageInfo = pageIndex to list.size
                        currentPage = list[pageIndex]
                        vm.onPageShown(list[pageIndex], pageIndex, list.size)
                    }
                    SideEffect {
                        navigator.next = {
                            session.onPageTurned()
                            if (pageIndex < list.lastIndex) {
                                vm.turnTo(list[pageIndex + 1], pageIndex + 1, list.size)
                            } else if (!vm.nextChapter()) {
                                atBoundary("This is the last chapter")
                            }
                        }
                        navigator.previous = {
                            session.onPageTurned()
                            if (pageIndex > 0) {
                                vm.turnTo(list[pageIndex - 1], pageIndex - 1, list.size)
                            } else if (!vm.previousChapter()) {
                                atBoundary("This is the first chapter")
                            }
                        }
                    }
                    val swipe = with(density) { 56.dp.toPx() }

                    AnimatedContent(
                        targetState = key,
                        transitionSpec = {
                            // Pages laid out again for a new height swap in place: no page turn.
                            if (!latestSettings.animatePageTurns || initialState.height != targetState.height) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                val forward = targetState > initialState
                                (slideInHorizontally(tween(220)) { if (forward) it else -it } + fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(tween(220)) { if (forward) -it / 3 else it / 3 } + fadeOut(tween(160)))
                            }
                        },
                        label = "page",
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { hits.container = it }
                            .pointerInput(Unit) {
                                detectTapGestures(onLongPress = { /* handled by the selection gesture */ }) { o ->
                                    if (selection != null) {
                                        selection = null
                                        return@detectTapGestures
                                    }
                                    if (menu) {
                                        menu = false
                                        return@detectTapGestures
                                    }
                                    val s = latestSettings
                                    when (s.tapZones.actionAt(o.x / size.width, o.y / size.height, s.tapInvert)) {
                                        TapAction.PREVIOUS -> navigator.previous()
                                        TapAction.NEXT -> navigator.next()
                                        TapAction.MENU -> menu = true
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                var dx = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { dx = 0f },
                                    onDragEnd = {
                                        if (selection == null) {
                                            if (dx < -swipe) navigator.next() else if (dx > swipe) navigator.previous()
                                        }
                                    },
                                ) { _, amount -> dx += amount }
                            }
                            .pointerInput(Unit) {
                                // Long press selects a word; dragging on extends the selection by words. Last in
                                // the chain, so it sees moves first and the page swipe stands aside.
                                var anchor: TextSelection? = null
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { o ->
                                        val p = hits.hit(o) ?: return@detectDragGesturesAfterLongPress
                                        val text = current.content.blocks.getOrNull(p.block)?.text.orEmpty()
                                        val w = wordAt(text, p.char)
                                        val sel = TextSelection(TextPos(p.block, w.first), TextPos(p.block, w.last + 1))
                                        anchor = sel
                                        selection = sel
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val a = anchor ?: return@detectDragGesturesAfterLongPress
                                        val p = hits.hit(change.position) ?: return@detectDragGesturesAfterLongPress
                                        val text = current.content.blocks.getOrNull(p.block)?.text.orEmpty()
                                        val w = wordAt(text, p.char)
                                        selection = if (p < a.start) {
                                            TextSelection(TextPos(p.block, w.first), a.end)
                                        } else {
                                            TextSelection(a.start, maxOf(a.end, TextPos(p.block, w.last + 1)))
                                        }
                                    },
                                )
                            },
                    ) { k ->
                        val page = list.getOrNull(k.page)
                        if (page != null && k.chapter == current.index) {
                            PageContent(
                                page, current.content.blocks, typography, colors, highlightFor(listen, bookKey, current.index),
                                selection = selection.takeIf { k == key },
                                onSliceLayout = { i, block, start, l, c -> hits.register(k, i, block, start, l, c) },
                            )
                        }
                    }
                }

                TapZonesOverlay(showZones, settings.tapZones, settings.tapInvert, Modifier.fillMaxSize())
            }

            // The listening window has its own room between the page and the page number row:
            // pages are laid out above it, so it never hides the line being read. With the menu
            // open it is lifted above the menu's bottom bar, by an offset only, so opening the
            // menu never re-paginates.
            AnimatedVisibility(
                ttsWindow,
                // Its own bounds, not the content's: they do not move while the window slides.
                modifier = Modifier.fillMaxWidth().onGloballyPositioned { windowSlotBottom = it.boundsInRoot().bottom },
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut(),
            ) {
                TtsWindow(
                    st = listen,
                    listeningHere = listeningHere,
                    following = ui.following,
                    followSpeech = settings.followSpeech,
                    onTogglePause = vm::togglePause,
                    onPrevious = vm::previousParagraph,
                    onNext = vm::nextParagraph,
                    onFollow = vm::followSpeech,
                    onStop = vm::stopListening,
                    onListenHere = { currentPage?.let(vm::listenFrom) },
                    onToggleFollowSpeech = { vm.updateSettings { s -> s.copy(followSpeech = !s.followSpeech) } },
                    onClose = { ttsWindow = false },
                    sleepTimer = sleepTimer,
                    onSleepTimer = session::setSleepTimer,
                    onOpenSpeechSettings = { showSpeechSettings = true },
                    rate = speech.rate,
                    onRate = { r -> session.speechSettings.update { it.copy(rate = r) } },
                    modifier = Modifier.offset {
                        val lift = menuBarTop?.let { top -> windowSlotBottom - top } ?: 0f
                        IntOffset(0, -lift.coerceAtLeast(0f).roundToInt())
                    },
                )
            }

            if (bottom.any { it.isNotEmpty() }) {
                ReaderStatusRow(bottom[0], bottom[1], bottom[2], infoValues, colors = colors, marginStart = marginLeft, marginEnd = marginRight)
            } else {
                Spacer(Modifier.height(12.dp))
            }
        }

        LaunchedEffect(menu) { if (!menu) showToc = false }
        // Bookmarks whose position is on the page shown.
        val pageBookmarks = currentPage?.let { page ->
            val chapterIndex = current?.index
            bookmarks.filter { b -> b.chapterIndex == chapterIndex && page.contains(b.blockIndex, b.charOffset) }
        }.orEmpty()
        MenuOverlay(
            visible = menu,
            ui = ui,
            bookmarked = pageBookmarks.isNotEmpty(),
            onBookmark = { bookmarkDialog = true },
            onBack = onBack,
            onShowToc = { showToc = true },
            onSearch = { showSearch = true },
            onOpenChapter = vm::openChapter,
            onShowTts = { ttsWindow = true },
            onOpenSettings = { settingsTab = it },
            onBottomBarTop = { menuBarTop = it },
        )

        // Actions for long-pressed text.
        AnimatedVisibility(
            selection != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp),
        ) {
            val sel = selection
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(24.dp),
                shadowElevation = 6.dp,
            ) {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selectionBookmark = sel }) {
                        Icon(ReaderIcons.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Bookmark")
                    }
                    TextButton(onClick = {
                        sel?.let { s ->
                            val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                            clip?.setPrimaryClip(android.content.ClipData.newPlainText("Sylph", vm.selectedText(s)))
                        }
                        selection = null
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        sel?.let { vm.listenAt(it.start.block, it.start.char) }
                        selection = null
                    }) {
                        Icon(SylphIcons.Listen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Listen")
                    }
                    IconButton(onClick = { selection = null }) { Icon(SylphIcons.Close, contentDescription = "Clear selection") }
                }
            }
        }

        ui.error?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            ) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(message, color = MaterialTheme.colorScheme.onErrorContainer)
                    Row {
                        if (vm.canRetry) TextButton(onClick = vm::retry) { Text("Try again") }
                        // Opened on a chapter that can't be read: nothing to go back to, so on.
                        if (vm.brokenChapterWithNext != null) {
                            TextButton(onClick = vm::skipBrokenChapter) { Text("Next chapter") }
                        }
                        TextButton(onClick = vm::errorShown) { Text("OK") }
                    }
                }
            }
        }
    }

    if (showToc) {
        val progress by vm.chapterProgress.collectAsStateWithLifecycle()
        ContentsSheet(
            ui = ui,
            progress = progress,
            bookmarks = bookmarks,
            onDismiss = { showToc = false },
            onOpen = {
                showToc = false
                menu = false
                vm.openChapter(it)
            },
            onOpenBookmark = { b ->
                showToc = false
                menu = false
                vm.openAt(b.chapterIndex, b.blockIndex, b.charOffset)
            },
            onDeleteBookmark = { vm.deleteBookmark(it.id) },
        )
    }
    if (showSearch) {
        val search by vm.search.collectAsStateWithLifecycle()
        SearchSheet(
            search = search,
            downloadedOnly = vm.isOnline,
            onQuery = vm::search,
            onOpen = { hit ->
                showSearch = false
                menu = false
                vm.openAt(hit.chapterIndex, hit.blockIndex, hit.charOffset)
            },
            onListen = { hit ->
                showSearch = false
                menu = false
                vm.listenFromHit(hit)
            },
            onDismiss = { showSearch = false },
        )
    }
    if (bookmarkDialog) {
        val page = currentPage
        val existing = currentPage?.let { p ->
            bookmarks.firstOrNull { b -> b.chapterIndex == current?.index && p.contains(b.blockIndex, b.charOffset) }
        }
        if (page == null) {
            bookmarkDialog = false
        } else {
            BookmarkDialog(
                snippet = existing?.snippet ?: vm.pageSnippet(page),
                note = existing?.note.orEmpty(),
                existing = existing != null,
                onDismiss = { bookmarkDialog = false },
                onSave = { note ->
                    if (existing != null) vm.setBookmarkNote(existing.id, note) else vm.addBookmark(page, note)
                    bookmarkDialog = false
                    if (existing == null) Toast.makeText(context, "Bookmark added", Toast.LENGTH_SHORT).show()
                },
                onDelete = {
                    existing?.let { vm.deleteBookmark(it.id) }
                    bookmarkDialog = false
                },
            )
        }
    }
    selectionBookmark?.let { sel ->
        val text = remember(sel) { vm.selectedText(sel) }
        BookmarkDialog(
            snippet = if (text.length > 300) text.take(300).trim() + "…" else text,
            note = "",
            existing = false,
            onDismiss = { selectionBookmark = null },
            onSave = { note ->
                vm.addBookmarkAt(sel.start.block, sel.start.char, if (text.length > 300) text.take(300).trim() + "…" else text, note)
                selectionBookmark = null
                selection = null
                Toast.makeText(context, "Bookmark added", Toast.LENGTH_SHORT).show()
            },
            onDelete = { selectionBookmark = null },
        )
    }
    if (showSpeechSettings) {
        SpeechSettingsSheet(session.speechSettings, onDismiss = { showSpeechSettings = false })
    }
    settingsTab?.let { tab ->
        ReaderSettingsSheet(settings, onChange = vm::updateSettings, onDismiss = { settingsTab = null }, initialTab = tab)
    }
}

/** Ranges to highlight in the chapter on screen, or null when it is not being spoken. */
internal data class SpeechHighlight(val block: Int, val sentence: IntRange?, val word: IntRange?)

private fun highlightFor(st: ListenState, bookKey: String, chapter: Int): SpeechHighlight? {
    if (st.entry?.key != bookKey || st.installmentIndex != chapter) return null
    if (st.status == PlaybackStatus.STOPPED || st.status == PlaybackStatus.COMPLETED) return null
    val pos = st.position ?: return null
    return SpeechHighlight(
        block = pos.blockIndex,
        sentence = if (st.chunkStart >= 0 && st.chunkEnd > st.chunkStart) st.chunkStart until st.chunkEnd else null,
        word = if (st.wordStart >= 0 && st.wordEnd > st.wordStart) st.wordStart until st.wordEnd else null,
    )
}

@Composable
private fun PageContent(
    page: ReaderPage,
    blocks: List<TextBlock>,
    typography: ReaderTypography,
    colors: ReaderColors,
    highlight: SpeechHighlight?,
    selection: TextSelection? = null,
    onSliceLayout: ((index: Int, block: Int, start: Int, TextLayoutResult, LayoutCoordinates) -> Unit)? = null,
) {
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize()) {
        var previous: TextBlock.Kind? = null
        for ((sliceIndex, slice) in page.slices.withIndex()) {
            val block = blocks.getOrNull(slice.blockIndex) ?: continue
            val gap = typography.gapPx(previous, block.kind)
            if (gap > 0) Spacer(Modifier.height(with(density) { gap.toDp() }))
            previous = block.kind
            if (block.kind == TextBlock.Kind.SEPARATOR) {
                Box(Modifier.fillMaxWidth().height(with(density) { typography.separatorPx.toDp() }), Alignment.Center) {
                    Text("⁂", color = colors.secondary)
                }
                continue
            }
            val end = slice.end.coerceAtMost(block.text.length)
            val start = slice.start.coerceAtMost(end)
            val local = highlight?.takeIf { it.block == slice.blockIndex }
            val style = typography.style(block.kind, continuation = start > 0)
            HighlightedText(
                // A paragraph cut by the page break is drawn whole and clipped (see PageSlice.lines).
                text = if (slice.lines > 0) block.text.substring(start) else block.text.substring(start, end),
                maxLines = if (slice.lines > 0) slice.lines else Int.MAX_VALUE,
                style = style,
                justify = typography.justify && style.textAlign == TextAlign.Start,
                sentence = local?.sentence?.shift(-start, end - start),
                word = local?.word?.shift(-start, end - start),
                sentenceColor = colors.accent.copy(alpha = 0.14f),
                wordColor = colors.accent.copy(alpha = 0.38f),
                fontSizePx = typography.fontSizePx,
                selected = selection?.rangeIn(slice.blockIndex, block.text.length)?.shift(-start, end - start),
                selectionColor = colors.accent.copy(alpha = 0.28f),
                onLayout = onSliceLayout?.let { cb -> { l, c -> cb(sliceIndex, slice.blockIndex, start, l, c) } },
            )
        }
    }
}

/** [this] moved by [by] and clipped to 0 until [length], or null if nothing is left. */
private fun IntRange.shift(by: Int, length: Int): IntRange? {
    val s = (first + by).coerceAtLeast(0)
    val e = (last + 1 + by).coerceAtMost(length)
    return if (e > s) s until e else null
}

/**
 * Listening window, in its own room under the page so it never covers the text being read.
 * Closing it only hides it (the page gets the room back); playback goes on.
 */
@Composable
private fun TtsWindow(
    st: ListenState,
    listeningHere: Boolean,
    following: Boolean,
    followSpeech: Boolean,
    onTogglePause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFollow: () -> Unit,
    onStop: () -> Unit,
    onListenHere: () -> Unit,
    onToggleFollowSpeech: () -> Unit,
    onClose: () -> Unit,
    sleepTimer: SleepTimerState?,
    onSleepTimer: (Int) -> Unit,
    onOpenSpeechSettings: () -> Unit,
    rate: Float,
    onRate: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    SylphIcons.Listen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp).size(18.dp),
                )
                Text(
                    when {
                        !listeningHere -> "Text to speech"
                        st.status == PlaybackStatus.BUFFERING -> "Preparing…"
                        !following -> "Listening · not following"
                        else -> "Listening"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SleepTimerButton(sleepTimer, onSleepTimer)
                IconButton(onClick = onOpenSpeechSettings) { Icon(SylphIcons.Settings, contentDescription = "TTS settings") }
                IconToggleButton(checked = followSpeech, onCheckedChange = { onToggleFollowSpeech() }) {
                    Icon(
                        ReaderIcons.PageFollow,
                        contentDescription = "Turn pages with the voice",
                        tint = if (followSpeech) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose) { Icon(SylphIcons.Close, contentDescription = "Hide listening window") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (listeningHere) {
                    IconButton(onClick = onPrevious) { Icon(SylphIcons.SkipPrevious, contentDescription = "Previous sentence") }
                    val playing = st.status == PlaybackStatus.PLAYING || st.status == PlaybackStatus.BUFFERING
                    FilledIconButton(onClick = onTogglePause) {
                        Icon(if (playing) SylphIcons.Pause else SylphIcons.Play, contentDescription = if (playing) "Pause" else "Play")
                    }
                    IconButton(onClick = onNext) { Icon(SylphIcons.SkipNext, contentDescription = "Next sentence") }
                    SpeedButton(rate, onRate)
                    Spacer(Modifier.weight(1f))
                    if (!following) {
                        AssistChip(
                            onClick = onFollow,
                            label = { Text("Follow") },
                            leadingIcon = { Icon(SylphIcons.Follow, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                    IconButton(onClick = onStop) { Icon(SylphIcons.Stop, contentDescription = "Stop listening") }
                } else {
                    FilledTonalButton(onClick = onListenHere, modifier = Modifier.padding(4.dp)) {
                        Icon(SylphIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Listen from this page")
                    }
                }
            }
        }
    }
}

/**
 * Reader menu: a top bar (back, book and chapter, contents) and a Tachiyomi-style bottom
 * row of icons. [onBottomBarTop] follows where the bottom bar starts (root pixels; null once
 * it is gone), so the listening window can stay above it.
 */
@Composable
private fun MenuOverlay(
    visible: Boolean,
    ui: ReaderUi,
    bookmarked: Boolean,
    onBookmark: () -> Unit,
    onBack: () -> Unit,
    onShowToc: () -> Unit,
    onSearch: () -> Unit,
    onOpenChapter: (Int) -> Unit,
    onShowTts: () -> Unit,
    onOpenSettings: (tab: Int) -> Unit,
    onBottomBarTop: (Float?) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") }
                    Column(Modifier.weight(1f)) {
                        Text(ui.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            ui.chapter?.installment?.title.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onSearch) { Icon(SylphIcons.Search, contentDescription = "Search in book") }
                    IconButton(onClick = onBookmark) {
                        Icon(
                            if (bookmarked) ReaderIcons.Bookmark else ReaderIcons.BookmarkBorder,
                            contentDescription = if (bookmarked) "Edit bookmark" else "Bookmark this page",
                            tint = if (bookmarked) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                    IconButton(onClick = onShowToc) { Icon(SylphIcons.Contents, contentDescription = "Contents") }
                }
            }
        }

        AnimatedVisibility(
            visible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            DisposableEffect(Unit) { onDispose { onBottomBarTop(null) } }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shadowElevation = 3.dp,
                // Followed while it slides, so the listening window moves with it.
                modifier = Modifier.onGloballyPositioned { onBottomBarTop(it.boundsInRoot().top) },
            ) {
                val count = ui.chapters.size
                val index = ui.chapter?.index ?: 0
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MenuIcon(ReaderIcons.PreviousChapter, "Previous", enabled = index > 0) { onOpenChapter(index - 1) }
                    MenuIcon(SylphIcons.Listen, "TTS", onClick = onShowTts)
                    MenuIcon(ReaderIcons.Text, "Text") { onOpenSettings(0) }
                    MenuIcon(ReaderIcons.Display, "Display") { onOpenSettings(1) }
                    MenuIcon(ReaderIcons.Navigation, "Navigation") { onOpenSettings(2) }
                    MenuIcon(ReaderIcons.NextChapter, "Next", enabled = index + 1 < count) { onOpenChapter(index + 1) }
                }
            }
        }
    }
}

@Composable
private fun MenuIcon(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContentsSheet(
    ui: ReaderUi,
    progress: Map<Int, ChapterProgress>,
    bookmarks: List<Bookmark>,
    onDismiss: () -> Unit,
    onOpen: (Int) -> Unit,
    onOpenBookmark: (Bookmark) -> Unit,
    onDeleteBookmark: (Bookmark) -> Unit,
) {
    val current = ui.chapter?.index ?: 0
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
    var tab by remember { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Chapters") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Bookmarks (${bookmarks.size})") })
        }
        if (tab == 1) {
            BookmarkList(ui, bookmarks, onOpenBookmark, onDeleteBookmark)
            return@ModalBottomSheet
        }
        LazyColumn(state = state) {
            itemsIndexed(ui.chapters, key = { _, it -> it.key }) { index, chapter ->
                val cp = progress[index]
                val read = cp?.read == true
                ListItem(
                    leadingContent = { Text("${index + 1}", modifier = Modifier.width(32.dp)) },
                    headlineContent = { Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = when {
                        read -> { { Icon(SylphIcons.Check, contentDescription = "Read", modifier = Modifier.size(18.dp)) } }
                        cp != null && cp.furthest > 0f -> { { Text("${(cp.furthest * 100).roundToInt()}%") } }
                        else -> null
                    },
                    colors = if (index == current) {
                        ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    } else {
                        ListItemDefaults.colors()
                    },
                    modifier = Modifier
                        .alpha(if (read && index != current) 0.45f else 1f)
                        .clickable { onOpen(index) },
                )
            }
        }
    }
}

/** Hides the system bars (swipe to peek) when [hideBars]; keeps the screen on if asked. */
@Composable
private fun ImmersiveWhileReading(hideBars: Boolean, keepScreenOn: Boolean, useCutout: Boolean) {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity()
    // Fullscreen draws into the camera cutout band; restore the window's mode on leaving.
    DisposableEffect(activity, useCutout) {
        val window = activity?.window
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onDispose { }
        } else {
            val previous = window.attributes.layoutInDisplayCutoutMode
            if (useCutout) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            onDispose {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = previous }
            }
        }
    }
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(view, activity) {
        onDispose {
            activity?.let {
                WindowCompat.getInsetsController(it.window, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    LaunchedEffect(hideBars, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideBars) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The top camera-cutout band: its height and the cutouts inside it. */
private data class CutoutBand(val height: Dp, val cutouts: List<CutoutSpan>)

@Composable
private fun rememberCutoutBand(): CutoutBand {
    val density = LocalDensity.current
    val view = LocalView.current
    // Reading the insets subscribes to changes (rotation, window resize).
    val top = WindowInsets.displayCutout.getTop(density)
    val left = WindowInsets.displayCutout.getLeft(density, LocalLayoutDirection.current)
    return remember(top, left, density, view) {
        val rects = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.rootWindowInsets?.displayCutout?.boundingRects.orEmpty()
        } else {
            emptyList()
        }
        with(density) {
            CutoutBand(
                height = top.toDp(),
                // Top cutouts only, in the column's coordinates (it is inset by the left cutout).
                cutouts = rects.filter { top > 0 && it.top <= 0 && it.bottom <= top + 1 }
                    .map { CutoutSpan((it.left - left).toDp(), (it.right - left).toDp()) },
            )
        }
    }
}

/** Whether a position ([block], [char]) falls on this page. */
internal fun ReaderPage.contains(block: Int, char: Int): Boolean {
    val first = slices.first()
    val last = slices.last()
    val afterStart = block > first.blockIndex || (block == first.blockIndex && char >= first.start)
    val beforeEnd = block < last.blockIndex || (block == last.blockIndex && (char < last.end || last.end <= last.start))
    return afterStart && beforeEnd
}

@Composable
private fun BookmarkList(
    ui: ReaderUi,
    bookmarks: List<Bookmark>,
    onOpen: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
) {
    if (bookmarks.isEmpty()) {
        Text(
            "No bookmarks yet. Open the menu and tap the bookmark icon to save a page, with a note if you like.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(24.dp),
        )
        return
    }
    LazyColumn {
        items(bookmarks, key = { it.id }) { b ->
            ListItem(
                overlineContent = {
                    Text(
                        "Ch ${b.chapterIndex + 1} · ${ui.chapters.getOrNull(b.chapterIndex)?.title.orEmpty()}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                headlineContent = { Text(b.note.ifBlank { b.snippet }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = if (b.note.isNotBlank()) {
                    { Text(b.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                } else {
                    null
                },
                leadingContent = { Icon(ReaderIcons.Bookmark, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailingContent = {
                    IconButton(onClick = { onDelete(b) }) { Icon(SylphIcons.Delete, contentDescription = "Delete bookmark") }
                },
                modifier = Modifier.clickable { onOpen(b) },
            )
        }
    }
}

@Composable
private fun BookmarkDialog(
    snippet: String,
    note: String,
    existing: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var text by remember { mutableStateOf(note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing) "Bookmark" else "Add bookmark") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "“$snippet”",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(500) },
                    label = { Text("Note (optional)") },
                    minLines = 2,
                    maxLines = 5,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (existing) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Sleep timer icon with the time left; opens the choices (kept for next time). */
@Composable
private fun SleepTimerButton(timer: SleepTimerState?, onChoose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(20.dp)).clickable { open = true }.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                ReaderIcons.Timer,
                contentDescription = "Sleep timer",
                tint = if (timer != null) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
            if (timer != null) {
                val ms = timer.remainingMs
                Text(
                    if (ms == null) "Chapter" else SleepTimer.clock(ms),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (timer.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                "Sleep timer",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (timer?.night == true) {
                Text(
                    "Night timer: ${SleepTimer.label(timer.seconds)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
            val current = timer?.setting ?: SleepTimer.OFF
            val choices = listOf(SleepTimer.OFF) + SleepTimer.Presets + SleepTimer.END_OF_CHAPTER
            choices.forEach { seconds ->
                DropdownMenuItem(
                    text = { Text(SleepTimer.label(seconds)) },
                    leadingIcon = { RadioButton(selected = seconds == current, onClick = null) },
                    onClick = {
                        open = false
                        onChoose(seconds)
                    },
                )
            }
            val isCustom = current !in choices
            DropdownMenuItem(
                text = { Text(if (isCustom) "Custom: ${SleepTimer.label(current)}" else "Custom…") },
                leadingIcon = { RadioButton(selected = isCustom, onClick = null) },
                onClick = {
                    open = false
                    custom = true
                },
            )
        }
    }
    if (custom) {
        DurationDialog(initialSeconds = timer?.setting ?: 0, onDismiss = { custom = false }, confirmLabel = "Start") {
            custom = false
            onChoose(it)
        }
    }
}

/** Speech rate, chosen from the listening window. */
@Composable
private fun SpeedButton(rate: Float, onRate: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(rateLabel(rate), style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                "Speed",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SpeedSteps.forEach { r ->
                DropdownMenuItem(
                    text = { Text(rateLabel(r)) },
                    leadingIcon = { RadioButton(selected = abs(r - rate) < 0.01f, onClick = null) },
                    onClick = {
                        open = false
                        onRate(r)
                    },
                )
            }
        }
    }
}

private val SpeedSteps = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/** "1×", "1.25×". */
private fun rateLabel(rate: Float): String = String.format(Locale.ROOT, "%.2f", rate).trimEnd('0').trimEnd('.') + "×"

/** TTS settings as a bottom sheet in the reader. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeechSettingsSheet(store: SpeechSettingsStore, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            "Text-to-speech",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        SpeechSettingsScreen(store, Modifier.navigationBarsPadding())
    }
}
