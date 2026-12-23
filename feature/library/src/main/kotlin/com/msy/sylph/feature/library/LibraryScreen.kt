package com.msy.sylph.feature.library

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.Category
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.LibraryUpdater
import com.msy.sylph.core.data.ReadingModes
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LibraryViewModel(private val repo: LibraryRepository, private val updater: LibraryUpdater) : ViewModel() {
    data class Ui(
        val importing: Boolean = false,
        val message: String? = null,
        /** Online novels checked for new chapters so far, of how many. */
        val updating: Pair<Int, Int>? = null,
    )

    val books: StateFlow<List<LibraryBook>?> =
        repo.library.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /** The library shown (each has its own categories). */
    private val shelf = MutableStateFlow(Shelf.NOVELS)

    fun showShelf(s: Shelf) {
        shelf.value = s
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val categories: StateFlow<List<Category>> =
        shelf.flatMapLatest { repo.categories(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _ui.update { it.copy(importing = true) }
        viewModelScope.launch {
            val result = repo.import(uris)
            val message = buildString {
                if (result.imported > 0) append("Added ${result.imported} book${if (result.imported == 1) "" else "s"}")
                if (result.failures.isNotEmpty()) {
                    if (isNotEmpty()) append(". ")
                    append("Could not add ${result.failures.size}: ${result.failures.first()}")
                }
            }
            _ui.value = Ui(importing = false, message = message.ifEmpty { null })
        }
    }

    fun isOnline(key: String) = repo.isOnline(key)

    init {
        // The library update (shared with Updates and its notification) shows here too.
        viewModelScope.launch {
            updater.progress.collect { p -> _ui.update { it.copy(updating = p?.let { it.done to it.total }) } }
        }
        viewModelScope.launch { updater.results.collect(::report) }
    }

    /** Checks this library's online books for new chapters (they show as unread). */
    fun checkForNewChapters() = updater.start(shelf.value)

    private fun report(result: LibraryRepository.OnlineUpdate) {
        run {
            val found = result.updated.sumOf { it.second }
            val message = buildString {
                append(
                    when {
                        result.checked == 0 -> "No web novels in the library"
                        found == 0 -> "No new chapters"
                        result.updated.size == 1 -> "${result.updated[0].first}: $found new chapter${if (found == 1) "" else "s"}"
                        else -> "$found new chapters in ${result.updated.size} novels"
                    },
                )
                if (result.failed.isNotEmpty()) {
                    val (title, why) = result.failed.first()
                    append(". Couldn't check ")
                    append(if (result.failed.size == 1) "$title: $why" else "${result.failed.size} series ($title: $why). See More › Library update errors")
                }
            }
            _ui.update { it.copy(message = message) }
        }
    }

    fun delete(keys: Collection<String>) {
        viewModelScope.launch { keys.forEach { repo.delete(it) } }
    }

    fun setCategories(keys: Collection<String>, categoryIds: Collection<Long>) {
        viewModelScope.launch { repo.setBookCategories(keys, categoryIds) }
    }

    fun moveTo(keys: Collection<String>, shelf: Shelf) {
        viewModelScope.launch { repo.moveTo(keys, shelf) }
    }

    fun setRead(keys: Collection<String>, read: Boolean) {
        viewModelScope.launch {
            val byKey = books.value.orEmpty().associateBy { it.key }
            for (key in keys) {
                val count = byKey[key]?.chapterCount ?: continue
                repo.setChaptersRead(key, (0 until count).toList(), read)
            }
        }
    }

    fun createCategory(name: String) = launchRepo { repo.createCategory(shelf.value, name) }
    fun renameCategory(id: Long, name: String) = launchRepo { repo.renameCategory(shelf.value, id, name) }
    fun deleteCategory(id: Long) = launchRepo { repo.deleteCategory(shelf.value, id) }
    fun moveCategory(id: Long, by: Int) = launchRepo { repo.moveCategory(shelf.value, id, by) }

    private fun launchRepo(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun messageShown() = _ui.update { it.copy(message = null) }
}

/**
 * The library, like Mihon's and TachiyomiSY's: tabs (categories, or sources, statuses or
 * authors), books as a grid or list with unread counts and a continue button, filters, sort
 * orders and search. Long-press to select books to move between categories, mark read or
 * remove.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    updater: LibraryUpdater,
    repo: LibraryRepository,
    preferences: LibraryPreferences,
    modes: ReadingModes,
    onOpenBook: (String) -> Unit,
    onContinue: (String) -> Unit,
) {
    val vm: LibraryViewModel = viewModel { LibraryViewModel(repo, updater) }
    val books by vm.books.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val prefs by preferences.values.collectAsStateWithLifecycle()
    LaunchedEffect(prefs.shelf) { vm.showShelf(prefs.shelf) }
    val downloadedOnly by modes.downloadedOnly.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var selection by rememberSaveable { mutableStateOf(setOf<String>()) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showShelves by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selecting = selection.isNotEmpty()
    BackHandler(enabled = selecting) { selection = emptySet() }
    BackHandler(enabled = !selecting && searching) {
        searching = false
        query = ""
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.import(uris)
    }
    val import = { picker.launch(IMPORT_TYPES) }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    // The library chosen with the Library tab's switcher.
    val list = books?.filter { it.shelf == prefs.shelf }
    val filtering = prefs.filtering(downloadedOnly)
    val shown = remember(list, prefs, downloadedOnly, query) {
        list.orEmpty().filteredBy(prefs, downloadedOnly).matching(query).sortedFor(prefs.sort, prefs.sortAscending, prefs.randomSeed)
    }
    val tabs = remember(shown, list, categories, prefs.group) { buildTabs(shown, categories, prefs.group, all = list.orEmpty()) }
    // Drop selected books that disappeared (removed).
    LaunchedEffect(list) {
        val keys = list.orEmpty().map { it.key }.toSet()
        if (!keys.containsAll(selection)) selection = selection intersect keys
    }
    val pager = rememberPagerState { tabs.size.coerceAtLeast(1) }
    val currentTab = tabs.getOrNull(pager.currentPage.coerceAtMost(tabs.lastIndex.coerceAtLeast(0)))
    val showTabs = prefs.showCategoryTabs && tabs.size > 1
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = if (landscape) prefs.columnsLandscape else prefs.columnsPortrait

    Column(Modifier.fillMaxSize()) {
        when {
            selecting -> TopAppBar(
                title = { Text("${selection.size} selected") },
                navigationIcon = {
                    IconButton(onClick = { selection = emptySet() }) { Icon(SylphIcons.Close, contentDescription = "Cancel selection") }
                },
                actions = {
                    val pageKeys = currentTab?.books.orEmpty().map { it.key }.toSet()
                    IconButton(onClick = { selection = selection + pageKeys }) {
                        Icon(SylphIcons.SelectAll, contentDescription = "Select all")
                    }
                    IconButton(onClick = { selection = (selection - pageKeys) + (pageKeys - selection) }) {
                        Icon(SylphIcons.InvertSelection, contentDescription = "Invert selection")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                windowInsets = WindowInsets(0),
            )
            searching -> TopAppBar(
                title = { LibrarySearchField(query, onChange = { query = it }) },
                navigationIcon = {
                    IconButton(onClick = {
                        searching = false
                        query = ""
                    }) { Icon(SylphIcons.ArrowBack, contentDescription = "Close search") }
                },
                actions = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(SylphIcons.Close, contentDescription = "Clear") }
                },
                windowInsets = WindowInsets(0),
            )
            else -> TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(prefs.shelf.label)
                            // As TachiyomiSY: how many books the library holds.
                            if (prefs.showTabCounts && !list.isNullOrEmpty()) CountPill(list.size, Modifier.padding(start = 10.dp))
                        }
                        // Tabs hidden: which one this is.
                        if (!prefs.showCategoryTabs && tabs.size > 1 && currentTab != null) {
                            Text(
                                if (prefs.showTabCounts) "${currentTab.name} (${currentTab.books.size})" else currentTab.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                // The home Scaffold already pads for the status bar and cutout.
                windowInsets = WindowInsets(0),
                actions = {
                    IconButton(onClick = { searching = true }) { Icon(SylphIcons.Search, contentDescription = "Search the library") }
                    if (books.orEmpty().any { !it.isLocal }) {
                        // Pull the library down to check for new chapters (TachiyomiSY); the
                        // spinner shows while it checks.
                        if (ui.updating != null) {
                            CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                    IconButton(onClick = { showCategories = true }) { Icon(SylphIcons.Label, contentDescription = "Edit categories") }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            SylphIcons.Filter,
                            contentDescription = "Filter, sort and display",
                            tint = if (filtering) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                },
            )
        }

        if (showTabs) {
            PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage.coerceAtMost(tabs.lastIndex), edgePadding = 12.dp) {
                tabs.forEachIndexed { i, tab ->
                    Tab(
                        selected = pager.currentPage == i,
                        onClick = { scope.launch { pager.animateScrollToPage(i) } },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tab.name, maxLines = 1)
                                if (prefs.showTabCounts) CountPill(tab.books.size, Modifier.padding(start = 6.dp))
                            }
                        },
                    )
                }
            }
        }

        PullToRefreshBox(isRefreshing = ui.updating != null, onRefresh = vm::checkForNewChapters, modifier = Modifier.fillMaxSize()) {
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> EmptyLibrary(prefs.shelf, importing = ui.importing, onImport = import)
                else -> HorizontalPager(pager, modifier = Modifier.fillMaxSize(), key = { tabs.getOrNull(it)?.id ?: "none" }) { page ->
                    val tab = tabs.getOrNull(page) ?: return@HorizontalPager
                    val continueBook = if (prefs.showContinueCard && !selecting && query.isBlank()) {
                        tab.books.filter { it.lastReadAt != null }.maxByOrNull { it.lastReadAt!! }
                    } else {
                        null
                    }
                    val mode = prefs.displayMode
                    LazyVerticalGrid(
                        columns = when {
                            mode == DisplayMode.LIST -> GridCells.Fixed(1)
                            columns > 0 -> GridCells.Fixed(columns)
                            mode == DisplayMode.COMFORTABLE_GRID -> GridCells.Adaptive(112.dp)
                            else -> GridCells.Adaptive(104.dp)
                        },
                        contentPadding = if (mode == DisplayMode.LIST) {
                            PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 96.dp)
                        } else {
                            PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp)
                        },
                        horizontalArrangement = Arrangement.spacedBy(if (mode == DisplayMode.COMFORTABLE_GRID) 12.dp else 8.dp),
                        verticalArrangement = Arrangement.spacedBy(
                            when (mode) {
                                DisplayMode.LIST -> 2.dp
                                DisplayMode.COMFORTABLE_GRID -> 16.dp
                                else -> 8.dp
                            },
                        ),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (continueBook != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                ContinueCard(continueBook, onContinue = { onContinue(continueBook.key) })
                            }
                        }
                        if (tab.books.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    when {
                                        query.isNotBlank() -> "Nothing here matches \"${query.trim()}\""
                                        downloadedOnly && !filtering(prefs) -> "Nothing downloaded here. Downloaded only is on (More)."
                                        filtering -> "No books here match the filters"
                                        prefs.group == LibraryGroup.CATEGORY -> "No books in this category. Long-press books in another tab to move them here."
                                        else -> "No books here"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 32.dp, horizontal = 4.dp),
                                )
                            }
                        }
                        items(tab.books, key = { it.key }) { book ->
                            val selected = book.key in selection
                            val onClick = {
                                if (selecting) selection = if (selected) selection - book.key else selection + book.key
                                else onOpenBook(book.key)
                            }
                            val onLongClick = { selection = if (selected) selection - book.key else selection + book.key }
                            if (mode == DisplayMode.LIST) {
                                LibraryListItem(book, prefs, selected, onClick, onLongClick, onContinue = { onContinue(book.key) })
                            } else {
                                LibraryGridItem(book, mode, prefs, selected, onClick, onLongClick, onContinue = { onContinue(book.key) })
                            }
                        }
                    }
                }
            }

            if (selecting) {
                SelectionBar(
                    onMove = { showMove = true },
                    onMoveShelf = { showShelves = true },
                    onMarkRead = {
                        vm.setRead(selection, true)
                        selection = emptySet()
                    },
                    onMarkUnread = {
                        vm.setRead(selection, false)
                        selection = emptySet()
                    },
                    onDelete = { confirmDelete = true },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            } else if (!list.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = import,
                    icon = {
                        if (ui.importing) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(SylphIcons.Add, contentDescription = null)
                        }
                    },
                    text = { Text(if (ui.importing) "Adding…" else "Add files") },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                )
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
        }
    }

    if (showSettings) {
        LibrarySettingsSheet(prefs, onChange = preferences::update, downloadedOnly = downloadedOnly, onDismiss = { showSettings = false })
    }

    if (showCategories) {
        CategoriesDialog(
            categories = categories,
            onCreate = vm::createCategory,
            onRename = vm::renameCategory,
            onDelete = vm::deleteCategory,
            onMove = vm::moveCategory,
            onDismiss = { showCategories = false },
        )
    }

    if (showMove) {
        val selectedBooks = list.orEmpty().filter { it.key in selection }
        MoveToCategoriesDialog(
            categories = categories,
            initial = categories.map { it.id }.filter { id -> selectedBooks.isNotEmpty() && selectedBooks.all { id in it.categoryIds } }.toSet(),
            onEditCategories = {
                showMove = false
                showCategories = true
            },
            onConfirm = { ids ->
                vm.setCategories(selection, ids)
                showMove = false
                selection = emptySet()
            },
            onDismiss = { showMove = false },
        )
    }

    if (showShelves) {
        AlertDialog(
            onDismissRequest = { showShelves = false },
            title = { Text("Move to library") },
            text = {
                Column {
                    for (shelf in Shelf.entries) {
                        RadioRow(shelf.label, shelf == prefs.shelf) {
                            if (shelf != prefs.shelf) vm.moveTo(selection, shelf)
                            showShelves = false
                            selection = emptySet()
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showShelves = false }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        val count = selection.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (count == 1) "Remove book?" else "Remove $count books?") },
            text = { Text("The selected books and their reading history will be removed from Sylph. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(selection)
                    selection = emptySet()
                    confirmDelete = false
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Whether the user's own filters (not Downloaded only) are set. */
private fun filtering(prefs: LibraryPrefs) = prefs.filtering(downloadedOnly = false)

@Composable
private fun LibrarySearchField(value: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text("Title, author or source", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

@Composable
private fun SelectionBar(
    onMove: () -> Unit,
    onMoveShelf: () -> Unit,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 6.dp,
        modifier = modifier.padding(16.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BarAction(SylphIcons.Label, "Category", onMove)
            BarAction(SylphIcons.SwapHoriz, "Library", onMoveShelf)
            BarAction(SylphIcons.DoneAll, "Mark read", onMarkRead)
            BarAction(SylphIcons.MarkUnread, "Mark unread", onMarkUnread)
            BarAction(SylphIcons.Delete, "Remove", onDelete)
        }
    }
}

@Composable
internal fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(76.dp)) {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = label) }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = { onChange(!checked) }).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun EmptyLibrary(shelf: Shelf, importing: Boolean, onImport: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SylphLogo(Modifier.size(112.dp), showBadge = true)
        Text("No ${shelf.label.lowercase()} yet", style = MaterialTheme.typography.headlineSmall)
        Text(
            when (shelf) {
                Shelf.NOVELS -> "Add EPUB and PDF books or audiobooks (M4B, MP3) from your device, or add web novels in Browse."
                Shelf.COMICS -> "Add comics (CBZ, CBR) from your device, or add series from Mihon sources in Browse."
                Shelf.ANIME -> "Add videos (MKV, MP4, WebM) from your device, or add series from Aniyomi sources in Browse."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onImport, enabled = !importing) {
            Icon(SylphIcons.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (importing) "Adding…" else "Add files")
        }
    }
}

@Composable
private fun ContinueCard(book: LibraryBook, onContinue: () -> Unit) {
    Card(
        onClick = onContinue,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            BookCover(book.coverPath, book.title, Modifier.width(56.dp).aspectRatio(2f / 3f), corner = 6.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (book.kind == com.msy.sylph.core.model.MediaKind.ANIME || book.kind == com.msy.sylph.core.model.MediaKind.VIDEO) "Continue watching" else "Continue reading",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    book.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    progressLabel(book),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                LinearProgressIndicator(progress = { book.bookFraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            Icon(SylphIcons.Read, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

internal fun progressLabel(book: LibraryBook): String {
    val video = book.kind == com.msy.sylph.core.model.MediaKind.ANIME || book.kind == com.msy.sylph.core.model.MediaKind.VIDEO
    return if (book.started) {
        "${if (video) "Episode" else "Chapter"} ${book.progressChapter!! + 1} of ${book.chapterCount} · ${(book.bookFraction * 100).toInt()}%"
    } else {
        "${book.chapterCount} ${if (video) "episode" else "chapter"}${if (book.chapterCount == 1) "" else "s"}"
    }
}

/** Types the "Add files" picker offers (some apps label CBZ, M4B or MKV files octet-stream). */
private val IMPORT_TYPES = arrayOf(
    "application/epub+zip", "application/pdf", "application/zip", "application/x-cbz", "application/vnd.comicbook+zip",
    "application/x-cbr", "application/vnd.comicbook-rar", "application/x-rar-compressed", "application/vnd.rar",
    "audio/*", "video/*", "application/octet-stream",
)

/** A number in a soft pill, beside the library's name and its tabs (as TachiyomiSY shows them). */
@Composable
internal fun CountPill(count: Int, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = CircleShape, modifier = modifier) {
        Text(
            "$count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
