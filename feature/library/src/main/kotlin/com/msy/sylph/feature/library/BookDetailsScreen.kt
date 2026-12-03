package com.msy.sylph.feature.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.Bookmark
import com.msy.sylph.core.data.Category
import com.msy.sylph.core.data.ChapterProgress
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Installment
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.InputStream
import kotlin.math.roundToInt

class BookDetailsViewModel(
    private val repo: LibraryRepository,
    private val session: ListeningSession,
    val bookKey: String,
) : ViewModel() {
    val book: StateFlow<LibraryBook?> = repo.book(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val chapterProgress: StateFlow<Map<Int, ChapterProgress>> =
        repo.chapterProgress(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val categories: StateFlow<List<Category>> = repo.categories.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val listen: StateFlow<ListenState> = session.state
    val bookmarks: StateFlow<List<Bookmark>> = repo.bookmarks(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _chapters = MutableStateFlow<List<Installment>?>(null)
    val chapters: StateFlow<List<Installment>?> = _chapters.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _bookCategories = MutableStateFlow<Set<Long>>(emptySet())
    val bookCategories: StateFlow<Set<Long>> = _bookCategories.asStateFlow()

    init {
        viewModelScope.launch {
            repo.open(bookKey)
                .onSuccess { _chapters.value = it.installments }
                .onFailure { _error.value = it.message ?: "Cannot open this book" }
        }
        viewModelScope.launch { _bookCategories.value = repo.categoriesOf(bookKey) }
    }

    /**
     * Listen from where [chapter] was left off (its start if finished or new). With no
     * chapter: the first unread chapter, at the saved position if that is where it was.
     */
    fun listen(chapter: Int? = null) {
        viewModelScope.launch {
            val index = chapter ?: repo.continueChapter(bookKey) ?: 0
            val progress = repo.progress(bookKey)
            val result = if (chapter == null && progress != null && progress.chapterIndex == index) {
                session.play(bookKey, progress.chapterIndex, progress.blockIndex, progress.charOffset)
            } else {
                val cp = repo.chapterProgress(bookKey, index)?.takeIf { !it.read }
                session.play(bookKey, index, cp?.blockIndex ?: 0, cp?.charOffset ?: 0)
            }
            result.onFailure { _error.value = it.message }
        }
    }

    fun updateInfo(title: String, authors: List<String>, description: String) {
        viewModelScope.launch { repo.updateInfo(bookKey, title, authors, description) }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { repo.deleteBookmark(id) }
    }

    fun setRead(chapters: Collection<Int>, read: Boolean) {
        viewModelScope.launch { repo.setChaptersRead(bookKey, chapters, read) }
    }

    fun markReadUntil(chapter: Int) {
        viewModelScope.launch { repo.markReadUntil(bookKey, chapter) }
    }

    fun setCover(open: () -> InputStream?, onDone: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onDone(repo.setCustomCover(bookKey, open)) }
    }

    fun resetCover() {
        viewModelScope.launch { repo.resetCover(bookKey) }
    }

    fun setCategories(ids: Set<Long>) {
        viewModelScope.launch {
            repo.setBookCategories(listOf(bookKey), ids)
            _bookCategories.value = ids
        }
    }
}

/**
 * Book details, like Mihon's: cover (tap to view, share, save or change it) and metadata,
 * resume / listen, then every chapter with a fast-scroll bar. Long-press chapters to
 * select several and mark them read or unread.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookDetailsScreen(
    repo: LibraryRepository,
    session: ListeningSession,
    preferences: LibraryPreferences,
    bookKey: String,
    onBack: () -> Unit,
    /** Open the reader; null chapter = continue at the first unread chapter. */
    onRead: (chapterIndex: Int?) -> Unit,
    /** Open the reader at an exact place (a bookmark). */
    onOpenAt: (chapterIndex: Int, blockIndex: Int, charOffset: Int) -> Unit = { c, _, _ -> onRead(c) },
    /** Pin a home-screen shortcut that listens to this book in the background (null = not offered). */
    onAddListenShortcut: ((LibraryBook) -> Unit)? = null,
) {
    val vm: BookDetailsViewModel = viewModel(key = bookKey) { BookDetailsViewModel(repo, session, bookKey) }
    val book by vm.book.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val chapterProgress by vm.chapterProgress.collectAsStateWithLifecycle()
    val listen by vm.listen.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val bookCategories by vm.bookCategories.collectAsStateWithLifecycle()
    val prefs by preferences.values.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var showOptions by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showEditInfo by remember { mutableStateOf(false) }

    var selection by rememberSaveable { mutableStateOf(setOf<Int>()) }
    var showCover by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    val selecting = selection.isNotEmpty()
    BackHandler(enabled = selecting) { selection = emptySet() }

    val coverActions = rememberCoverActions(onPicked = { open ->
        vm.setCover(open) { r ->
            r.onFailure { Toast.makeText(context, "Couldn't use that image: ${it.message}", Toast.LENGTH_SHORT).show() }
        }
    })

    // A Surface sets the content colour, so text without an explicit colour follows the theme.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                val b = book
                val list = chapters
                if (selecting) {
                    TopAppBar(
                        title = { Text("${selection.size} selected") },
                        navigationIcon = {
                            IconButton(onClick = { selection = emptySet() }) { Icon(SylphIcons.Close, contentDescription = "Cancel selection") }
                        },
                        actions = {
                            val all = visibleChapters(list.orEmpty(), chapterProgress, bookmarks, prefs).toSet()
                            IconButton(onClick = { selection = all }) { Icon(SylphIcons.SelectAll, contentDescription = "Select all") }
                            IconButton(onClick = { selection = all - selection }) {
                                Icon(SylphIcons.InvertSelection, contentDescription = "Invert selection")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                } else {
                    TopAppBar(
                        title = { Text(b?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                        actions = {
                            if (b != null) {
                                val filtered = prefs.chapterFilterUnread != TriState.OFF || prefs.chapterFilterBookmarked != TriState.OFF
                                IconButton(onClick = { showOptions = true }) {
                                    Icon(
                                        SylphIcons.Filter,
                                        contentDescription = "Filter and sort chapters",
                                        tint = if (filtered) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                    )
                                }
                                var open by remember { mutableStateOf(false) }
                                IconButton(onClick = { open = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More") }
                                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Edit info") },
                                        leadingIcon = { Icon(SylphIcons.Edit, contentDescription = null) },
                                        onClick = {
                                            open = false
                                            showEditInfo = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Bookmarks (${bookmarks.size})") },
                                        leadingIcon = { Icon(SylphIcons.Bookmark, contentDescription = null) },
                                        onClick = {
                                            open = false
                                            showBookmarks = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Set categories") },
                                        leadingIcon = { Icon(SylphIcons.Label, contentDescription = null) },
                                        onClick = {
                                            open = false
                                            showCategories = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Edit cover") },
                                        leadingIcon = { Icon(SylphIcons.Image, contentDescription = null) },
                                        onClick = {
                                            open = false
                                            coverActions.pick()
                                        },
                                    )
                                    if (onAddListenShortcut != null) {
                                        DropdownMenuItem(
                                            text = { Text("Add listening shortcut to home screen") },
                                            leadingIcon = { Icon(SylphIcons.Listen, contentDescription = null) },
                                            onClick = {
                                                open = false
                                                onAddListenShortcut(b)
                                            },
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    )
                }

                if (b == null || list == null) {
                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error) else CircularProgressIndicator()
                    }
                    return@Column
                }

                val resumeChapter = b.continueChapter
                val visible = visibleChapters(list, chapterProgress, bookmarks, prefs)
                val bookmarked = bookmarks.map { it.chapterIndex }.toSet()
                val listeningHere = listen.entry?.key == bookKey && listen.isListening
                val headerItems = 2 // header + "n chapters" line

                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(bottom = if (selecting) 112.dp else 24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item(key = "header") {
                            Header(
                                book = b,
                                backdrop = prefs.coverBackdrop,
                                listening = listeningHere,
                                onCover = { showCover = true },
                                onRead = { onRead(null) },
                                onListen = { vm.listen() },
                            )
                        }
                        item(key = "count") {
                            Text(
                                if (visible.size == list.size) "${list.size} chapters" else "${visible.size} of ${list.size} chapters",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                            )
                        }
                        items(visible, key = { list[it].key }) { index ->
                            val chapter = list[index]
                            val selected = index in selection
                            ChapterRow(
                                index = index,
                                chapter = chapter,
                                progress = chapterProgress[index],
                                showNumber = prefs.showChapterNumbers,
                                bookmarked = index in bookmarked,
                                selected = selected,
                                resume = index == resumeChapter,
                                listening = listeningHere && listen.installmentIndex == index,
                                onClick = {
                                    if (selecting) selection = if (selected) selection - index else selection + index
                                    else onRead(index)
                                },
                                onLongClick = { selection = if (selected) selection - index else selection + index },
                            )
                        }
                    }
                    ChapterScrollbar(
                        state = listState,
                        itemCount = visible.size,
                        headerItems = headerItems,
                        label = { i -> "${(visible.getOrNull(i) ?: 0) + 1}" },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }

            // Scrolled past the header: keep "Continue" at hand, like Tachiyomi's resume button.
            val b2 = book
            val scrolledPast by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
            AnimatedVisibility(
                visible = b2 != null && chapters != null && scrolledPast && !selecting,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 36.dp, bottom = 16.dp),
            ) {
                ExtendedFloatingActionButton(
                    onClick = { onRead(null) },
                    icon = { Icon(SylphIcons.Play, contentDescription = null) },
                    text = { Text(if (b2 != null && (b2.started || b2.readCount > 0)) "Continue · Ch ${b2.continueChapter + 1}" else "Start") },
                )
            }

            if (selecting) {
                val last = selection.max()
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(24.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        BarAction(SylphIcons.DoneAll, "Mark read") {
                            vm.setRead(selection, true)
                            selection = emptySet()
                        }
                        BarAction(SylphIcons.MarkUnread, "Mark unread") {
                            vm.setRead(selection, false)
                            selection = emptySet()
                        }
                        BarAction(SylphIcons.ArrowDown, "Read up to here") {
                            vm.markReadUntil(last)
                            selection = emptySet()
                        }
                        BarAction(SylphIcons.Listen, "Listen") {
                            vm.listen(selection.min())
                            selection = emptySet()
                        }
                    }
                }
            }
        }
    }

    val b = book
    if (showCover && b != null) {
        CoverViewer(
            book = b,
            onDismiss = { showCover = false },
            onShare = { coverActions.share(b) },
            onSave = { coverActions.save(b) },
            onEdit = { coverActions.pick() },
            onReset = if (b.hasCustomCover) vm::resetCover else null,
        )
    }
    if (showOptions) {
        ChapterOptionsSheet(prefs, onChange = preferences::update, onDismiss = { showOptions = false })
    }
    if (showBookmarks) {
        BookmarksSheet(
            bookmarks = bookmarks,
            chapters = chapters.orEmpty(),
            onOpen = {
                showBookmarks = false
                onOpenAt(it.chapterIndex, it.blockIndex, it.charOffset)
            },
            onDelete = { vm.deleteBookmark(it.id) },
            onDismiss = { showBookmarks = false },
        )
    }
    if (showEditInfo && b != null) {
        EditInfoDialog(
            book = b,
            onSave = { title, authors, description ->
                vm.updateInfo(title, authors, description)
                showEditInfo = false
            },
            onDismiss = { showEditInfo = false },
        )
    }
    if (showCategories) {
        MoveToCategoriesDialog(
            categories = categories,
            initial = bookCategories,
            onEditCategories = {
                showCategories = false
                Toast.makeText(context, "Manage categories from the Library tab", Toast.LENGTH_SHORT).show()
            },
            onConfirm = {
                vm.setCategories(it)
                showCategories = false
            },
            onDismiss = { showCategories = false },
        )
    }
}

@Composable
private fun MenuCheck(label: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = {
            if (checked) Icon(SylphIcons.Check, contentDescription = null) else Spacer(Modifier.size(24.dp))
        },
        onClick = onClick,
    )
}

@Composable
private fun Header(
    book: LibraryBook,
    backdrop: Boolean,
    listening: Boolean,
    onCover: () -> Unit,
    onRead: () -> Unit,
    onListen: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val background = MaterialTheme.colorScheme.background
    Box {
        if (backdrop) {
            // The cover, faded into the page: a soft see-through backdrop like Mihon's.
            Box(Modifier.matchParentSize()) {
                BookCover(book.coverPath, "", Modifier.fillMaxSize().alpha(0.35f), corner = 0.dp)
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to background.copy(alpha = 0.25f),
                            0.55f to background.copy(alpha = 0.75f),
                            1f to background,
                        ),
                    ),
                )
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BookCover(
                    book.coverPath,
                    book.title,
                    Modifier.width(112.dp).aspectRatio(2f / 3f).clickable(onClick = onCover),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        book.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (book.authors.isNotEmpty()) {
                        Text(
                            book.authors.joinToString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(progressLabel(book), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (book.started) {
                        LinearProgressIndicator(
                            progress = { book.bookFraction },
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onRead, modifier = Modifier.weight(1f)) {
                    Icon(SylphIcons.Read, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (book.started || book.readCount > 0) "Continue · Ch ${book.continueChapter + 1}" else "Start reading")
                }
                OutlinedButton(onClick = onListen, enabled = !listening) {
                    Icon(SylphIcons.Listen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (listening) "Listening" else "Listen")
                }
            }
            book.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.animateContentSize().clickable { expanded = !expanded },
                )
            }
        }
    }
}

/**
 * One chapter: finished chapters fade with a check, part-read ones show how far they
 * got. Tap to read, long-press to select.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    index: Int,
    chapter: Installment,
    progress: ChapterProgress?,
    showNumber: Boolean,
    bookmarked: Boolean,
    selected: Boolean,
    resume: Boolean,
    listening: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val read = progress?.read == true
    val partial = progress != null && !read && progress.furthest > 0f
    ListItem(
        leadingContent = if (showNumber) {
            {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(40.dp),
                )
            }
        } else {
            null
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (bookmarked) {
                    Icon(SylphIcons.Bookmark, contentDescription = "Bookmarked", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
                Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        supportingContent = when {
            listening -> { { Text("Listening now", color = MaterialTheme.colorScheme.primary) } }
            resume && !read -> {
                {
                    Text(
                        "Continue here" + if (partial) " · ${(progress!!.furthest * 100).roundToInt()}%" else "",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            read -> {
                {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(SylphIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("Read")
                    }
                }
            }
            partial -> {
                {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${(progress!!.furthest * 100).roundToInt()}% read")
                        LinearProgressIndicator(progress = { progress.furthest }, modifier = Modifier.width(120.dp))
                    }
                }
            }
            else -> null
        },
        trailingContent = if (selected) {
            { Icon(SylphIcons.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary) }
        } else {
            null
        },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors(containerColor = Color.Transparent)
        },
        modifier = Modifier
            .alpha(if (read && !listening && !selected) 0.45f else 1f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select"),
    )
}

/** Chapter indices to show, after the filters and in the chosen order. */
private fun visibleChapters(
    chapters: List<Installment>,
    progress: Map<Int, ChapterProgress>,
    bookmarks: List<Bookmark>,
    prefs: LibraryPrefs,
): List<Int> {
    val marked = bookmarks.map { it.chapterIndex }.toSet()
    val shown = chapters.indices.filter { i ->
        prefs.chapterFilterUnread.accepts(progress[i]?.read != true) && prefs.chapterFilterBookmarked.accepts(i in marked)
    }
    return if (prefs.chapterSortDescending) shown.reversed() else shown
}
