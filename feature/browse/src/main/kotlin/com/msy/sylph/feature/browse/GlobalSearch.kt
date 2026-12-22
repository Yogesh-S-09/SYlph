@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.source.lnreader.InstalledPlugin
import com.msy.sylph.source.lnreader.NovelItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Searches every installed web source (or the pinned ones) at once, a few at a time. */
class GlobalSearchViewModel(private val web: WebNovels, private val prefs: SourcePreferences) : ViewModel() {
    /** One source's answer: null [items] while it searches. */
    data class SourceResult(
        val source: InstalledPlugin,
        val items: List<NovelItem>? = null,
        val error: String? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    data class State(val query: String = "", val results: List<SourceResult> = emptyList())

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        job?.cancel()
        val pinned = prefs.pinned.value
        val pinnedOnly = prefs.searchPinnedOnly.value
        val sources = web.extensions.installed.value
            .filter { !pinnedOnly || SourcePreferences.web(it.id) in pinned }
            .sortedWith(compareBy<InstalledPlugin> { SourcePreferences.web(it.id) !in pinned }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        _state.value = State(q, sources.map { SourceResult(it) })
        job = viewModelScope.launch {
            val permits = Semaphore(PARALLEL)
            for (source in sources) {
                launch {
                    val result = permits.withPermit {
                        runCatching {
                            web.extensions.using(source.id) { plugin ->
                                plugin.search(q, 1) to coverHeaders(plugin.info.imageHeaders, web.userAgent())
                            }
                        }
                    }
                    _state.update { s ->
                        s.copy(
                            results = s.results.map { r ->
                                if (r.source.id != source.id) {
                                    r
                                } else {
                                    result.fold(
                                        { (items, headers) -> r.copy(items = items, headers = headers) },
                                        { e -> r.copy(items = emptyList(), error = e.message ?: "The source failed") },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    private companion object {
        /** Sources asked at the same time. */
        const val PARALLEL = 3
    }
}

/**
 * Search all sources, like Mihon's global search. With [migrateFrom] (a library book's key),
 * tapping a result offers to migrate that book to it; otherwise it opens the novel.
 */
@Composable
fun GlobalSearchScreen(
    web: WebNovels,
    prefs: SourcePreferences,
    initialQuery: String,
    migrateFrom: String?,
    onBack: () -> Unit,
    onOpenNovel: (sourceId: String, NovelItem) -> Unit,
    onOpenSource: (sourceId: String) -> Unit,
    onMigrated: (MigrationState.Done) -> Unit,
) {
    val context = LocalContext.current
    val vm = viewModel(key = "global:$migrateFrom") { GlobalSearchViewModel(web, prefs) }
    val state by vm.state.collectAsStateWithLifecycle()
    val pinnedOnly by prefs.searchPinnedOnly.collectAsStateWithLifecycle()
    val libraryBooks by web.libraryBooks.collectAsStateWithLifecycle(emptyList())
    val migration by web.migration.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var hasResults by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf<Pair<InstalledPlugin, NovelItem>?>(null) }
    val from = libraryBooks.firstOrNull { it.key == migrateFrom }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val search = {
        keyboard?.hide()
        vm.search(query)
    }

    LaunchedEffect(Unit) {
        if (state.query.isEmpty()) {
            if (initialQuery.isNotBlank()) vm.search(initialQuery) else focus.requestFocus()
        }
    }
    LaunchedEffect(migration) {
        when (val m = migration) {
            is MigrationState.Done -> {
                web.migrationShown()
                onMigrated(m)
            }
            is MigrationState.Failed -> {
                Toast.makeText(context, m.message, Toast.LENGTH_LONG).show()
                web.migrationShown()
            }
            else -> Unit
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(if (migrateFrom != null) "Find it at another source" else "Search all sources", maxLines = 1) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = { IconButton(onClick = { search() }) { Icon(SylphIcons.Search, contentDescription = "Search") } },
            )
            if (from != null) {
                Text(
                    "Migrating “${from.title}”${from.sourceName?.let { " from $it" } ?: ""}. Tap the novel it continues as.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = pinnedOnly, onClick = {
                    prefs.setSearchPinnedOnly(true)
                    vm.search(query)
                }, label = { Text("Pinned") })
                FilterChip(selected = !pinnedOnly, onClick = {
                    prefs.setSearchPinnedOnly(false)
                    vm.search(query)
                }, label = { Text("All") })
                FilterChip(selected = hasResults, onClick = { hasResults = !hasResults }, label = { Text("Has results") })
            }
            val shown = state.results.filter { !hasResults || it.items == null || it.items.isNotEmpty() }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (state.query.isNotEmpty() && state.results.isEmpty()) {
                    item {
                        Text(
                            if (pinnedOnly) "No pinned sources. Pin sources in Browse, or choose All." else "No sources installed.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(shown, key = { it.source.id }) { r ->
                    SourceResults(
                        r,
                        inLibrary = { item -> libraryBooks.any { it.key == web.keyOf(r.source.id, item.path) } },
                        isFrom = { item -> web.keyOf(r.source.id, item.path) == migrateFrom },
                        onOpenSource = { onOpenSource(r.source.id) },
                        onOpen = { item ->
                            when {
                                migrateFrom == null -> onOpenNovel(r.source.id, item)
                                web.keyOf(r.source.id, item.path) == migrateFrom -> Unit
                                else -> target = r.source to item
                            }
                        },
                    )
                }
            }
        }
    }

    val pick = target
    if (pick != null && from != null) {
        MigrateDialog(
            from = from,
            toTitle = pick.second.name,
            toSource = pick.first.name,
            onDismiss = { target = null },
            onConfirm = { options, replace ->
                target = null
                web.migrate(from.key, pick.first.id, pick.second.path, pick.second.name, options, replace)
            },
        )
    }
    (migration as? MigrationState.Running)?.let { m ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Migrating") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(16.dp))
                    Text("Moving to “${m.title}”…")
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
private fun SourceResults(
    r: GlobalSearchViewModel.SourceResult,
    inLibrary: (NovelItem) -> Boolean,
    isFrom: (NovelItem) -> Boolean,
    onOpenSource: () -> Unit,
    onOpen: (NovelItem) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenSource).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceIcon(r.source.iconUrl, r.source.name, size = 28.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(r.source.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (r.source.lang.isNotBlank()) {
                    Text(r.source.lang, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(SylphIcons.ChevronRight, contentDescription = "Open ${r.source.name}")
        }
        when {
            r.items == null -> CircularProgressIndicator(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).size(24.dp), strokeWidth = 2.dp)
            r.error != null -> Text(
                r.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            r.items.isEmpty() -> Text(
                "No results",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            else -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(r.items.distinctBy { it.path }, key = { it.path }) { item ->
                    val here = isFrom(item)
                    val owned = inLibrary(item)
                    Column(Modifier.width(100.dp).clickable(enabled = !here) { onOpen(item) }) {
                        Box {
                            SourceCover(item.cover, item.name, r.headers, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                            if (here || owned) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.padding(4.dp),
                                ) {
                                    Text(
                                        if (here) "Current" else "In library",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            item.name,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp).height(36.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Mihon's migration choice: what to carry over, and Migrate (replace) or Copy (keep both). */
@Composable
internal fun MigrateDialog(
    from: LibraryBook,
    toTitle: String,
    toSource: String,
    onDismiss: () -> Unit,
    onConfirm: (LibraryRepository.MigrationOptions, replace: Boolean) -> Unit,
) {
    var chapters by rememberSaveable { mutableStateOf(true) }
    var categories by rememberSaveable { mutableStateOf(true) }
    var cover by rememberSaveable { mutableStateOf(true) }
    val options = LibraryRepository.MigrationOptions(chapters, categories, cover)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Migrate to $toSource?") },
        text = {
            Column {
                Text(
                    "“${from.title}” continues as “$toTitle”. Migrate removes the old book from the library " +
                        (if (from.isLocal) "(and its EPUB copy in Sylph)" else "(and its downloaded chapters)") +
                        "; Copy keeps both.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                OptionRow("Chapters read, bookmarks and history", chapters) { chapters = it }
                OptionRow("Categories", categories) { categories = it }
                OptionRow("Custom cover", cover) { cover = it }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onConfirm(options, false) }) { Text("Copy") }
                TextButton(onClick = { onConfirm(options, true) }) { Text("Migrate") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun OptionRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Browse › Migrate › a source: its books in the library; tap one to find it elsewhere. */
@Composable
fun MigrateSourceScreen(
    web: WebNovels,
    sourceId: String?,
    onBack: () -> Unit,
    onMigrate: (LibraryBook) -> Unit,
    /** The library being migrated from (its local files, for the Local group). */
    shelf: Shelf = Shelf.NOVELS,
) {
    val books by web.libraryBooks.collectAsStateWithLifecycle(emptyList())
    val list = remember(books, sourceId, shelf) {
        books.filter { it.sourceId == sourceId && it.shelf == shelf }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    }
    val name = if (sourceId == null) "Local files" else list.firstOrNull()?.sourceName ?: sourceId
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Column {
                        Text(if (shelf == Shelf.COMICS) "Choose a series to migrate" else "Choose a novel to migrate", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (list.isEmpty()) {
                    item { Text("No books from this source.", modifier = Modifier.padding(16.dp)) }
                }
                items(list, key = { it.key }) { b ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onMigrate(b) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BookCover(b.coverPath, b.title, Modifier.width(44.dp).aspectRatio(2f / 3f), corner = 4.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(b.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(b.authors.firstOrNull(), "${b.chapterCount} chapters").joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Icon(SylphIcons.SwapHoriz, contentDescription = "Migrate ${b.title}")
                    }
                }
            }
        }
    }
}
