package com.msy.sylph.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.lnreader.NovelItem
import com.msy.sylph.source.lnreader.PluginInfo
import com.msy.sylph.source.lnreader.SourceFilter
import com.msy.sylph.source.lnreader.toValues
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A source's lists: popular, latest, or search results, a page at a time. */
class WebSourceViewModel(private val web: WebNovels, private val sourceId: String, latest: Boolean = false) : ViewModel() {
    enum class Mode { POPULAR, LATEST, SEARCH }

    data class State(
        val info: PluginInfo? = null,
        val mode: Mode = Mode.POPULAR,
        val query: String = "",
        val novels: List<NovelItem> = emptyList(),
        val page: Int = 0,
        val loading: Boolean = true,
        val error: String? = null,
        val moreError: String? = null,
        val end: Boolean = false,
        /** The filters as the user set them (null: the source's defaults). */
        val filters: List<SourceFilter>? = null,
    )

    private val _state = MutableStateFlow(State(mode = if (latest) Mode.LATEST else Mode.POPULAR))
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    /** The list shown before a search, to go back to. */
    private var list = _state.value.mode

    init {
        reload()
    }

    fun show(mode: Mode, query: String = _state.value.query) {
        if (mode != Mode.SEARCH) list = mode
        _state.update { it.copy(mode = mode, query = query) }
        reload()
    }

    /** Back from search results to the list shown before. */
    fun endSearch() = show(list)

    fun setFilters(filters: List<SourceFilter>?) {
        _state.update { it.copy(filters = filters, mode = if (it.mode == Mode.SEARCH) list else it.mode) }
        reload()
    }

    /** Shows the lists again once the source's changed settings are saved. */
    fun settingsChanged() {
        viewModelScope.launch {
            web.settingsSaved()
            reload()
        }
    }

