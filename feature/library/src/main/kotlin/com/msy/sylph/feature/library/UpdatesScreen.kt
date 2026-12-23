@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.msy.sylph.feature.library

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.LibraryUpdater
import com.msy.sylph.core.data.UpdateItem
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class UpdatesViewModel(private val repo: LibraryRepository, private val updater: LibraryUpdater) : ViewModel() {
    val updates: StateFlow<List<UpdateItem>?> = repo.updates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val lastChecked: StateFlow<Long?> = repo.lastChecked.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Chapters on the device, by book (asked for the books listed). */
    private val _downloaded = MutableStateFlow<Map<String, Set<Int>>>(emptyMap())
    val downloaded: StateFlow<Map<String, Set<Int>>> = _downloaded.asStateFlow()

    /** Books downloading now (their next chapters). */
    val downloading = repo.downloads

    val checking: StateFlow<Pair<Int, Int>?> = updater.progress.map { p -> p?.let { it.done to it.total } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Chapters with a bookmark ("key#index"), for the swipe's label. */
    private val _bookmarked = MutableStateFlow<Set<String>>(emptySet())
    val bookmarked: StateFlow<Set<String>> = _bookmarked.asStateFlow()

    init {
        // What is downloaded follows the list, and each finished download.
        viewModelScope.launch {
            combine(updates, repo.downloads.map { m -> m.mapValues { it.value.done } }.distinctUntilChanged()) { list, _ ->
                list.orEmpty().map { it.bookKey }.toSet()
            }.collect { keys -> _downloaded.value = keys.associateWith { repo.downloadedChapters(it) } }
        }
        viewModelScope.launch {
            updates.collect { list ->
                _bookmarked.value = list.orEmpty().filter { repo.isChapterBookmarked(it.bookKey, it.chapterIndex) }
                    .mapTo(HashSet()) { "${it.bookKey}#${it.chapterIndex}" }
            }
        }
    }

    /** A swipe's bookmark: one at the chapter's start, or its bookmarks removed. */
    fun toggleBookmark(item: UpdateItem) {
        viewModelScope.launch {
            val on = repo.toggleChapterBookmark(item.bookKey, item.chapterIndex, item.chapterTitle)
            val id = "${item.bookKey}#${item.chapterIndex}"
            _bookmarked.value = if (on) _bookmarked.value + id else _bookmarked.value - id
        }
    }

    init {
        viewModelScope.launch {
            updater.results.collect { result ->
            val found = result.updated.sumOf { it.second }
            _message.value = when {
                result.checked == 0 -> "Nothing in the library to check: add series from Browse"
                found == 0 && result.failed.isEmpty() -> "No new chapters"
                found == 0 -> "No new chapters. Couldn't check ${result.failed.size}: ${result.failed.first().second}"
                else -> "$found new chapter${if (found == 1) "" else "s"} in ${result.updated.size} series"
            }
            }
        }
    }

    /** Checks this library's online books for new chapters. */
    fun refresh(shelf: Shelf) = updater.start(shelf)

    fun download(items: Collection<UpdateItem>) {
        items.groupBy { it.bookKey }.forEach { (key, list) -> repo.downloadChapters(key, list.map { it.chapterIndex }) }
    }

    fun setRead(items: Collection<UpdateItem>, read: Boolean) {
        viewModelScope.launch {
            items.groupBy { it.bookKey }.forEach { (key, list) -> repo.setChaptersRead(key, list.map { it.chapterIndex }, read) }
        }
    }

    fun remove(items: Collection<UpdateItem>) {
        viewModelScope.launch { items.forEach { repo.removeUpdate(it.bookKey, it.chapterIndex) } }
    }

    fun messageShown() {
        _message.value = null
    }
}

/**
 * New chapters found by checks, as TachiyomiSY lists them: by day, unread ones marked, each
 * with a download button. Tap to read; long-press to select.
 */
@Composable
fun UpdatesScreen(
    repo: LibraryRepository,
    updater: LibraryUpdater,
    shelf: Shelf,
    onOpen: (bookKey: String, chapterIndex: Int) -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
    /** What swiping a chapter right and left does (More › Settings › Chapter swipe). */
    swipeRight: ChapterSwipeAction = ChapterSwipeAction.BOOKMARK,
    swipeLeft: ChapterSwipeAction = ChapterSwipeAction.READ,
) {
    val vm: UpdatesViewModel = viewModel { UpdatesViewModel(repo, updater) }
    val bookmarked by vm.bookmarked.collectAsStateWithLifecycle()
    // Series with several new chapters the same day show the newest; the others fold under it.
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    val all by vm.updates.collectAsStateWithLifecycle()
    val lastChecked by vm.lastChecked.collectAsStateWithLifecycle()
    val downloaded by vm.downloaded.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var selection by rememberSaveable { mutableStateOf(setOf<String>()) }
    val items = all?.filter { Shelf.of(it.kind) == shelf }
    val selected = items.orEmpty().filter { id(it) in selection }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selection.isEmpty()) {
                TopAppBar(
                    title = { Text("Updates") },
                    windowInsets = WindowInsets(0),
                    actions = {
                        val progress = checking
                        if (progress != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                                if (progress.second > 0) Text("${progress.first}/${progress.second}", style = MaterialTheme.typography.labelMedium)
                                CircularProgressIndicator(Modifier.padding(start = 8.dp).size(22.dp), strokeWidth = 2.dp)
                            }
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("${selection.size} selected") },
                    windowInsets = WindowInsets(0),
                    navigationIcon = { IconButton(onClick = { selection = emptySet() }) { Icon(SylphIcons.Close, contentDescription = "Cancel selection") } },
                    actions = {
                        IconButton(onClick = {
                            vm.setRead(selected, true)
                            selection = emptySet()
                        }) { Icon(SylphIcons.DoneAll, contentDescription = "Mark read") }
                        IconButton(onClick = {
                            vm.setRead(selected, false)
                            selection = emptySet()
                        }) { Icon(SylphIcons.MarkUnread, contentDescription = "Mark unread") }
                        IconButton(onClick = {
                            vm.download(selected)
                            selection = emptySet()
                        }) { Icon(SylphIcons.Download, contentDescription = "Download") }
                        IconButton(onClick = {
                            vm.remove(selected)
                            selection = emptySet()
                        }) { Icon(SylphIcons.Delete, contentDescription = "Remove from updates") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            }
            // Pull down to check the library for new chapters, as in TachiyomiSY.
            PullToRefreshBox(isRefreshing = checking != null, onRefresh = { vm.refresh(shelf) }, modifier = Modifier.fillMaxSize()) {
            when {
                items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item {
                        Text(
                            lastChecked?.let { "Library last updated: " + relativeTime(it) }
                                ?: "The library hasn't been checked for new chapters yet",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    if (items.isEmpty()) {
                        item {
                            Text(
                                "No new chapters yet. Pull down to check the series in your library.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                            )
                        }
                    }
                    // By day, then by series: TachiyomiSY folds a series' other chapters of the day.
                    val days = items.groupBy { dayLabel(it.foundAt) }
                    for ((day, ofDay) in days) {
                        item(key = "day:$day") {
                            Text(
                                day,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        for ((bookKey, chapters) in ofDay.groupBy { it.bookKey }) {
                            val group = "$day|$bookKey"
                            val open = group in expanded || chapters.any { id(it) in selection }
                            val shown = if (open) chapters else chapters.take(1)
                            shown.forEachIndexed { at, entry ->
                                item(key = id(entry)) {
                                    val item = entry
                                    val isSelected = id(item) in selection
                                    val progress = downloading[item.bookKey]
                                    UpdateRow(
                                        item = item,
                                        selected = isSelected,
                                        downloaded = downloaded[item.bookKey]?.contains(item.chapterIndex) == true,
                                        downloading = progress != null,
                                        onClick = {
                                            if (selection.isNotEmpty()) selection = if (isSelected) selection - id(item) else selection + id(item)
                                            else onOpen(item.bookKey, item.chapterIndex)
                                        },
                                        onLongClick = { selection = if (isSelected) selection - id(item) else selection + id(item) },
                                        onCover = { onOpenBook(item.bookKey) },
                                        onDownload = { vm.download(listOf(item)) },
                                        swipeRight = swipeRight,
                                        swipeLeft = swipeLeft,
                                        bookmarked = id(item) in bookmarked,
                                        onSwipe = { action ->
                                            when (action) {
                                                ChapterSwipeAction.READ -> vm.setRead(listOf(item), !item.read)
                                                ChapterSwipeAction.BOOKMARK -> vm.toggleBookmark(item)
                                                ChapterSwipeAction.DOWNLOAD -> vm.download(listOf(item))
                                                ChapterSwipeAction.DISABLED -> Unit
                                            }
                                        },
                                        selecting = selection.isNotEmpty(),
                                        // The series' newest chapter of the day leads; the others fold under it.
                                        folded = if (at == 0) chapters.size - 1 else 0,
                                        open = open,
                                        onFold = { expanded = if (group in expanded) expanded - group else expanded + group },
                                        child = at > 0,
                                        modifier = Modifier.animateItem(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

private const val READ_ALPHA = 0.38f

private fun id(item: UpdateItem) = "${item.bookKey}#${item.chapterIndex}"

/** "just now" for the last minute, then "5 minutes ago", "2 hours ago"… */
private fun relativeTime(at: Long, now: Long = System.currentTimeMillis()): String =
    if (now - at < DateUtils.MINUTE_IN_MILLIS) "just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
private fun UpdateRow(
    item: UpdateItem,
    selected: Boolean,
    downloaded: Boolean,
    downloading: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCover: () -> Unit,
    onDownload: () -> Unit,
    swipeRight: ChapterSwipeAction = ChapterSwipeAction.DISABLED,
    swipeLeft: ChapterSwipeAction = ChapterSwipeAction.DISABLED,
    bookmarked: Boolean = false,
    onSwipe: (ChapterSwipeAction) -> Unit = {},
    selecting: Boolean = false,
    folded: Int = 0,
    open: Boolean = false,
    onFold: () -> Unit = {},
    child: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        ChapterSwipe(swipeRight, swipeLeft, read = item.read, bookmarked = bookmarked, enabled = !selecting, onAction = onSwipe) {
            UpdateRowContent(item, selected, downloaded, downloading, onClick, onLongClick, onCover, onDownload, folded, open, onFold, child)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UpdateRowContent(
    item: UpdateItem,
    selected: Boolean,
    downloaded: Boolean,
    downloading: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCover: () -> Unit,
    onDownload: () -> Unit,
    folded: Int,
    open: Boolean,
    onFold: () -> Unit,
    child: Boolean,
) {
    // As TachiyomiSY: read chapters fade back.
    val faded = item.read && !selected
    val fade = Modifier.alpha(if (faded) READ_ALPHA else 1f)
    Row(
        Modifier
            .fillMaxWidth()
            // Opaque: a swipe's action shows behind the row.
            .background(MaterialTheme.colorScheme.background)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface.copy(alpha = 0f))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            // Folded chapters sit close under their series, joined by one line.
            .padding(start = 16.dp, end = 8.dp, top = if (child) 0.dp else 6.dp, bottom = if (child) 0.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (child) {
            // A folded chapter: under its series' row, without the cover and title again.
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(2.dp).height(48.dp).background(MaterialTheme.colorScheme.outlineVariant))
            }
        } else {
            BookCover(
                item.coverPath,
                item.bookTitle,
                fade.width(48.dp).aspectRatio(1f).combinedClickable(onClick = onCover),
                corner = 6.dp,
            )
        }
        Column(fade.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!child) {
                Text(
                    item.bookTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!item.read) {
                    Box(Modifier.padding(end = 6.dp).size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
                Text(
                    item.chapterTitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (item.read) FontWeight.Normal else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (folded > 0) {
            // The series' other chapters of the day: "+2", opening them below.
            Surface(
                onClick = onFold,
                shape = RoundedCornerShape(50),
                color = if (open) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.padding(start = 4.dp),
            ) {
                Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("+$folded", style = MaterialTheme.typography.labelMedium)
                    Icon(
                        if (open) SylphIcons.ArrowUp else SylphIcons.ArrowDown,
                        contentDescription = if (open) "Fold the other chapters" else "Show $folded more chapter${if (folded == 1) "" else "s"}",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        when {
            downloaded -> Icon(
                SylphIcons.DownloadDone,
                contentDescription = "Downloaded",
                tint = MaterialTheme.colorScheme.primary,
                modifier = fade.padding(12.dp),
            )
            downloading -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            else -> IconButton(onClick = onDownload, modifier = fade) {
                Icon(SylphIcons.Download, contentDescription = "Download ${item.chapterTitle}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
