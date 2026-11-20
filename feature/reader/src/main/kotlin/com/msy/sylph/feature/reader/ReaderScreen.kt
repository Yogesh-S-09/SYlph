package com.msy.sylph.feature.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.ChapterProgress
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.TextBlock
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class PageKey(val chapter: Int, val page: Int) : Comparable<PageKey> {
    override fun compareTo(other: PageKey) = compareValuesBy(this, other, { it.chapter }, { it.page })
}

/**
 * Pages of one chapter for one layout. Pagination runs asynchronously, so for a frame or
 * two after a chapter or font change the last result belongs to the previous chapter or
 * layout; it is only used when it matches what is on screen.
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
) {
    val vm: ReaderViewModel = viewModel(key = "$bookKey#$chapter") {
        ReaderViewModel(repo, session, settingsStore, bookKey, chapter)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val listen by vm.listen.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val latestSettings by rememberUpdatedState(settings)
    val colors = settings.theme.colors()
    val context = LocalContext.current

    var menu by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    BackHandler(enabled = menu) { menu = false }
    ImmersiveWhileReading(hideBars = settings.fullscreen && !menu, keepScreenOn = settings.keepScreenOn)

    val listeningHere = listen.entry?.key == bookKey && listen.isActive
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
        // Fullscreen: the reader draws its own status line where the system bar was.
        // Insets ignore bar visibility, so showing the menu never re-paginates.
        val insets = if (settings.fullscreen) {
            WindowInsets.displayCutout
        } else {
            WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
            ReaderStatusRow(
                title = current?.installment?.title.orEmpty(),
                showClockAndBattery = settings.fullscreen && settings.showClockAndBattery,
                colors = colors,
            )

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val density = LocalDensity.current
                val fontResolver = LocalFontFamilyResolver.current
                val direction = LocalLayoutDirection.current
                // Keyed on text settings only: toggling tap zones or fullscreen must not re-paginate.
                val typography = remember(
                    settings.fontSize, settings.lineSpacing, settings.serif, settings.justify, density, colors.text,
                ) { ReaderTypography(settings, density, colors.text) }

                val paginated by produceState<Paginated?>(null, current, typography, width, height) {
                    val ch = current ?: return@produceState
                    value = withContext(Dispatchers.Default) {
                        val measurer = TextMeasurer(fontResolver, density, direction, cacheSize = 0)
                        Paginated(ch.index, typography, width, height, paginate(ch.content.blocks, measurer, typography, width, height))
                    }
                }

                val list = paginated?.takeIf {
                    it.chapter == current?.index && it.typography === typography && it.width == width && it.height == height
                }?.pages
                val pos = ui.position
                if (current == null || list == null || pos == null || pos.chapter != current.index) {
                    if (ui.error == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.accent)
                } else {
                    val pageIndex = if (pos.atEnd) list.lastIndex else pageIndexFor(list, pos.block, pos.char)
                    val key = PageKey(current.index, pageIndex)
                    LaunchedEffect(key, list) {
                        pageInfo = pageIndex to list.size
                        currentPage = list[pageIndex]
                        vm.onPageShown(list[pageIndex], pageIndex, list.size)
                    }
                    SideEffect {
                        navigator.next = {
                            if (pageIndex < list.lastIndex) {
                                vm.turnTo(list[pageIndex + 1], pageIndex + 1, list.size)
                            } else if (!vm.nextChapter()) {
                                atBoundary("This is the last chapter")
                            }
                        }
                        navigator.previous = {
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
                            if (!latestSettings.animatePageTurns) {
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
                            .pointerInput(Unit) {
                                detectTapGestures { o ->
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
                                        if (dx < -swipe) navigator.next() else if (dx > swipe) navigator.previous()
                                    },
                                ) { _, amount -> dx += amount }
                            },
                    ) { k ->
                        val page = list.getOrNull(k.page)
                        if (page != null && k.chapter == current.index) {
                            PageContent(page, current.content.blocks, typography, colors, highlightFor(listen, bookKey, current.index))
                        }
                    }
                }

                TapZonesOverlay(showZones, settings.tapZones, settings.tapInvert, Modifier.fillMaxSize())
            }

            if (settings.showPageNumber) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val (p, count) = pageInfo ?: (0 to 1)
                    Text("${p + 1} / $count", style = MaterialTheme.typography.labelSmall, color = colors.secondary)
                    Spacer(Modifier.weight(1f))
                    val chapters = ui.chapters.size.coerceAtLeast(1)
                    val chapterIndex = current?.index ?: 0
                    val percent = (((chapterIndex + (p + 1f) / count) / chapters) * 100).roundToInt().coerceIn(0, 100)
                    Text(
                        "Ch ${chapterIndex + 1}/$chapters · $percent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.secondary,
                    )
                }
            } else {
                Spacer(Modifier.height(12.dp))
            }

            if (listeningHere) {
                ListeningBar(
                    listen,
                    following = ui.following,
                    colors = colors,
                    onTogglePause = vm::togglePause,
                    onPrevious = vm::previousParagraph,
                    onNext = vm::nextParagraph,
                    onFollow = vm::followSpeech,
                    onStop = vm::stopListening,
                )
            }
        }

        LaunchedEffect(menu) { if (!menu) showToc = false }
        MenuOverlay(
            visible = menu,
            ui = ui,
            listening = listeningHere,
            onBack = onBack,
            onShowToc = { showToc = true },
            onOpenChapter = vm::openChapter,
            onListenHere = {
                currentPage?.let(vm::listenFrom)
                menu = false
            },
            onOpenSettings = { showSettings = true },
        )

        ui.error?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            ) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(message, color = MaterialTheme.colorScheme.onErrorContainer)
                    TextButton(onClick = vm::errorShown) { Text("OK") }
                }
            }
        }
    }

    if (showToc) {
        val progress by vm.chapterProgress.collectAsStateWithLifecycle()
        ContentsSheet(
            ui = ui,
            progress = progress,
            onDismiss = { showToc = false },
            onOpen = {
                showToc = false
                menu = false
                vm.openChapter(it)
            },
        )
    }
    if (showSettings) {
        ReaderSettingsSheet(settings, onChange = vm::updateSettings, onDismiss = { showSettings = false })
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
) {
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize()) {
        var previous: TextBlock.Kind? = null
        for (slice in page.slices) {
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
            HighlightedText(
                // A paragraph cut by the page break is drawn whole and clipped (see PageSlice.lines).
                text = if (slice.lines > 0) block.text.substring(start) else block.text.substring(start, end),
                maxLines = if (slice.lines > 0) slice.lines else Int.MAX_VALUE,
                style = typography.style(block.kind, continuation = start > 0),
                sentence = local?.sentence?.shift(-start, end - start),
                word = local?.word?.shift(-start, end - start),
                sentenceColor = colors.accent.copy(alpha = 0.14f),
                wordColor = colors.accent.copy(alpha = 0.38f),
                fontSizePx = typography.fontSizePx,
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

@Composable
private fun ListeningBar(
    st: ListenState,
    following: Boolean,
    colors: ReaderColors,
    onTogglePause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFollow: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrevious) { Icon(SylphIcons.SkipPrevious, contentDescription = "Previous sentence") }
            val playing = st.status == PlaybackStatus.PLAYING || st.status == PlaybackStatus.BUFFERING
            FilledIconButton(onClick = onTogglePause) {
                Icon(if (playing) SylphIcons.Pause else SylphIcons.Play, contentDescription = if (playing) "Pause" else "Play")
            }
            IconButton(onClick = onNext) { Icon(SylphIcons.SkipNext, contentDescription = "Next sentence") }
            Spacer(Modifier.weight(1f))
            if (!following) {
                AssistChip(
                    onClick = onFollow,
                    label = { Text("Follow") },
                    leadingIcon = { Icon(SylphIcons.Follow, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
            } else {
                Text(
                    if (st.status == PlaybackStatus.BUFFERING) "Preparing…" else "Listening",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accent,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            IconButton(onClick = onStop) { Icon(SylphIcons.Stop, contentDescription = "Stop listening") }
        }
    }
}

@Composable
private fun MenuOverlay(
    visible: Boolean,
    ui: ReaderUi,
    listening: Boolean,
    onBack: () -> Unit,
    onShowToc: () -> Unit,
    onOpenChapter: (Int) -> Unit,
    onListenHere: () -> Unit,
    onOpenSettings: () -> Unit,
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
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChapterSeek(ui, onOpenChapter)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = false,
                            onClick = onListenHere,
                            label = { Text(if (listening) "Listen from this page" else "Listen from here") },
                            leadingIcon = { Icon(SylphIcons.Listen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                        FilterChip(
                            selected = false,
                            onClick = onOpenSettings,
                            label = { Text("Settings") },
                            leadingIcon = { Icon(SylphIcons.Settings, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterSeek(ui: ReaderUi, onOpenChapter: (Int) -> Unit) {
    val count = ui.chapters.size
    val currentIndex = ui.chapter?.index ?: 0
    var dragging by remember { mutableStateOf(false) }
    var value by remember(currentIndex) { mutableFloatStateOf(currentIndex.toFloat()) }
    val shown = value.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

    Text(
        "Chapter ${shown + 1} of $count · ${ui.chapters.getOrNull(shown)?.title.orEmpty()}",
        style = MaterialTheme.typography.labelLarge,
        color = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { if (currentIndex > 0) onOpenChapter(currentIndex - 1) }, enabled = currentIndex > 0) {
            Icon(SylphIcons.SkipPrevious, contentDescription = "Previous chapter")
        }
        Slider(
            value = value,
            onValueChange = {
                dragging = true
                value = it
            },
            onValueChangeFinished = {
                dragging = false
                if (shown != currentIndex) onOpenChapter(shown)
            },
            valueRange = 0f..(count - 1).coerceAtLeast(1).toFloat(),
            enabled = count > 1,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { if (currentIndex + 1 < count) onOpenChapter(currentIndex + 1) }, enabled = currentIndex + 1 < count) {
            Icon(SylphIcons.SkipNext, contentDescription = "Next chapter")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContentsSheet(
    ui: ReaderUi,
    progress: Map<Int, ChapterProgress>,
    onDismiss: () -> Unit,
    onOpen: (Int) -> Unit,
) {
    val current = ui.chapter?.index ?: 0
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Contents", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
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
                        .pointerInput(index) { detectTapGestures { onOpen(index) } },
                )
            }
        }
    }
}

/** Hides the system bars (swipe to peek) when [hideBars]; keeps the screen on if asked. */
@Composable
private fun ImmersiveWhileReading(hideBars: Boolean, keepScreenOn: Boolean) {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity()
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
