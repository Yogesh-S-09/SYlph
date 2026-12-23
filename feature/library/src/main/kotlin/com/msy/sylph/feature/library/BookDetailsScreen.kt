package com.msy.sylph.feature.library

import com.msy.sylph.core.data.EpisodeDownload
import com.msy.sylph.core.data.EpisodeDownloads
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import android.content.Intent
import android.text.format.DateUtils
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import com.msy.sylph.core.data.WebLibrary
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.PageBook
import com.msy.sylph.core.model.StreamBook
import com.msy.sylph.playback.ListenState
import java.io.InputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BookDetailsViewModel(
    private val repo: LibraryRepository,
    private val session: ListeningSession,
    val bookKey: String,
) : ViewModel() {
    val book: StateFlow<LibraryBook?> = repo.book(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val chapterProgress: StateFlow<Map<Int, ChapterProgress>> =
        repo.chapterProgress(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val categories: StateFlow<List<Category>> = repo.categoriesFor(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val listen: StateFlow<ListenState> = session.state
    val bookmarks: StateFlow<List<Bookmark>> = repo.bookmarks(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _chapters = MutableStateFlow<List<Installment>?>(null)
    val chapters: StateFlow<List<Installment>?> = _chapters.asStateFlow()

    private val _genres = MutableStateFlow<List<String>>(emptyList())

    /** The book's genres or tags, from its source or file. */
    val genres: StateFlow<List<String>> = _genres.asStateFlow()

    private val _text = MutableStateFlow(true)

    /** Text that can be read aloud (not pages, an audiobook or a video). */
    val text: StateFlow<Boolean> = _text.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Why listening could not start, until shown. */
    private val _listenError = MutableStateFlow<String?>(null)
    val listenError: StateFlow<String?> = _listenError.asStateFlow()

    fun listenErrorShown() {
        _listenError.value = null
    }

    private val _bookCategories = MutableStateFlow<Set<Long>>(emptySet())
    val bookCategories: StateFlow<Set<Long>> = _bookCategories.asStateFlow()

    /** A novel from an online source: its chapters are fetched, and can be downloaded. */
    val online: Boolean = repo.isOnline(bookKey)
    /** An anime: episodes, which stream or are downloaded as videos ([episodeDownloads]). */
    val anime: Boolean = repo.isOnlineAnime(bookKey)
    val episodeDownloads: EpisodeDownloads? = if (anime) repo.episodeDownloads else null
    val downloadable: Boolean get() = online && (!anime || episodeDownloads != null)

    /** The episodes' downloads (anime), by episode path. */
    val episodes: StateFlow<Map<String, EpisodeDownload>> =
        episodeDownloads?.of(bookKey)?.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap()) ?: MutableStateFlow(emptyMap())
    /** Read on each redraw: extensions may still be loading when the page opens. */
    val sourceName: String? get() = if (online) repo.onlineSourceName(bookKey) else null

    private val _downloaded = MutableStateFlow<Set<Int>>(emptySet())
    val downloaded: StateFlow<Set<Int>> = _downloaded.asStateFlow()
    val downloading: StateFlow<WebLibrary.DownloadProgress?> =
        repo.downloads.map { it[bookKey] }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _updating = MutableStateFlow(false)
    val updating: StateFlow<Boolean> = _updating.asStateFlow()

    /** A short message to show once (a toast). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun messageShown() {
        _message.value = null
    }

    init {
        viewModelScope.launch {
            repo.open(bookKey)
                .onSuccess {
                    _genres.value = it.entry.genres
                    _text.value = it !is PageBook && it !is StreamBook
                    _chapters.value = it.installments
                }
                .onFailure { _error.value = it.message ?: "Cannot open this book" }
        }
        viewModelScope.launch { _bookCategories.value = repo.categoriesOf(bookKey) }
        if (anime) {
            // Episodes count as downloaded once their videos are on the phone.
            viewModelScope.launch {
                kotlinx.coroutines.flow.combine(_chapters, episodes) { list, eps ->
                    list.orEmpty().withIndex().filter { (_, c) -> eps[c.key]?.state == EpisodeDownload.State.DONE }.map { it.index }.toSet()
                }.collect { _downloaded.value = it }
            }
        } else if (online) {
            // Chapters show as downloaded as they arrive.
            viewModelScope.launch { downloading.collect { refreshDownloaded() } }
            viewModelScope.launch {
                repo.downloadResults.collect { (key, result) ->
                    if (key != bookKey) return@collect
                    _message.value = result.fold(
                        { n -> if (n == 1) "Downloaded 1 chapter" else "Downloaded $n chapters" },
                        { "Download stopped: ${it.message ?: "the source failed"}" },
                    )
                    refreshDownloaded()
                }
            }
        }
    }

    /** Chapters read or listened to were fetched meanwhile. */
    fun refreshDownloaded() {
        if (!online || anime) return
        viewModelScope.launch { _downloaded.value = repo.downloadedChapters(bookKey) }
    }

    /** Reads the novel's page at its source again, for chapters published since. */
    fun checkForNewChapters() {
        if (!online || _updating.value) return
        _updating.value = true
        viewModelScope.launch {
            // Pulling the page down gets the whole chapter list again, as the source has it now.
            repo.refreshOnlineFully(bookKey)
                .onSuccess { added ->
                    repo.open(bookKey).onSuccess {
                        _chapters.value = it.installments
                        _error.value = null
                    }
                    _message.value = when (added) {
                        0 -> "No new chapters"
                        1 -> "1 new chapter"
                        else -> "$added new chapters"
                    }
                }
                .onFailure { _message.value = "Couldn't check for new chapters: ${it.message ?: "the source failed"}" }
            _updating.value = false
        }
    }

    fun download(chapters: Collection<Int>) {
        val wanted = chapters.filter { it !in _downloaded.value }
        if (wanted.isEmpty()) {
            _message.value = "Already downloaded"
            return
        }
        episodeDownloads?.let {
            val running = episodes.value
            val list = _chapters.value.orEmpty()
            it.download(bookKey, wanted.filter { i -> list.getOrNull(i)?.key?.let(running::get) == null })
            _message.value = if (wanted.size == 1) "Downloading the episode" else "Downloading ${wanted.size} episodes"
            return
        }
        repo.downloadChapters(bookKey, wanted)
    }

    /** The next [count] chapters from where reading continues. */
    fun downloadNext(count: Int) {
        val size = _chapters.value?.size ?: return
        val start = (book.value?.continueChapter ?: 0).coerceIn(0, size)
        download((start until minOf(size, start + count)).toList())
    }

    fun downloadUnread() {
        val size = _chapters.value?.size ?: return
        val read = chapterProgress.value.filterValues { it.read }.keys
        download((0 until size).filter { it !in read })
    }

    fun cancelDownload() = repo.cancelDownload(bookKey)

    /** The videos an episode has (hosters, qualities), for choosing what to download. */
    suspend fun streamsFor(index: Int): Result<com.msy.sylph.core.model.InstallmentContent.Streams> {
        val book = repo.open(bookKey).getOrElse { return Result.failure(it) } as? StreamBook ?: return Result.failure(IllegalStateException("Not a video"))
        val installment = book.installments.getOrNull(index) ?: return Result.failure(IllegalStateException("No such episode"))
        return book.streams(installment)
    }

    fun deleteDownloads() {
        episodeDownloads?.let {
            it.removeAll(bookKey)
            _message.value = "Downloaded episodes deleted"
            return
        }
        viewModelScope.launch {
            repo.deleteDownloads(bookKey)
            _downloaded.value = emptySet()
            _message.value = "Downloaded chapters deleted"
        }
    }

    fun setInLibrary(inLibrary: Boolean) {
        viewModelScope.launch {
            repo.setInLibrary(bookKey, inLibrary)
            _message.value = if (inLibrary) "Added to the library" else "Removed from the library (progress kept)"
        }
    }

    fun webPage(open: (String) -> Unit) {
        viewModelScope.launch {
            repo.onlineWebUrl(bookKey).onSuccess(open).onFailure { _message.value = it.message ?: "This book has no web page" }
        }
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
            result.onFailure { _listenError.value = it.message ?: "Could not start listening" }
        }
    }

    fun updateInfo(title: String, authors: List<String>, description: String, status: EntryStatus?) {
        viewModelScope.launch {
            repo.updateInfo(bookKey, title, authors, description)
            if (status != null) repo.setStatus(bookKey, status)
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { repo.deleteBookmark(bookKey, id) }
    }

    fun setRead(chapters: Collection<Int>, read: Boolean) {
        viewModelScope.launch { repo.setChaptersRead(bookKey, chapters, read) }
    }

    /** A chapter swipe's bookmark: one at the chapter's start, or its bookmarks removed. */
    fun toggleBookmark(chapter: Int, title: String) {
        viewModelScope.launch { repo.toggleChapterBookmark(bookKey, chapter, title) }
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
    /** Open an online novel's page at its site in Sylph's browser. */
    onOpenWebPage: ((url: String, title: String) -> Unit)? = null,
    /** Find this book (by its title) at another source and move to it (null = not offered). */
    onMigrate: ((title: String) -> Unit)? = null,
    /** Downloaded only (More): a web novel shows only its downloaded chapters. */
    downloadedOnly: Boolean = false,
) {
    val vm: BookDetailsViewModel = viewModel(key = bookKey) { BookDetailsViewModel(repo, session, bookKey) }
    val book by vm.book.collectAsStateWithLifecycle()
    // Episodes, not chapters: an online anime, or a video from the phone.
    val episodes = vm.anime || book?.kind == com.msy.sylph.core.model.MediaKind.VIDEO || book?.kind == com.msy.sylph.core.model.MediaKind.ANIME
    val isText by vm.text.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val genres by vm.genres.collectAsStateWithLifecycle()
    val chapterProgress by vm.chapterProgress.collectAsStateWithLifecycle()
    val listen by vm.listen.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val listenError by vm.listenError.collectAsStateWithLifecycle()
    val toastContext = LocalContext.current
    LaunchedEffect(listenError) {
        listenError?.let {
            Toast.makeText(toastContext, it, Toast.LENGTH_LONG).show()
            vm.listenErrorShown()
        }
    }
    val downloaded by vm.downloaded.collectAsStateWithLifecycle()
    val episodeDownloads by vm.episodes.collectAsStateWithLifecycle()
    // Long-pressed episode download: what to download of it; a downloaded one tapped: delete it?
    var choosingDownload by remember { mutableStateOf<Int?>(null) }
    var deletingEpisode by remember { mutableStateOf<Int?>(null) }
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val updating by vm.updating.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(toastContext, it, Toast.LENGTH_SHORT).show()
            vm.messageShown()
        }
    }
    // Back from reading or listening: chapters fetched meanwhile count as downloaded.
    LaunchedEffect(Unit) { vm.refreshDownloaded() }
    var confirmDeleteDownloads by remember { mutableStateOf(false) }
    val categories by vm.categories.collectAsStateWithLifecycle()
    val bookCategories by vm.bookCategories.collectAsStateWithLifecycle()
    val prefs by preferences.values.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var showOptions by remember { mutableStateOf(false) }
    val excludedScanlators by remember(bookKey) { preferences.excludedScanlators(bookKey) }.collectAsStateWithLifecycle(emptySet())
    var showBookmarks by remember { mutableStateOf(false) }
    var showEditInfo by remember { mutableStateOf(false) }

    var selection by rememberSaveable { mutableStateOf(setOf<Int>()) }
    // Chapter groups folded or unfolded by hand (see groupChapters).
    var toggledGroups by rememberSaveable(bookKey) { mutableStateOf(setOf<String>()) }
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
                            val all = visibleChapters(list.orEmpty(), chapterProgress, bookmarks, prefs, downloaded.takeIf { vm.online }, downloadedOnly, excludedScanlators).toSet()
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
                                if (vm.online) {
                                    // Pull the page down to check for new chapters (TachiyomiSY).
                                    if (updating) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                                }
                                val filtered = prefs.chapterFilterUnread != TriState.OFF || prefs.chapterFilterBookmarked != TriState.OFF ||
                                    (vm.downloadable && (downloadedOnly || prefs.chapterFilterDownloaded != TriState.OFF))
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
                                    if (vm.online) {
                                        if (vm.downloadable) DropdownMenuItem(
                                            text = { Text(if (vm.anime) "Download the next 10 episodes" else "Download the next 10 chapters") },
                                            leadingIcon = { Icon(SylphIcons.Download, contentDescription = null) },
                                            onClick = {
                                                open = false
                                                vm.downloadNext(10)
                                            },
                                        )
                                        if (vm.downloadable) DropdownMenuItem(
                                            text = { Text(if (vm.anime) "Download unwatched episodes" else "Download unread chapters") },
                                            leadingIcon = { Icon(SylphIcons.Download, contentDescription = null) },
                                            onClick = {
                                                open = false
                                                vm.downloadUnread()
                                            },
                                        )
                                        if (downloaded.isNotEmpty()) {
                                            DropdownMenuItem(
                                                text = { Text("Delete downloaded chapters") },
                                                leadingIcon = { Icon(SylphIcons.Delete, contentDescription = null) },
                                                onClick = {
                                                    open = false
                                                    confirmDeleteDownloads = true
                                                },
                                            )
                                        }
                                        if (onOpenWebPage != null) {
                                            DropdownMenuItem(
                                                text = { Text("Open the web page") },
                                                leadingIcon = { Icon(SylphIcons.Public, contentDescription = null) },
                                                onClick = {
                                                    open = false
                                                    vm.webPage { url -> onOpenWebPage(url, b.title) }
                                                },
                                            )
                                        }
                                    }
                                    if (onMigrate != null) {
                                        DropdownMenuItem(
                                            text = { Text("Migrate") },
                                            leadingIcon = { Icon(SylphIcons.SwapHoriz, contentDescription = null) },
                                            onClick = {
                                                open = false
                                                onMigrate(b.title)
                                            },
                                        )
                                    }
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
                                    if (onAddListenShortcut != null && (isText || b.kind == com.msy.sylph.core.model.MediaKind.AUDIOBOOK)) {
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
                val visible = visibleChapters(list, chapterProgress, bookmarks, prefs, downloaded.takeIf { vm.online }, downloadedOnly, excludedScanlators)
                val bookmarked = bookmarks.map { it.chapterIndex }.toSet()
                val listeningHere = listen.entry?.key == bookKey && listen.isListening
                val headerItems = 2 // header + "n chapters" line
                // Seasons, parts and long runs fold (the chapter sheet sets how deep).
                val lines = remember(list, visible, prefs.chapterGroupDepth, resumeChapter, toggledGroups, chapterProgress) {
                    groupChapters(list, visible, prefs.chapterGroupDepth, resumeChapter, toggledGroups) { chapterProgress[it]?.read == true }
                }

                PullToRefreshBox(isRefreshing = updating, onRefresh = { if (vm.online) vm.checkForNewChapters() }, modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(bottom = if (selecting) 112.dp else 24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item(key = "header") {
                            Header(
                                book = b,
                                source = if (vm.online) {
                                    listOfNotNull(
                                        statusLabel(b.status).takeIf { b.status != EntryStatus.UNKNOWN },
                                        vm.sourceName ?: "Source not installed",
                                        downloaded.size.takeIf { it > 0 }?.let { "$it downloaded" },
                                    ).joinToString(" · ")
                                } else {
                                    null
                                },
                                backdrop = prefs.coverBackdrop,
                                listening = listeningHere,
                                onCover = { showCover = true },
                                onListen = if (isText) ({ vm.listen() }) else null,
                                genres = genres,
                                onLibraryToggle = { vm.setInLibrary(!b.inLibrary) },
                                onWebView = if (vm.online && onOpenWebPage != null) ({ vm.webPage { url -> onOpenWebPage(url, b.title) } }) else null,
                                onShare = if (vm.online) {
                                    {
                                        vm.webPage { url ->
                                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                                .putExtra(Intent.EXTRA_SUBJECT, b.title)
                                                .putExtra(Intent.EXTRA_TEXT, "${b.title}\n$url")
                                            runCatching { context.startActivity(Intent.createChooser(send, "Share")) }
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                        item(key = "count") {
                            Column {
                                Text(
                                    (if (visible.size == list.size) "${list.size}" else "${visible.size} of ${list.size}") + (if (episodes) " episode" else " chapter") + if (list.size == 1) "" else "s",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                                )
                                downloading?.let { d -> DownloadProgressRow(d.done, d.total, onCancel = vm::cancelDownload) }
                            }
                        }
                        items(lines, key = { it.key }) { line ->
                            if (line is ChapterLine.Group) {
                                ChapterGroupHeader(line, episodes = episodes) {
                                    toggledGroups = if (line.id in toggledGroups) toggledGroups - line.id else toggledGroups + line.id
                                }
                                return@items
                            }
                            val index = (line as ChapterLine.Chapter).index
                            val chapter = list[index]
                            val selected = index in selection
                            val read = chapterProgress[index]?.read == true
                            // TachiyomiSY's chapter swipe (More › Settings › Chapter swipe).
                            ChapterSwipe(
                                right = prefs.swipeRight,
                                left = prefs.swipeLeft,
                                read = read,
                                bookmarked = index in bookmarked,
                                enabled = !selecting,
                                onAction = { action ->
                                    when (action) {
                                        ChapterSwipeAction.READ -> vm.setRead(setOf(index), !read)
                                        ChapterSwipeAction.BOOKMARK -> vm.toggleBookmark(index, chapter.title)
                                        ChapterSwipeAction.DOWNLOAD -> if (vm.downloadable && index !in downloaded) vm.download(setOf(index))
                                        ChapterSwipeAction.DISABLED -> Unit
                                    }
                                },
                            ) {
                            ChapterRow(
                                index = index,
                                chapter = chapter,
                                progress = chapterProgress[index],
                                showNumber = prefs.showChapterNumbers,
                                level = line.level,
                                bookmarked = index in bookmarked,
                                downloaded = index in downloaded,
                                selected = selected,
                                resume = index == resumeChapter,
                                listening = listeningHere && listen.installmentIndex == index,
                                pages = !isText && !episodes,
                                video = episodes,
                                onDownload = if (vm.downloadable && index !in downloaded) ({ vm.download(setOf(index)) }) else null,
                                episode = if (vm.episodeDownloads != null) ({ episodeDownloads[chapter.key] }) else null,
                                onEpisode = vm.episodeDownloads?.let { d ->
                                    { long ->
                                        val current = episodeDownloads[chapter.key]
                                        when {
                                            current?.state == EpisodeDownload.State.DONE -> deletingEpisode = index
                                            long -> choosingDownload = index
                                            current == null -> vm.download(setOf(index))
                                            current.state == EpisodeDownload.State.DOWNLOADING || current.state == EpisodeDownload.State.QUEUED -> d.pause(bookKey, chapter.key)
                                            else -> d.resume(bookKey, chapter.key)
                                        }
                                    }
                                },
                                onClick = {
                                    if (selecting) selection = if (selected) selection - index else selection + index
                                    else onRead(index)
                                },
                                onLongClick = { selection = if (selected) selection - index else selection + index },
                            )
                            }
                        }
                    }
                    ChapterScrollbar(
                        state = listState,
                        itemCount = lines.size,
                        headerItems = headerItems,
                        label = { i ->
                            when (val l = lines.getOrNull(i)) {
                                is ChapterLine.Group -> l.title
                                is ChapterLine.Chapter -> "${l.index + 1}"
                                null -> ""
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }

            // Scrolled past the header: keep "Continue" at hand, like Tachiyomi's resume button.
            val b2 = book
            // As TachiyomiSY: Resume (or Start) while something is left to read.
            AnimatedVisibility(
                visible = b2 != null && chapters != null && !selecting && (b2.unreadCount > 0 || b2.chapterCount == 0),
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 36.dp, bottom = 16.dp),
            ) {
                ExtendedFloatingActionButton(
                    onClick = { onRead(null) },
                    icon = { Icon(SylphIcons.Play, contentDescription = null) },
                    text = { Text(if (b2 != null && (b2.started || b2.readCount > 0)) "Resume · ${if (episodes) "Ep" else "Ch"} ${b2.continueChapter + 1}" else "Start") },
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
                        if (isText) {
                            BarAction(SylphIcons.Listen, "Listen") {
                                vm.listen(selection.min())
                                selection = emptySet()
                            }
                        }
                        if (vm.downloadable) {
                            BarAction(SylphIcons.Download, "Download") {
                                vm.download(selection)
                                selection = emptySet()
                            }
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
        ChapterOptionsSheet(
            prefs, onChange = preferences::update, onDismiss = { showOptions = false }, online = vm.online, downloadedOnly = downloadedOnly,
            scanlators = chapters.orEmpty().mapNotNull { it.group }.distinct().sorted(),
            excludedScanlators = excludedScanlators,
            onExcludedScanlators = { preferences.setExcludedScanlators(bookKey, it) },
        )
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
            onSave = { title, authors, description, status ->
                vm.updateInfo(title, authors, description, status)
                showEditInfo = false
            },
            onDismiss = { showEditInfo = false },
        )
    }
    choosingDownload?.let { index ->
        val d = vm.episodeDownloads
        val episode = chapters?.getOrNull(index)
        if (d != null && episode != null) {
            EpisodeDownloadDialog(
                title = episode.title,
                load = { vm.streamsFor(index) },
                tracksOf = { d.tracks(it) },
                onDownload = { stream, pick, subtitles ->
                    d.download(bookKey, index, stream, pick, subtitles)
                    choosingDownload = null
                },
                onDismiss = { choosingDownload = null },
            )
        }
    }
    deletingEpisode?.let { index ->
        val episode = chapters?.getOrNull(index)
        AlertDialog(
            onDismissRequest = { deletingEpisode = null },
            title = { Text("Delete the download?") },
            text = { Text("${episode?.title ?: "The episode"} will stream from the source again. What you watched stays.") },
            confirmButton = {
                TextButton(onClick = {
                    episode?.let { vm.episodeDownloads?.remove(bookKey, listOf(it.key)) }
                    deletingEpisode = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deletingEpisode = null }) { Text("Cancel") } },
        )
    }
    if (confirmDeleteDownloads) {
        AlertDialog(
            onDismissRequest = { confirmDeleteDownloads = false },
            title = { Text("Delete downloaded chapters?") },
            text = { Text("${downloaded.size} chapters will be fetched from the source again when you read or listen to them. Your progress stays.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteDownloads = false
                    vm.deleteDownloads()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteDownloads = false }) { Text("Cancel") } },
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
    /** Where an online novel comes from (null for EPUBs). */
    source: String?,
    backdrop: Boolean,
    listening: Boolean,
    onCover: () -> Unit,
    /** Read aloud; null for pages, audiobooks and videos. */
    onListen: (() -> Unit)?,
    /** The book's genres or tags, from its source or file. */
    genres: List<String> = emptyList(),
    /** Adds the book to the library, or takes it out. */
    onLibraryToggle: () -> Unit = {},
    /** Opens the book's page at its site (online books). */
    onWebView: (() -> Unit)? = null,
    /** Shares the book's web address (online books). */
    onShare: (() -> Unit)? = null,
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
                    if (source != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(SylphIcons.Public, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                            Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
            // As TachiyomiSY: the actions under the header.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                // As TachiyomiSY: the heart adds a series read from Browse, or takes it out.
                if (book.inLibrary) {
                    HeaderAction(SylphIcons.Favorite, "In library", highlighted = true, onClick = onLibraryToggle)
                } else {
                    HeaderAction(SylphIcons.FavoriteBorder, "Add to library", onClick = onLibraryToggle)
                }
                if (onListen != null) HeaderAction(SylphIcons.Listen, if (listening) "Listening" else "Listen", enabled = !listening, onClick = onListen)
                if (onWebView != null) HeaderAction(SylphIcons.Public, "WebView", onClick = onWebView)
                if (onShare != null) HeaderAction(SylphIcons.Share, "Share", onClick = onShare)
            }
            book.description?.takeIf { it.isNotBlank() }?.let { description ->
                val shown = remember(description) {
                    if (SimpleMarkdown.looksLikeMarkdown(description)) SimpleMarkdown.render(description) else androidx.compose.ui.text.AnnotatedString(description)
                }
                Text(
                    shown,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.animateContentSize().clickable { expanded = !expanded },
                )
            }
            if (genres.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (genre in genres) {
                        SuggestionChip(onClick = {}, label = { Text(genre, maxLines = 1) })
                    }
                }
            }
        }
    }
}

/** An action under the header, as TachiyomiSY lays them out: an icon over its label. */
@Composable
private fun HeaderAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, highlighted: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val color = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        highlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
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
    /** How deep in the list's groups it sits. */
    level: Int = 0,
    /** An online novel's chapter that is on the device. */
    downloaded: Boolean,
    selected: Boolean,
    resume: Boolean,
    listening: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** Read page by page (comics): progress is a page, not a share of text. */
    pages: Boolean = false,
    /** Downloads this chapter (online books' chapters not on the device). */
    onDownload: (() -> Unit)? = null,
    /** An anime episode's download (read when drawn), and its button: tap (false) or long-press (true). */
    episode: (() -> EpisodeDownload?)? = null,
    onEpisode: ((Boolean) -> Unit)? = null,
    /** An anime's episode: watched, not read. */
    video: Boolean = false,
) {
    val read = progress?.read == true
    val partial = progress != null && !read && progress.furthest > 0f
    // As TachiyomiSY: when the chapter came out, and how far it was read.
    // As TachiyomiSY: the date, then the scanlator.
    val date = listOfNotNull(
        chapter.uploadedAtEpochMs?.let { DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString() },
        chapter.group,
    ).joinToString(" • ").ifEmpty { null }
    val where = when {
        partial && pages -> "Page ${progress!!.blockIndex + 1}"
        partial -> "${(progress!!.furthest * 100).roundToInt()}%"
        else -> null
    }
    val second: (@Composable () -> Unit)? = when {
        listening -> { { Text("Listening now", color = MaterialTheme.colorScheme.primary) } }
        resume && !read -> {
            { Text(listOfNotNull("Continue here", where, date).joinToString(" · "), color = MaterialTheme.colorScheme.primary) }
        }
        read -> {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(SylphIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(listOfNotNull(if (video) "Watched" else "Read", date).joinToString(" · "))
                }
            }
        }
        partial -> {
            {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(listOfNotNull(date, if (pages) where else "$where read").joinToString(" · "))
                    if (!pages) LinearProgressIndicator(progress = { progress!!.furthest }, modifier = Modifier.width(120.dp))
                }
            }
        }
        date != null -> { { Text(date) } }
        else -> null
    }
    ListItem(
        leadingContent = when {
            // As movie and anime apps: the episode's still, when the source has one.
            chapter.thumbnailUrl != null -> {
                {
                    Box(contentAlignment = Alignment.BottomStart) {
                        AsyncImage(
                            model = chapter.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(112.dp)
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        if (showNumber) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
            showNumber -> {
                {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(40.dp),
                    )
                }
            }
            else -> null
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!read && !selected) Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                if (bookmarked) {
                    Icon(SylphIcons.Bookmark, contentDescription = "Bookmarked", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
                Text(shortTitle(chapter), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        supportingContent = second.withSummary(chapter.summary),
        trailingContent = when {
            selected -> { { Icon(SylphIcons.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary) } }
            onEpisode != null -> {
                { EpisodeDownloadButton(episode?.invoke(), chapter.title, onTap = { onEpisode(false) }, onLongPress = { onEpisode(true) }) }
            }
            downloaded -> {
                {
                    Icon(
                        SylphIcons.DownloadDone,
                        contentDescription = "Downloaded",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            onDownload != null -> {
                {
                    IconButton(onClick = onDownload) {
                        Icon(SylphIcons.Download, contentDescription = "Download ${chapter.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            else -> null
        },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors(containerColor = Color.Transparent)
        },
        modifier = Modifier
            .padding(start = 12.dp * level)
            .alpha(if (read && !listening && !selected) 0.45f else 1f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select"),
    )
}

/** The row's second line with the chapter's summary under it (two lines of it), if it has one. */
private fun (@Composable () -> Unit)?.withSummary(summary: String?): (@Composable () -> Unit)? {
    if (summary == null) return this
    val line = this
    return {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            line?.invoke()
            Text(summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Downloading 3 of 10" with a bar, and a way to stop. */
@Composable
private fun DownloadProgressRow(done: Int, total: Int, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Downloading ${minOf(done + 1, total)} of $total",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else done / total.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        IconButton(onClick = onCancel) { Icon(SylphIcons.Close, contentDescription = "Stop downloading") }
    }
}

/**
 * Chapter indices to show, after the filters and in the chosen order. [downloaded] is a web
 * novel's downloaded chapters (null for an EPUB, all on the device).
 */
private fun visibleChapters(
    chapters: List<Installment>,
    progress: Map<Int, ChapterProgress>,
    bookmarks: List<Bookmark>,
    prefs: LibraryPrefs,
    downloaded: Set<Int>?,
    downloadedOnly: Boolean,
    /** Scanlators whose chapters are hidden. */
    excluded: Set<String> = emptySet(),
): List<Int> {
    val marked = bookmarks.map { it.chapterIndex }.toSet()
    val onDevice = when {
        downloaded == null -> TriState.OFF
        downloadedOnly -> TriState.INCLUDE
        else -> prefs.chapterFilterDownloaded
    }
    val shown = chapters.indices.filter { i ->
        prefs.chapterFilterUnread.accepts(progress[i]?.read != true) && prefs.chapterFilterBookmarked.accepts(i in marked) &&
            onDevice.accepts(downloaded?.contains(i) ?: true) &&
            (excluded.isEmpty() || chapters[i].group == null || chapters[i].group !in excluded)
    }
    val ordered = orderChapters(chapters, shown, prefs.chapterOrder)
    return if (prefs.chapterSortDescending) ordered.reversed() else ordered
}

/**
 * [shown] in [order]. Seasons (and parts) stay together, in the order they first come; inside
 * them chapters go by number or upload date, and those without one keep the source's order
 * after the others.
 */
internal fun orderChapters(chapters: List<Installment>, shown: List<Int>, order: ChapterOrder): List<Int> {
    if (order == ChapterOrder.SOURCE) return shown
    val season = HashMap<String?, Int>()
    shown.forEach { season.putIfAbsent(chapters[it].sections.firstOrNull(), season.size) }
    val bySeason = compareBy<Int> { season[chapters[it].sections.firstOrNull()] }
    val within: Comparator<Int> = when (order) {
        ChapterOrder.NUMBER -> compareBy(nullsLast()) { chapters[it].number?.takeIf { n -> n >= 0f } }
        ChapterOrder.DATE -> compareBy(nullsLast()) { chapters[it].uploadedAtEpochMs?.takeIf { t -> t > 0 } }
        ChapterOrder.SOURCE -> compareBy { 0 }
    }
    return shown.sortedWith(bySeason.then(within))
}