    fun reload() {
        job?.cancel()
        _state.update { it.copy(novels = emptyList(), page = 0, loading = true, error = null, moreError = null, end = false) }
        job = viewModelScope.launch { fetch(1) }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.end || job?.isActive == true) return
        _state.update { it.copy(loading = true, moreError = null) }
        job = viewModelScope.launch { fetch(s.page + 1) }
    }

    private suspend fun fetch(page: Int) {
        val result = runCatching {
            web.extensions.using(sourceId) { plugin ->
                _state.update { it.copy(info = plugin.info) }
                val s = _state.value
                when (s.mode) {
                    Mode.SEARCH -> plugin.search(s.query, page)
                    Mode.LATEST -> plugin.popular(page, latest = true, filters = s.filters?.toValues())
                    Mode.POPULAR -> plugin.popular(page, latest = false, filters = s.filters?.toValues())
                }
            }
        }
        _state.update { s ->
            result.fold(
                { items ->
                    val known = s.novels.mapTo(HashSet()) { it.path }
                    val fresh = items.filter { it.path !in known }
                    // A page with nothing new is the end (some sources ignore the page number).
                    s.copy(novels = s.novels + fresh, page = page, loading = false, end = fresh.isEmpty())
                },
                { e ->
                    val message = e.message ?: "The source failed"
                    if (page == 1) s.copy(loading = false, error = message) else s.copy(loading = false, moreError = message)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebSourceScreen(
    web: WebNovels,
    sourceId: String,
    onBack: () -> Unit,
    onOpenNovel: (NovelItem) -> Unit,
    onOpenSite: (url: String, title: String) -> Unit,
    /** Start on the latest updates (the "Latest" button in Browse) instead of the popular novels. */
    latest: Boolean = false,
) {
    val vm = viewModel(key = "source:$sourceId:$latest") { WebSourceViewModel(web, sourceId, latest) }
    val state by vm.state.collectAsStateWithLifecycle()
    val installed by web.extensions.installed.collectAsStateWithLifecycle()
    val meta = installed.firstOrNull { it.id == sourceId }
    val name = state.info?.name ?: meta?.name ?: sourceId
    val site = state.info?.site?.takeIf { it.isNotBlank() } ?: meta?.site
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filtering by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val libraryKeys by web.libraryKeys.collectAsStateWithLifecycle(emptySet())

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = false
        vm.show(WebSourceViewModel.Mode.SEARCH, q)
    }

    BackHandler(enabled = searching) { searching = false }
    BackHandler(enabled = !searching && state.mode == WebSourceViewModel.Mode.SEARCH) { vm.endSearch() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    if (searching) {
                        SourceSearchField(query, onChange = { query = it }, onSearch = ::search, hint = "Search $name")
                    } else {
                        Column {
                            Text(
                                if (state.mode == WebSourceViewModel.Mode.SEARCH) "“${state.query}”" else name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.mode == WebSourceViewModel.Mode.SEARCH) {
                                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            searching -> searching = false
                            state.mode == WebSourceViewModel.Mode.SEARCH -> vm.endSearch()
                            else -> onBack()
                        }
                    }) {
                        Icon(if (searching) SylphIcons.Close else SylphIcons.ArrowBack, contentDescription = if (searching) "Close search" else "Back")
                    }
                },
                actions = {
                    if (searching) {
                        IconButton(onClick = ::search) { Icon(SylphIcons.Search, contentDescription = "Search") }
                    } else {
                        IconButton(onClick = { searching = true }) { Icon(SylphIcons.Search, contentDescription = "Search") }
                        if (state.info?.filters?.isNotEmpty() == true) {
                            IconButton(onClick = { filtering = true }) { Icon(SylphIcons.Filter, contentDescription = "Filters") }
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (site != null) {
                                    DropdownMenuItem(
                                        text = { Text("Open the site") },
                                        leadingIcon = { Icon(SylphIcons.Public, contentDescription = null) },
                                        onClick = {
                                            menu = false
                                            onOpenSite(site, name)
                                        },
                                    )
                                }
                                if (state.info?.settings?.isNotEmpty() == true) {
                                    DropdownMenuItem(
                                        text = { Text("Source settings") },
                                        leadingIcon = { Icon(SylphIcons.Settings, contentDescription = null) },
                                        onClick = {
                                            menu = false
                                            showSettings = true
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Reload") },
                                    leadingIcon = { Icon(SylphIcons.Refresh, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        vm.reload()
                                    },
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            if (state.mode != WebSourceViewModel.Mode.SEARCH) {
                PrimaryTabRow(selectedTabIndex = if (state.mode == WebSourceViewModel.Mode.LATEST) 1 else 0) {
                    Tab(
                        selected = state.mode == WebSourceViewModel.Mode.POPULAR,
                        onClick = { vm.show(WebSourceViewModel.Mode.POPULAR) },
                        text = { Text("Popular") },
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Tab(
                        selected = state.mode == WebSourceViewModel.Mode.LATEST,
                        onClick = { vm.show(WebSourceViewModel.Mode.LATEST) },
                        text = { Text("Latest") },
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                state.error != null -> SourceError(
                    state.error!!,
                    onRetry = vm::reload,
                    onOpenSite = site?.let { { onOpenSite(it, name) } },
                )
                state.loading && state.novels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.novels.isEmpty() -> SourceError(if (state.mode == WebSourceViewModel.Mode.SEARCH) "Nothing found" else "This list is empty", onRetry = vm::reload, onOpenSite = null)
                else -> NovelGrid(
                    state = state,
                    headers = remember(state.info) { coverHeaders(state.info?.imageHeaders.orEmpty(), web.userAgent()) },
                    inLibrary = { libraryKeys.contains(web.keyOf(sourceId, it.path)) },
                    onOpen = onOpenNovel,
                    onMore = vm::loadMore,
                )
            }
        }
    }

    if (showSettings) {
        SourceSettingsSheet(web, sourceId, name, state.info?.settings.orEmpty()) { changed ->
            showSettings = false
            if (changed) vm.settingsChanged()
        }
    }

    if (filtering) {
        val defaults = state.info?.filters.orEmpty()
        FiltersSheet(
            filters = state.filters ?: defaults,
            onDismiss = { filtering = false },
            onReset = {
                vm.setFilters(null)
                filtering = false
            },
            onApply = {
                vm.setFilters(it)
                filtering = false
            },
        )
    }
}

@Composable
private fun NovelGrid(
    state: WebSourceViewModel.State,
    headers: Map<String, String>,
    inLibrary: (NovelItem) -> Boolean,
    onOpen: (NovelItem) -> Unit,
    onMore: () -> Unit,
) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp + bottom),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(state.novels.distinctBy { it.path }, key = { it.path }) { novel ->
            Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onOpen(novel) }) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                    SourceCover(novel.cover, novel.name, headers, Modifier.fillMaxSize())
                    if (inLibrary(novel)) {
                        Text(
                            "In library",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    novel.name,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
                )
            }
        }
        if (!state.end) {
            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (state.moreError != null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.moreError, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                            TextButton(onClick = onMore) { Text("Try again") }
                        }
                    } else {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        // Shown when the grid reaches its end: the next page.
                        LaunchedEffect(state.page) { onMore() }
                    }
                }
            }
        }
    }
}

/** A cover from a source, with the headers it needs, over the generated cover. */
@Composable
internal fun SourceCover(url: String?, title: String, headers: Map<String, String>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Box(modifier.clip(RoundedCornerShape(8.dp))) {
        BookCover(null, title, Modifier.fillMaxSize(), corner = 8.dp)
        if (url != null) {
            val request = remember(url, headers) {
                ImageRequest.Builder(context)
                    .data(url)
                    .apply { if (headers.isNotEmpty()) httpHeaders(NetworkHeaders.Builder().apply { headers.forEach { (k, v) -> set(k, v) } }.build()) }
                    .build()
            }
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun SourceSearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit, hint: String) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

/** An error, with a way into the site when it looks like a bot check or a block. */
@Composable
internal fun SourceError(message: String, onRetry: (() -> Unit)?, onOpenSite: (() -> Unit)?) {
    val blocked = looksBlocked(message)
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (blocked && onOpenSite != null) {
            Text(
                "Open the site, pass its check if it shows one, then try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onOpenSite != null) {
                if (blocked) Button(onClick = onOpenSite) { Text("Open the site") } else OutlinedButton(onClick = onOpenSite) { Text("Open the site") }
            }
            if (onRetry != null) {
                if (blocked && onOpenSite != null) OutlinedButton(onClick = onRetry) { Text("Try again") } else Button(onClick = onRetry) { Text("Try again") }
            }
        }
    }
}

private fun looksBlocked(message: String): Boolean {
    val m = message.lowercase()
    return listOf("cloudflare", "captcha", "webview", "bot", "403", "503", "blocked", "challenge", "verif").any { it in m }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FiltersSheet(
    filters: List<SourceFilter>,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
    onApply: (List<SourceFilter>) -> Unit,
) {
    var edited by remember(filters) { mutableStateOf(filters) }
    fun change(f: SourceFilter) {
        edited = edited.map { if (it.key == f.key) f else it }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onReset) { Text("Reset") }
            Box(Modifier.weight(1f))
            Button(onClick = { onApply(edited) }) { Text("Apply") }
        }
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            items(edited.size) { i ->
                val f = edited[i]
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    when (f) {
                        is SourceFilter.Switch -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(checked = f.value, onCheckedChange = { change(f.copy(value = it)) })
                        }
                        is SourceFilter.Text -> OutlinedTextField(
                            value = f.value,
                            onValueChange = { change(f.copy(value = it)) },
                            label = { Text(f.label) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        is SourceFilter.MultiText -> OutlinedTextField(
                            value = f.values.joinToString(", "),
                            onValueChange = { text -> change(f.copy(values = text.split(',').map { it.trim() }.filter { it.isNotEmpty() })) },
                            label = { Text(f.label) },
                            supportingText = { Text("Separate them with commas") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        is SourceFilter.Picker -> {
                            Text(f.label, style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (o in f.options) {
                                    FilterChip(selected = f.value == o.value, onClick = { change(f.copy(value = o.value)) }, label = { Text(o.label) })
                                }
                            }
                        }
                        is SourceFilter.Checkboxes -> {
                            Text(f.label, style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (o in f.options) {
                                    val on = o.value in f.value
                                    FilterChip(selected = on, onClick = { change(f.copy(value = if (on) f.value - o.value else f.value + o.value)) }, label = { Text(o.label) })
                                }
                            }
                        }
                        is SourceFilter.TriState -> {
                            Text(f.label, style = MaterialTheme.typography.titleSmall)
                            Text("Tap once to include, again to exclude", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (o in f.options) {
                                    val included = o.value in f.include
                                    val excluded = o.value in f.exclude
                                    FilterChip(
                                        selected = included || excluded,
                                        onClick = {
                                            change(
                                                when {
                                                    included -> f.copy(include = f.include - o.value, exclude = f.exclude + o.value)
                                                    excluded -> f.copy(exclude = f.exclude - o.value)
                                                    else -> f.copy(include = f.include + o.value)
                                                },
                                            )
                                        },
                                        label = { Text((if (excluded) "Not " else "") + o.label) },
                                        leadingIcon = when {
                                            included -> ({ Icon(SylphIcons.Check, contentDescription = "Included", Modifier.size(18.dp)) })
                                            excluded -> ({ Icon(SylphIcons.Close, contentDescription = "Excluded", Modifier.size(18.dp)) })
                                            else -> null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
