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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import com.msy.sylph.source.tachiyomi.imageHeaders
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Searches the installed Mihon sources (or the pinned ones) at once, a few at a time. */
class ComicSearchViewModel(
    private val extensions: TachiyomiExtensions,
    private val novels: TachiyomiNovels,
    private val prefs: SourcePreferences,
) : ViewModel() {
    data class Result(
        val source: CatalogueSource,
        val items: List<SManga>? = null,
        val error: String? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    data class State(val query: String = "", val results: List<Result> = emptyList())

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        job?.cancel()
        val pinned = prefs.pinned.value
        val pinnedOnly = prefs.searchPinnedOnly.value
        val sources = extensions.sources()
            .filter { !pinnedOnly || pin(it) in pinned }
            .sortedWith(compareBy<CatalogueSource> { pin(it) !in pinned }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        _state.value = State(q, sources.map { Result(it, headers = it.imageHeaders()) })
        job = viewModelScope.launch {
            val permits = Semaphore(PARALLEL)
            for (source in sources) {
                launch {
                    val result = permits.withPermit {
                        runCatching { withContext(Dispatchers.IO) { source.getSearchManga(1, q, source.getFilterList()).mangas } }
                    }
                    result.getOrNull()?.forEach { novels.remember(source.id, it) }
                    _state.update { s ->
                        s.copy(
                            results = s.results.map { r ->
                                if (r.source.id != source.id) r
                                else result.fold({ r.copy(items = it) }, { e -> r.copy(items = emptyList(), error = e.message ?: e.javaClass.simpleName) })
                            },
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val PARALLEL = 3
    }
}

internal fun pin(source: CatalogueSource) = "comic:${source.id}"

/**
 * Search all comic sources, as TachiyomiSY's global search. With [migrateFrom] (a library
 * book's key), tapping a result offers to move that book to it.
 */
@Composable
fun ComicSearchScreen(
    web: WebNovels,
    extensions: TachiyomiExtensions,
    novels: TachiyomiNovels,
    prefs: SourcePreferences,
    initialQuery: String,
    migrateFrom: String?,
    onBack: () -> Unit,
    onOpen: (sourceId: Long, url: String, title: String, cover: String?) -> Unit,
    onOpenSource: (sourceId: Long) -> Unit,
    onMigrated: (MigrationState.Done) -> Unit,
) {
    val context = LocalContext.current
    val vm = viewModel(key = "comic-search:${novels.prefix}$migrateFrom") { ComicSearchViewModel(extensions, novels, prefs) }
    val state by vm.state.collectAsStateWithLifecycle()
    val pinnedOnly by prefs.searchPinnedOnly.collectAsStateWithLifecycle()
    val libraryBooks by web.libraryBooks.collectAsStateWithLifecycle(emptyList())
    val migration by web.migration.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var hasResults by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf<Pair<CatalogueSource, SManga>?>(null) }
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
                    "Migrating “${from.title}”${from.sourceName?.let { " from $it" } ?: ""}. Tap the series it continues as.",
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
                            if (pinnedOnly) "No pinned sources. Pin sources in Browse, or choose All." else "No sources installed. Install ${extensions.flavor.app} extensions in Browse › Extensions.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(shown, key = { it.source.id }) { r ->
                    ComicResults(
                        r,
                        iconUrl = extensions.iconUrlFor(r.source.id),
                        inLibrary = { m -> libraryBooks.any { it.key == novels.webKey(r.source.id, m.url) } },
                        isFrom = { m -> novels.webKey(r.source.id, m.url) == migrateFrom },
                        onOpenSource = { onOpenSource(r.source.id) },
                        onOpen = { m ->
                            val title = runCatching { m.title }.getOrDefault("")
                            when {
                                migrateFrom == null -> onOpen(r.source.id, m.url, title, m.thumbnail_url)
                                novels.webKey(r.source.id, m.url) == migrateFrom -> Unit
                                else -> target = r.source to m
                            }
                        },
                    )
                }
            }
        }
    }

    val pick = target
    if (pick != null && from != null) {
        val title = runCatching { pick.second.title }.getOrDefault("")
        MigrateDialog(
            from = from,
            toTitle = title,
            toSource = pick.first.name,
            onDismiss = { target = null },
            onConfirm = { options, replace ->
                target = null
                web.migrate(from.key, novels.keyOf(pick.first.id), pick.second.url, title, options, replace)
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
private fun ComicResults(
    r: ComicSearchViewModel.Result,
    iconUrl: String?,
    inLibrary: (SManga) -> Boolean,
    isFrom: (SManga) -> Boolean,
    onOpenSource: () -> Unit,
    onOpen: (SManga) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenSource).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceIcon(iconUrl, r.source.name, size = 28.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(r.source.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sourceLanguageName(r.source.language), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            else -> CoverRow(r.items, r.headers, inLibrary, isFrom, onOpen)
        }
    }
}

/** A horizontal row of series covers (global search results, the Feed). */
@Composable
internal fun CoverRow(
    items: List<SManga>,
    headers: Map<String, String>,
    inLibrary: (SManga) -> Boolean,
    isFrom: (SManga) -> Boolean = { false },
    onOpen: (SManga) -> Unit,
) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items.distinctBy { it.url }, key = { it.url }) { m ->
            val title = runCatching { m.title }.getOrDefault("")
            val here = isFrom(m)
            val owned = inLibrary(m)
            Column(Modifier.width(100.dp).clickable(enabled = !here) { onOpen(m) }) {
                Box {
                    SourceCover(m.thumbnail_url, title, headers, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                    if (here || owned) {
                        Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp), modifier = Modifier.padding(4.dp)) {
                            Text(
                                if (here) "Current" else "In library",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp).height(36.dp))
            }
        }
    }
}
