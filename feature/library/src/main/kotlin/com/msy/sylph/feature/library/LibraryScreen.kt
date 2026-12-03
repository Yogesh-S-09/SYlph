package com.msy.sylph.feature.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LibraryViewModel(private val repo: LibraryRepository) : ViewModel() {
    data class Ui(val importing: Boolean = false, val message: String? = null)

    val books: StateFlow<List<LibraryBook>?> =
        repo.library.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val categories: StateFlow<List<Category>> =
        repo.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    fun delete(keys: Collection<String>) {
        viewModelScope.launch { keys.forEach { repo.delete(it) } }
    }

    fun setCategories(keys: Collection<String>, categoryIds: Collection<Long>) {
        viewModelScope.launch { repo.setBookCategories(keys, categoryIds) }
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

    fun createCategory(name: String) = launchRepo { repo.createCategory(name) }
    fun renameCategory(id: Long, name: String) = launchRepo { repo.renameCategory(id, name) }
    fun deleteCategory(id: Long) = launchRepo { repo.deleteCategory(id) }
    fun moveCategory(id: Long, by: Int) = launchRepo { repo.moveCategory(id, by) }

    private fun launchRepo(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun messageShown() = _ui.update { it.copy(message = null) }
}

/** One library tab: a category, or the default one (id null) for uncategorised books. */
private data class LibraryTab(val id: Long?, val name: String, val books: List<LibraryBook>)

/**
 * The library, like Mihon's: one tab per category (books in no category are under
 * "Default"), covers with unread counts and a continue button, long-press to select
 * several books to move between categories, mark read or remove.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    repo: LibraryRepository,
    preferences: LibraryPreferences,
    onOpenBook: (String) -> Unit,
    onContinue: (String) -> Unit,
) {
    val vm: LibraryViewModel = viewModel { LibraryViewModel(repo) }
    val books by vm.books.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val prefs by preferences.values.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var selection by rememberSaveable { mutableStateOf(setOf<String>()) }
    var showDisplay by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selecting = selection.isNotEmpty()
    BackHandler(enabled = selecting) { selection = emptySet() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.import(uris)
    }
    val import = { picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    val list = books
    val tabs = remember(list, categories) { buildTabs(list.orEmpty(), categories) }
    // Drop selected books that disappeared (removed).
    LaunchedEffect(list) {
        val keys = list.orEmpty().map { it.key }.toSet()
        if (!keys.containsAll(selection)) selection = selection intersect keys
    }
    val pager = rememberPagerState { tabs.size.coerceAtLeast(1) }
    val currentTab = tabs.getOrNull(pager.currentPage.coerceAtMost(tabs.lastIndex.coerceAtLeast(0)))

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            TopAppBar(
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
        } else {
            TopAppBar(
                title = { Text("Library") },
                // The home Scaffold already pads for the status bar and cutout.
                windowInsets = WindowInsets(0),
                actions = {
                    IconButton(onClick = { showCategories = true }) { Icon(SylphIcons.Label, contentDescription = "Edit categories") }
                    IconButton(onClick = { showDisplay = true }) { Icon(SylphIcons.Filter, contentDescription = "Display options") }
                },
            )
        }

        if (tabs.size > 1) {
            PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage.coerceAtMost(tabs.lastIndex), edgePadding = 12.dp) {
                tabs.forEachIndexed { i, tab ->
                    Tab(
                        selected = pager.currentPage == i,
                        onClick = { scope.launch { pager.animateScrollToPage(i) } },
                        text = { Text("${tab.name} (${tab.books.size})", maxLines = 1) },
                    )
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> EmptyLibrary(importing = ui.importing, onImport = import)
                else -> HorizontalPager(pager, modifier = Modifier.fillMaxSize(), key = { tabs.getOrNull(it)?.id ?: -1L }) { page ->
                    val tab = tabs.getOrNull(page) ?: return@HorizontalPager
                    val continueBook = if (prefs.showContinueCard && !selecting) {
                        tab.books.filter { it.lastReadAt != null }.maxByOrNull { it.lastReadAt!! }
                    } else {
                        null
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(112.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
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
                                    "No books in this category. Long-press books in another tab to move them here.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 32.dp),
                                )
                            }
                        }
                        items(tab.books, key = { it.key }) { book ->
                            val selected = book.key in selection
                            BookTile(
                                book = book,
                                prefs = prefs,
                                selected = selected,
                                onClick = {
                                    if (selecting) selection = if (selected) selection - book.key else selection + book.key
                                    else onOpenBook(book.key)
                                },
                                onLongClick = { selection = if (selected) selection - book.key else selection + book.key },
                                onContinue = { onContinue(book.key) },
                            )
                        }
                    }
                }
            }

            if (selecting) {
                SelectionBar(
                    onMove = { showMove = true },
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
                    text = { Text(if (ui.importing) "Adding…" else "Add EPUBs") },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                )
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
        }
    }

    if (showDisplay) {
        ModalBottomSheet(onDismissRequest = { showDisplay = false }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
                Text("Display", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
                CheckRow("Unread chapter count", prefs.showUnreadBadge) { v -> preferences.update { it.copy(showUnreadBadge = v) } }
                CheckRow("Continue button on covers", prefs.showContinueButton) { v -> preferences.update { it.copy(showContinueButton = v) } }
                CheckRow("\"Continue reading\" card", prefs.showContinueCard) { v -> preferences.update { it.copy(showContinueCard = v) } }
            }
        }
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

private fun buildTabs(books: List<LibraryBook>, categories: List<Category>): List<LibraryTab> {
    if (categories.isEmpty()) return listOf(LibraryTab(null, "Default", books))
    val ids = categories.map { it.id }.toSet()
    val uncategorized = books.filter { b -> b.categoryIds.none { it in ids } }
    return buildList {
        if (uncategorized.isNotEmpty()) add(LibraryTab(null, "Default", uncategorized))
        categories.forEach { c -> add(LibraryTab(c.id, c.name, books.filter { c.id in it.categoryIds })) }
    }
}

@Composable
private fun SelectionBar(
    onMove: () -> Unit,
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
private fun EmptyLibrary(importing: Boolean, onImport: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SylphLogo(Modifier.size(112.dp), showBadge = true)
        Text("Your library is empty", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Add EPUB files from your device. You can pick several at once.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onImport, enabled = !importing) {
            Icon(SylphIcons.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (importing) "Adding…" else "Add EPUBs")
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
                    "Continue reading",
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookTile(
    book: LibraryBook,
    prefs: LibraryPrefs,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onContinue: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")) {
        Box {
            BookCover(
                book.coverPath,
                book.title,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier),
            )
            if (selected) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                    shape = shape,
                    modifier = Modifier.matchParentSize(),
                ) {}
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape, modifier = Modifier.matchParentSize()) {}
                    Icon(SylphIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                }
            }
            if (prefs.showUnreadBadge && book.unreadCount > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                ) {
                    Text(
                        "${book.unreadCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (book.started) {
                LinearProgressIndicator(
                    progress = { book.bookFraction },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp).height(4.dp),
                )
            }
            if (prefs.showContinueButton && !selected) {
                FilledIconButton(
                    onClick = onContinue,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(start = 6.dp, end = 6.dp, bottom = 14.dp).size(32.dp),
                ) {
                    Icon(SylphIcons.Play, contentDescription = "Continue ${book.title}", modifier = Modifier.size(18.dp))
                }
            }
        }
        Text(
            book.title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            if (book.started) "Ch ${book.progressChapter!! + 1} of ${book.chapterCount}" else "${book.chapterCount} chapters · new",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun progressLabel(book: LibraryBook): String =
    if (book.started) {
        "Chapter ${book.progressChapter!! + 1} of ${book.chapterCount} · ${(book.bookFraction * 100).toInt()}%"
    } else {
        "${book.chapterCount} chapters"
    }
