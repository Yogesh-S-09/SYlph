@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.tachiyomi.AvailableExtension
import com.msy.sylph.source.tachiyomi.ExtensionRepository
import com.msy.sylph.source.tachiyomi.InstalledExtension
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------- Extensions tab

/** Browse › Extensions for comics: Mihon extensions from the user's repositories. */
@Composable
internal fun ComicExtensionsTab(ext: TachiyomiExtensions, refreshing: Boolean, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repositories by ext.repositories.collectAsStateWithLifecycle()
    val installed by ext.installed.collectAsStateWithLifecycle()
    val available = remember(repositories) { ext.available() }
    val busy = remember { mutableStateListOf<String>() }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<InstalledExtension?>(null) }
    var removingRepo by remember { mutableStateOf<ExtensionRepository?>(null) }
    var confirm by remember { mutableStateOf<AvailableExtension?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var showNsfw by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (ext.repositories.value.any { System.currentTimeMillis() - it.refreshedAt > 6 * 60 * 60 * 1000L }) onRefresh()
    }

    fun install(e: AvailableExtension) {
        if (e.pkg in busy) return
        busy += e.pkg
        scope.launch {
            ext.install(e)
                .onSuccess { Toast.makeText(context, "${it.name} installed", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, it.message ?: "Couldn't install ${e.name}", Toast.LENGTH_LONG).show() }
            busy -= e.pkg
        }
    }

    val updates = remember(installed, repositories) { installed.mapNotNull { ext.updateFor(it) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (repositories.isEmpty()) {
            item { SectionTitle("Repositories") }
            item {
                Text(
                    "Comics come from Mihon extensions. Add the address of an extension repository you trust " +
                        "(it ends in index.min.json), then install the sources you want.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item { AddRow("Add a repository") { adding = true } }
        }
        if (updates.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Updates pending (${updates.size})", Modifier.weight(1f))
                    TextButton(onClick = { updates.forEach(::install) }) { Text("Update all") }
                }
            }
        }
        if (installed.isNotEmpty()) {
            item { SectionTitle("Installed") }
            items(installed, key = { "installed:" + it.pkg }) { e ->
                val update = remember(e, repositories) { ext.updateFor(e) }
                ExtensionRow(
                    name = e.name,
                    detail = e.error ?: listOf(e.lang, "v" + e.version, "${e.sources.size} source${if (e.sources.size == 1) "" else "s"}").filter { it.isNotBlank() }.joinToString(" · "),
                    iconUrl = available.firstOrNull { it.pkg == e.pkg }?.iconUrl,
                    nsfw = e.nsfw,
                    error = e.error != null,
                ) {
                    when {
                        e.pkg in busy -> CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                        update != null -> FilledTonalButton(onClick = { install(update) }) { Text("Update") }
                    }
                    IconButton(onClick = { removing = e }) { Icon(SylphIcons.Delete, contentDescription = "Remove ${e.name}") }
                }
            }
        }
        if (available.isNotEmpty()) {
            item { SectionTitle("Available") }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Find an extension") },
                    leadingIcon = { Icon(SylphIcons.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            item {
                Row(Modifier.fillMaxWidth().clickable { showNsfw = !showNsfw }.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = showNsfw, onCheckedChange = { showNsfw = it })
                    Text("Show 18+ extensions", style = MaterialTheme.typography.bodyMedium)
                }
            }
            val q = query.trim()
            val list = available.filter { e ->
                installed.none { it.pkg == e.pkg } && (showNsfw || !e.nsfw) &&
                    (q.isEmpty() || e.name.contains(q, true) || e.lang.equals(q, true) || e.sources.any { it.contains(q, true) })
            }
            items(list, key = { "available:" + it.pkg }) { e ->
                ExtensionRow(e.name, listOf(e.lang, "v" + e.version).joinToString(" · "), e.iconUrl, e.nsfw, false) {
                    if (e.pkg in busy) {
                        CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                    } else {
                        OutlinedButton(onClick = { confirm = e }) { Text("Install") }
                    }
                }
            }
        }
        if (repositories.isNotEmpty()) {
            item { SectionTitle("Repositories") }
            items(repositories, key = { "repo:" + it.url }) { r ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(SylphIcons.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        Text(hostOf(r.url), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            r.error?.let { "Couldn't be read: $it" } ?: "${r.extensions.size} extensions",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { removingRepo = r }) { Icon(SylphIcons.Delete, contentDescription = "Remove the repository") }
                }
            }
            item { AddRow("Add a repository") { adding = true } }
        }
        if (refreshing) item { CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp), strokeWidth = 2.dp) }
    }

    if (adding) {
        RepositoryDialog(
            onDismiss = { adding = false },
            onAdd = { url, failed ->
                scope.launch {
                    ext.addRepository(url)
                        .onSuccess { n ->
                            Toast.makeText(context, "Added: $n extensions", Toast.LENGTH_SHORT).show()
                            adding = false
                        }
                        .onFailure { failed(it.message ?: "Couldn't add the repository") }
                }
            },
        )
    }
    confirm?.let { e ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Install ${e.name}?") },
            text = {
                Text(
                    "Mihon extensions are programs that run inside Sylph with its access to the internet and its files. " +
                        "Install only extensions from repositories you trust, and respect the sites' terms and copyright.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    install(e)
                    confirm = null
                }) { Text("Install") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    removing?.let { e ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${e.name}?") },
            text = { Text("Series you added from it stay in your library, but can't be read or updated until you install it again.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { ext.uninstall(e.pkg) }
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    removingRepo?.let { r ->
        AlertDialog(
            onDismissRequest = { removingRepo = null },
            title = { Text("Remove this repository?") },
            text = { Text("${r.url}\n\nExtensions installed from it stay installed, but won't be updated.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { ext.removeRepository(r.url) }
                    removingRepo = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removingRepo = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ExtensionRow(name: String, detail: String, iconUrl: String?, nsfw: Boolean, error: Boolean, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceIcon(iconUrl, name)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (nsfw) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(4.dp), modifier = Modifier.padding(start = 6.dp)) {
                        Text("18+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

@Composable
private fun RepositoryDialog(onDismiss: () -> Unit, onAdd: (String, (String) -> Unit) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Add a Mihon repository") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = {
                    url = it
                    error = null
                },
                label = { Text("Address of index.min.json") },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(enabled = !working && url.isNotBlank(), onClick = {
                working = true
                onAdd(url.trim()) {
                    error = it
                    working = false
                }
            }) { Text(if (working) "Adding…" else "Add") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------------- Sources tab

/** Browse › Sources for comics: the installed Mihon sources by language, pinned first. */
@Composable
internal fun ComicSourcesTab(ext: TachiyomiExtensions, prefs: SourcePreferences, onOpenSource: (Long, Boolean) -> Unit, onExtensions: () -> Unit) {
    val installed by ext.installed.collectAsStateWithLifecycle()
    val pinned by prefs.pinned.collectAsStateWithLifecycle()
    val lastUsed by prefs.lastUsed.collectAsStateWithLifecycle()
    val sources = remember(installed) { installed.flatMap { it.sources }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }) }
    val pin: (CatalogueSource) -> String = { "comic:${it.id}" }
    val open: (CatalogueSource, Boolean) -> Unit = { s, latest ->
        prefs.used(pin(s))
        onOpenSource(s.id, latest)
    }

    @Composable
    fun SourceRow(s: CatalogueSource) {
        val isPinned = pin(s) in pinned
        Row(Modifier.fillMaxWidth().clickable { open(s, false) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SourceIcon(null, s.name)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(s.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sourceLanguageName(s.language), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.supportsLatest) TextButton(onClick = { open(s, true) }) { Text("Latest") }
            PinButton(isPinned, s.name) { prefs.togglePin(pin(s)) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (sources.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("No comic sources yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Install Mihon extensions in the Extensions tab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onExtensions) { Text("Extensions") }
                }
            }
        }
        sources.firstOrNull { pin(it) == lastUsed }?.let { last ->
            item { SectionTitle("Last used") }
            item(key = "last:${last.id}") { SourceRow(last) }
        }
        val pinnedSources = sources.filter { pin(it) in pinned }
        if (pinnedSources.isNotEmpty()) {
            item { SectionTitle("Pinned") }
            items(pinnedSources, key = { "pinned:${it.id}" }) { SourceRow(it) }
        }
        for ((lang, list) in sources.filter { pin(it) !in pinned }.groupBy { it.language }.toSortedMap(compareBy { sourceLanguageName(it) })) {
            item { SectionTitle(sourceLanguageName(lang)) }
            items(list, key = { "s:${it.id}" }) { SourceRow(it) }
        }
    }
}

internal fun sourceLanguageName(code: String): String = when (code) {
    "all", "mul" -> "All languages"
    "", "und" -> "Other"
    else -> java.util.Locale.forLanguageTag(code).let { it.getDisplayName(it).replaceFirstChar { c -> c.titlecase(it) } }.ifBlank { code }
}

// ---------------------------------------------------------------------- a source's lists

class ComicSourceViewModel(private val novels: TachiyomiNovels, private val sourceId: Long, latest: Boolean) : ViewModel() {
    enum class Mode { POPULAR, LATEST, SEARCH }

    data class State(
        val name: String = "",
        val supportsLatest: Boolean = true,
        val headers: Map<String, String> = emptyMap(),
        val mode: Mode = Mode.POPULAR,
        val query: String = "",
        val items: List<SManga> = emptyList(),
        val page: Int = 0,
        val loading: Boolean = true,
        val end: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State(mode = if (latest) Mode.LATEST else Mode.POPULAR))
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null
    private var source: CatalogueSource? = null

    init {
        reload()
    }

    fun show(mode: Mode, query: String = _state.value.query) {
        _state.update { it.copy(mode = mode, query = query) }
        reload()
    }

    fun reload() {
        job?.cancel()
        _state.update { it.copy(items = emptyList(), page = 0, loading = true, end = false, error = null) }
        job = viewModelScope.launch { fetch(1) }
    }

    fun more() {
        val s = _state.value
        if (s.loading || s.end) return
        _state.update { it.copy(loading = true) }
        job = viewModelScope.launch { fetch(s.page + 1) }
    }

    private suspend fun fetch(page: Int) {
        val result = runCatching {
            val s = source ?: novels.catalogue(TachiyomiNovels.sourceKey(sourceId)).also { source = it }
            _state.update {
                it.copy(name = s.name, supportsLatest = s.supportsLatest, headers = (s as? HttpSource)?.headers?.toMap().orEmpty())
            }
            val st = _state.value
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                when (st.mode) {
                    Mode.SEARCH -> s.getSearchManga(page, st.query, s.getFilterList())
                    Mode.LATEST -> s.getLatestUpdates(page)
                    Mode.POPULAR -> s.getPopularManga(page)
                }
            }
        }
        _state.update { s ->
            result.fold(
                { p ->
                    p.mangas.forEach { novels.remember(sourceId, it) }
                    val known = s.items.mapTo(HashSet()) { it.url }
                    val fresh = p.mangas.filter { it.url !in known }
                    s.copy(items = s.items + fresh, page = page, loading = false, end = !p.hasNextPage || fresh.isEmpty())
                },
                { e -> s.copy(loading = false, error = e.message ?: e.javaClass.simpleName) },
            )
        }
    }
}

/** A Mihon source's popular and latest series, and search. */
@Composable
fun ComicSourceScreen(
    novels: TachiyomiNovels,
    libraryKeys: Set<String>,
    sourceId: Long,
    latest: Boolean,
    onBack: () -> Unit,
    onOpen: (url: String, title: String, cover: String?) -> Unit,
) {
    val vm = viewModel(key = "comics:$sourceId:$latest") { ComicSourceViewModel(novels, sourceId, latest) }
    val state by vm.state.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = searching || state.mode == ComicSourceViewModel.Mode.SEARCH) {
        if (searching) searching = false else vm.show(ComicSourceViewModel.Mode.POPULAR)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search ${state.name}") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                searching = false
                                if (query.isNotBlank()) vm.show(ComicSourceViewModel.Mode.SEARCH, query.trim())
                            }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                        )
                    } else {
                        Text(if (state.mode == ComicSourceViewModel.Mode.SEARCH) "“${state.query}”" else state.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = {
                    if (!searching) IconButton(onClick = { searching = true }) { Icon(SylphIcons.Search, contentDescription = "Search") }
                },
            )
            if (state.mode != ComicSourceViewModel.Mode.SEARCH && state.supportsLatest) {
                PrimaryTabRow(selectedTabIndex = if (state.mode == ComicSourceViewModel.Mode.LATEST) 1 else 0) {
                    Tab(state.mode == ComicSourceViewModel.Mode.POPULAR, onClick = { vm.show(ComicSourceViewModel.Mode.POPULAR) }, text = { Text("Popular") })
                    Tab(state.mode == ComicSourceViewModel.Mode.LATEST, onClick = { vm.show(ComicSourceViewModel.Mode.LATEST) }, text = { Text("Latest") })
                }
            }
            when {
                state.error != null && state.items.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.error!!, textAlign = TextAlign.Center)
                    Button(onClick = vm::reload) { Text("Try again") }
                }
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(state.items, key = { _, m -> m.url }) { i, m ->
                        if (i >= state.items.size - 6) LaunchedEffect(state.items.size) { vm.more() }
                        val title = runCatching { m.title }.getOrDefault("")
                        val inLibrary = WebKeyOf(sourceId, m.url) in libraryKeys
                        Column(Modifier.clickable { onOpen(m.url, title, m.thumbnail_url) }) {
                            Box {
                                SourceCover(m.thumbnail_url, title, state.headers, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                                if (inLibrary) {
                                    Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp), modifier = Modifier.padding(4.dp)) {
                                        Text("In library", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                    }
                                }
                            }
                            Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    if (state.loading) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        }
                    }
                }
            }
        }
    }
}

/** The library key of a series from a Mihon source. */
@Suppress("FunctionName")
fun WebKeyOf(sourceId: Long, url: String) = com.msy.sylph.core.data.WebKey.of(TachiyomiNovels.sourceKey(sourceId), url)

// ---------------------------------------------------------------------- a series

class ComicEntryViewModel(private val novels: TachiyomiNovels, private val sourceId: Long, private val url: String) : ViewModel() {
    data class State(val manga: SManga? = null, val chapters: List<SChapter> = emptyList(), val loading: Boolean = true, val error: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { novels.details(TachiyomiNovels.sourceKey(sourceId), url) }
                .onSuccess { (m, c) -> _state.value = State(m, c, loading = false) }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) } }
        }
    }
}

