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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.msy.sylph.source.tachiyomi.ExtensionFlavor
import com.msy.sylph.source.tachiyomi.InstalledExtension
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import com.msy.sylph.source.tachiyomi.imageHeaders
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------- Extensions tab

/** Browse › Extensions for comics: Mihon extensions from the user's repositories. */
@Composable
internal fun ComicExtensionsTab(
    ext: TachiyomiExtensions,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    /** Languages whose extensions show (the ⋮ menu's Languages). */
    languages: Set<String> = setOf(SourcePreferences.ALL_LANGUAGES),
    /** Opens a source's settings (Mihon's ConfigurableSource). */
    onSettings: (Long) -> Unit = {},
) {
    var picking by remember { mutableStateOf<InstalledExtension?>(null) }
    picking?.let { e ->
        SettingsSourcePicker(e, onPick = {
            picking = null
            onSettings(it)
        }, onDismiss = { picking = null })
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repositories by ext.repositories.collectAsStateWithLifecycle()
    val installed by ext.installed.collectAsStateWithLifecycle()
    val available = remember(repositories) { ext.available() }
    val busy = remember { mutableStateListOf<String>() }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<InstalledExtension?>(null) }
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

    val updates = remember(installed, repositories) { installed.mapNotNull { e -> ext.updateFor(e)?.let { e to it } } }
    // As TachiyomiSY: one search for every group (updates, installed, available).
    val q = query.trim()
    fun matches(name: String, lang: String, sources: List<String>) =
        q.isEmpty() || name.contains(q, true) || lang.equals(q, true) || sources.any { it.contains(q, true) }
    val shownUpdates = updates.filter { (e, _) -> matches(e.name, e.lang, e.sources.map { it.name }) }
    val updating = updates.mapTo(HashSet()) { it.first.pkg }
    val shownInstalled = installed.filter { it.pkg !in updating && matches(it.name, it.lang, it.sources.map { s -> s.name }) }
    val byLanguage = remember(available, installed, q, showNsfw, languages) {
        available.filter { e ->
            installed.none { it.pkg == e.pkg } && (showNsfw || !e.nsfw) &&
                SourcePreferences.languageKey(e.lang) in languages && matches(e.name, e.lang, e.sources)
        }.groupBy { it.lang }.toList().sortedWith(compareBy({ it.first != "all" }, { languageLabel(it.first) }))
    }
    var collapsed by rememberSaveable { mutableStateOf(listOf<String>()) }

    Column(Modifier.fillMaxSize()) {
        if (installed.isNotEmpty() || available.isNotEmpty()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search extensions") },
                leadingIcon = { Icon(SylphIcons.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) { Icon(SylphIcons.Close, contentDescription = "Clear") } }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (repositories.isEmpty()) {
                item { SectionTitle("Repositories") }
                item {
                    Text(
                        if (ext.flavor == ExtensionFlavor.ANIYOMI) {
                            "Anime come from Aniyomi extensions. Add the address of an Aniyomi extension repository you trust " +
                                "(it ends in index.min.json), then install the sources you want. Episodes play in Sylph's player."
                        } else {
                            "Comics come from Mihon extensions. Add the address of an extension repository you trust " +
                                "(it ends in index.min.json) or a Paperback 0.8 one (versioning.json), then install the sources you want."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                item { AddRow("Add a repository") { adding = true } }
            }
            if (shownUpdates.isNotEmpty()) {
                item(key = "h:updates") {
                    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("Updates pending (${shownUpdates.size})", Modifier.weight(1f))
                        TextButton(onClick = { shownUpdates.forEach { install(it.second) } }) { Text("Update all") }
                    }
                }
                items(shownUpdates, key = { "update:" + it.first.pkg }) { (e, update) ->
                    ExtensionRow(
                        name = e.name,
                        detail = listOf(e.lang, "v" + e.version + " → v" + update.version, kindOf(e.pkg)).filter { it.isNotBlank() }.joinToString(" · "),
                        iconUrl = e.iconUrl ?: update.iconUrl,
                        nsfw = e.nsfw,
                        error = false,
                    ) {
                        if (e.pkg in busy) {
                            CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                        } else {
                            FilledTonalButton(onClick = { install(update) }) { Text("Update") }
                        }
                    }
                }
            }
            if (shownInstalled.isNotEmpty()) {
                item(key = "h:installed") { SectionTitle("Installed") }
                items(shownInstalled, key = { "installed:" + it.pkg }) { e ->
                    ExtensionRow(
                        name = e.name,
                        detail = e.error ?: listOf(e.lang, "v" + e.version, "${e.sources.size} source${if (e.sources.size == 1) "" else "s"}", kindOf(e.pkg)).filter { it.isNotBlank() }.joinToString(" · "),
                        iconUrl = e.iconUrl ?: available.firstOrNull { it.pkg == e.pkg }?.iconUrl,
                        nsfw = e.nsfw,
                        error = e.error != null,
                    ) {
                        if (e.pkg in busy) CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                        val configurable = e.sources.filterIsInstance<ConfigurableSource>()
                        if (configurable.isNotEmpty()) {
                            IconButton(onClick = { if (configurable.size == 1) onSettings(configurable[0].id) else picking = e }) {
                                Icon(SylphIcons.Settings, contentDescription = "Settings of ${e.name}")
                            }
                        }
                        IconButton(onClick = { removing = e }) { Icon(SylphIcons.Delete, contentDescription = "Remove ${e.name}") }
                    }
                }
            }
            if (available.isNotEmpty()) {
                item(key = "h:available") { SectionTitle("Available") }
                item(key = "nsfw") {
                    Row(Modifier.fillMaxWidth().clickable { showNsfw = !showNsfw }.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = showNsfw, onCheckedChange = { showNsfw = it })
                        Text("Show 18+ extensions", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                // By language, each group folding away (TachiyomiSY's list).
                for ((lang, list) in byLanguage) {
                    val open = lang !in collapsed || q.isNotEmpty()
                    item(key = "lang:$lang") {
                        Row(
                            Modifier.fillMaxWidth().clickable { collapsed = if (lang in collapsed) collapsed - lang else collapsed + lang }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(languageLabel(lang), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                            Text("${list.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Icon(if (open) SylphIcons.ArrowUp else SylphIcons.ArrowDown, contentDescription = if (open) "Collapse" else "Expand", modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    if (open) {
                        items(list, key = { "available:" + it.pkg }) { e ->
                            ExtensionRow(e.name, listOf("v" + e.version, kindOf(e.pkg)).filter { it.isNotBlank() }.joinToString(" · "), e.iconUrl, e.nsfw, false) {
                                if (e.pkg in busy) {
                                    CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                                } else {
                                    OutlinedButton(onClick = { confirm = e }) { Text("Install") }
                                }
                            }
                        }
                    }
                }
            }
            if (refreshing) item { CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp), strokeWidth = 2.dp) }
        }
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
                    if (kindOf(e.pkg).isNotEmpty()) {
                        "Paperback sources are scripts that run in Sylph's JavaScript sandbox: they can reach the internet, not your files. " +
                            "Install only sources from repositories you trust, and respect the sites' terms and copyright."
                    } else {
                        "${ext.flavor.app} extensions are programs that run inside Sylph with its access to the internet and its files. " +
                            "Install only extensions from repositories you trust, and respect the sites' terms and copyright."
                    },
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
internal fun RepositoryDialog(onDismiss: () -> Unit, onAdd: (String, (String) -> Unit) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Add a repository") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = {
                    url = it
                    error = null
                },
                label = { Text("index.min.json or versioning.json address") },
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
internal fun ComicSourcesTab(
    ext: TachiyomiExtensions,
    prefs: SourcePreferences,
    onOpenSource: (Long, Boolean) -> Unit,
    onExtensions: () -> Unit,
    onSettings: (Long) -> Unit = {},
) {
    val installed by ext.installed.collectAsStateWithLifecycle()
    val pinned by prefs.pinned.collectAsStateWithLifecycle()
    val lastUsed by prefs.lastUsed.collectAsStateWithLifecycle()
    val languages by prefs.comicLanguages.collectAsStateWithLifecycle()
    val sources = remember(installed, languages, pinned) {
        installed.flatMap { it.sources }
            .filter { pin(it) in pinned || SourcePreferences.languageKey(it.language) in languages }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
    val pin: (CatalogueSource) -> String = { "comic:${it.id}" }
    val open: (CatalogueSource, Boolean) -> Unit = { s, latest ->
        prefs.used(pin(s))
        onOpenSource(s.id, latest)
    }

    @Composable
    fun SourceRow(s: CatalogueSource) {
        val isPinned = pin(s) in pinned
        Row(Modifier.fillMaxWidth().clickable { open(s, false) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SourceIcon(ext.iconUrlFor(s.id), s.name)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(s.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sourceLanguageName(s.language), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.supportsLatest) TextButton(onClick = { open(s, true) }) { Text("Latest") }
            if (s is ConfigurableSource) {
                IconButton(onClick = { onSettings(s.id) }) { Icon(SylphIcons.Settings, contentDescription = "Settings of ${s.name}") }
            }
            PinButton(isPinned, s.name) { prefs.togglePin(pin(s)) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (sources.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (ext.flavor == ExtensionFlavor.ANIYOMI) "No anime sources yet" else "No comic sources yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Install ${ext.flavor.app} extensions in the Extensions tab.",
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
        /** The source has search filters. */
        val hasFilters: Boolean = false,
        /** Bumped when a filter changes (the filter objects aren't observable). */
        val filtersVersion: Int = 0,
    )

    private val _state = MutableStateFlow(State(mode = if (latest) Mode.LATEST else Mode.POPULAR))
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null
    private var source: CatalogueSource? = null

    /** The source's filters as the user set them (searches use them). */
    var filters: FilterList? = null
        private set

    fun filtersChanged() = _state.update { it.copy(filtersVersion = it.filtersVersion + 1) }

    /** Lists what the filters choose (with the search words, if any), as Mihon's Filter button does. */
    fun applyFilters() = show(Mode.SEARCH, _state.value.query)

    fun resetFilters() {
        filters = source?.getFilterList()
        filtersChanged()
    }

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
            val s = source ?: novels.catalogue(novels.keyOf(sourceId)).also { source = it }
            if (filters == null) filters = runCatching { s.getFilterList() }.getOrDefault(FilterList())
            _state.update {
                it.copy(
                    name = s.name,
                    supportsLatest = s.supportsLatest,
                    headers = s.imageHeaders(),
                    hasFilters = filters.orEmpty().isNotEmpty(),
                )
            }
            val st = _state.value
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                when (st.mode) {
                    Mode.SEARCH -> s.getSearchManga(page, st.query, filters ?: s.getFilterList())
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
                    // Some sources (Comick) repeat a series within a page: list it once.
                    val fresh = p.mangas.filter { it.url !in known }.distinctBy { it.url }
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
    /** Opens the source's site in the app's WebView (Cloudflare checks, sign-ins). */
    onWebView: ((url: String, title: String) -> Unit)? = null,
) {
    val vm = viewModel(key = "comics:${novels.prefix}$sourceId:$latest") { ComicSourceViewModel(novels, sourceId, latest) }
    val state by vm.state.collectAsStateWithLifecycle()
    val site = remember(sourceId) { novels.siteUrl(sourceId) }
    val openSite: (() -> Unit)? = if (onWebView != null && site != null) { { onWebView(site, state.name) } } else null
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filtering by remember { mutableStateOf(false) }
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
                        Text(
                            when {
                                state.mode != ComicSourceViewModel.Mode.SEARCH -> state.name
                                state.query.isBlank() -> "${state.name} · filtered"
                                else -> "“${state.query}”"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = {
                    if (!searching) IconButton(onClick = { searching = true }) { Icon(SylphIcons.Search, contentDescription = "Search") }
                    if (!searching && state.hasFilters) {
                        IconButton(onClick = { filtering = true }) { Icon(SylphIcons.Filter, contentDescription = "Filters") }
                    }
                    if (!searching && openSite != null) {
                        IconButton(onClick = openSite) { Icon(SylphIcons.Public, contentDescription = "Open in WebView") }
                    }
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
                    // A bot check (Cloudflare) is passed in the WebView, then the source works again.
                    if (openSite != null) OutlinedButton(onClick = openSite) { Text("Open in WebView") }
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
                        val inLibrary = novels.webKey(sourceId, m.url) in libraryKeys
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

    val filters = vm.filters
    if (filtering && filters != null) {
        ComicFilterSheet(
            filters = filters,
            version = state.filtersVersion,
            onChanged = vm::filtersChanged,
            onReset = vm::resetFilters,
            onApply = {
                filtering = false
                vm.show(ComicSourceViewModel.Mode.SEARCH, query.trim())
            },
            onDismiss = { filtering = false },
        )
    }
}


// ---------------------------------------------------------------------- a series

/**
 * A series at a Mihon source: its details and chapters are fetched and kept outside the
 * library, then the normal series page opens (read it, or add it with the heart), as in
 * TachiyomiSY.
 */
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
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        runCatching { web.openBrowsed(novels.keyOf(sourceId), url) }
            .onSuccess(onOpenBook)
            .onFailure { error = it.message ?: it.javaClass.simpleName }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
            )
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SourceCover(cover, title, emptyMap(), Modifier.width(140.dp).aspectRatio(2f / 3f))
                val e = error
                if (e == null) {
                    CircularProgressIndicator()
                } else {
                    Text(e, textAlign = TextAlign.Center)
                    Button(onClick = { attempt++ }) { Text("Try again") }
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

/** An extension with several configurable sources (one per language): which one to set up. */
@Composable
private fun SettingsSourcePicker(e: InstalledExtension, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings of ${e.name}") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(e.sources.filterIsInstance<ConfigurableSource>(), key = { it.id }) { s ->
                    Text(
                        "${s.name} (${sourceLanguageName(s.language)})",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(s.id) }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "Paperback" for Paperback sources (Mihon extensions need no label). */
private fun kindOf(pkg: String) = if (pkg.startsWith("paperback.")) "Paperback" else ""

/** A language as the extension lists name it: "All languages" for multi-language ones. */
private fun languageLabel(code: String): String = when (code) {
    "all", "" -> "All languages"
    "other" -> "Other"
    else -> java.util.Locale.forLanguageTag(code).let { l -> l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }.ifBlank { code } }
}