/** A series at a Mihon source: its details and chapters, and Add to library. */
@Composable
fun ComicEntryScreen(
    web: WebNovels,
    novels: TachiyomiNovels,
    sourceId: Long,
    url: String,
    title: String,
    cover: String?,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    val vm = viewModel(key = "comic:$sourceId:$url") { ComicEntryViewModel(novels, sourceId, url) }
    val state by vm.state.collectAsStateWithLifecycle()
    val adding by web.adding.collectAsStateWithLifecycle()
    val keys by web.libraryKeys.collectAsStateWithLifecycle(emptySet())
    val key = WebKeyOf(sourceId, url)
    val addState = adding[key]
    LaunchedEffect(addState) {
        if (addState is AddState.Done) {
            web.clear(key)
            onOpenBook(key)
        }
    }
    val manga = state.manga
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(manga?.title?.takeIf { it.isNotBlank() } ?: title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        SourceCover(manga?.thumbnail_url ?: cover, title, emptyMap(), Modifier.width(112.dp).aspectRatio(2f / 3f))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(manga?.title?.takeIf { it.isNotBlank() } ?: title, style = MaterialTheme.typography.titleLarge)
                            listOfNotNull(manga?.author, manga?.artist).distinct().joinToString().takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            manga?.let { Text(statusText(it.status), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            when {
                                key in keys -> Button(onClick = { onOpenBook(key) }) { Text("Open in library") }
                                addState == AddState.Running -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Text("  Adding…")
                                }
                                else -> Button(onClick = { web.addToLibrary(TachiyomiNovels.sourceKey(sourceId), url) }, enabled = !state.loading && state.error == null) {
                                    Icon(SylphIcons.Add, contentDescription = null)
                                    Text(" Add to library")
                                }
                            }
                            (addState as? AddState.Failed)?.let { Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
                when {
                    state.loading -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    state.error != null -> item {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.error!!, textAlign = TextAlign.Center)
                            TextButton(onClick = vm::load) { Text("Try again") }
                        }
                    }
                    else -> {
                        manga?.description?.takeIf { it.isNotBlank() }?.let { d ->
                            item { Text(d, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp)) }
                        }
                        manga?.genres?.takeIf { it.isNotEmpty() }?.let { g ->
                            item { Text(g.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp)) }
                        }
                        item { SectionTitle("${state.chapters.size} chapters") }
                        items(state.chapters.take(MAX_SHOWN), key = { it.url }) { c ->
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                c.scanlator?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                        if (state.chapters.size > MAX_SHOWN) {
                            item { Text("… and ${state.chapters.size - MAX_SHOWN} more. Add the series to read them.", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
}

private fun statusText(status: Int) = when (status) {
    SManga.ONGOING -> "Ongoing"
    SManga.COMPLETED -> "Completed"
    SManga.PUBLISHING_FINISHED -> "Publishing finished"
    SManga.ON_HIATUS -> "On hiatus"
    SManga.CANCELLED -> "Cancelled"
    SManga.LICENSED -> "Licensed"
    else -> "Status unknown"
}

private const val MAX_SHOWN = 100
