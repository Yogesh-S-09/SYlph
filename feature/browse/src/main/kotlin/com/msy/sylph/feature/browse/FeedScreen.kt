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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.opds.OpdsAuthException
import com.msy.sylph.source.opds.OpdsClient
import com.msy.sylph.source.opds.OpdsEntry
import com.msy.sylph.source.opds.OpdsFeed
import com.msy.sylph.source.opds.OpenSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One page of a catalogue: navigation entries and books, more pages as the list scrolls, and
 * search. A page that is one book in a few editions (Project Gutenberg) shows as that book.
 */
@Composable
fun FeedScreen(
    browse: Browse,
    catalogueId: String,
    url: String,
    title: String,
    onBack: () -> Unit,
    onOpenFeed: (url: String, title: String) -> Unit,
    onOpenPublication: (List<OpdsEntry>) -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
) {
    val context = LocalContext.current
    val vm = viewModel(key = url) { FeedViewModel(browse.client, url) }
    val state by vm.state.collectAsStateWithLifecycle()
    val catalogues by browse.catalogues.catalogues.collectAsStateWithLifecycle()
    val catalogue = catalogues.firstOrNull { it.id == catalogueId }
    var signingIn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val canSearch = catalogue?.searchTemplate != null || state.feed?.canSearch == true

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        scope.launch {
            val template = catalogue?.searchTemplate ?: state.feed?.let { browse.client.searchTemplate(it) }
            if (template == null) {
                Toast.makeText(context, "This catalogue can't be searched", Toast.LENGTH_SHORT).show()
                return@launch
            }
            searching = false
            onOpenFeed(OpenSearch.fill(template, q), "Search: $q")
        }
    }

    BackHandler(enabled = searching) { searching = false }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    if (searching) {
                        SearchField(query, onChange = { query = it }, onSearch = ::search, hint = "Search ${catalogue?.title ?: "the catalogue"}")
                    } else {
                        Column {
                            Text(
                                title.ifBlank { state.feed?.title.orEmpty() },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (catalogue != null && catalogue.title != title) {
                                Text(
                                    catalogue.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (searching) searching = false else onBack() }) {
                        Icon(if (searching) SylphIcons.Close else SylphIcons.ArrowBack, contentDescription = if (searching) "Close search" else "Back")
                    }
                },
                actions = {
                    if (searching) {
                        IconButton(onClick = ::search) { Icon(SylphIcons.Search, contentDescription = "Search") }
                    } else if (canSearch) {
                        IconButton(onClick = { searching = true }) { Icon(SylphIcons.Search, contentDescription = "Search") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            val feed = state.feed
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.error != null || feed == null -> FeedError(
                    state.error ?: "Couldn't load the catalogue",
                    onRetry = vm::load,
                    onSignIn = if (state.needsSignIn && catalogue != null) ({ signingIn = true }) else null,
                )
                feed.isSingleBook && (feed.entries.size > 1 || sameTitle(title, feed.entries.first().title)) -> PublicationView(
                    browse,
                    feed.entries,
                    onOpenFeed = onOpenFeed,
                    onOpenBook = onOpenBook,
                    modifier = Modifier.fillMaxSize(),
                )
                state.entries.isEmpty() -> FeedError("Nothing here", onRetry = null)
                else -> EntryList(browse, state, vm, onOpenFeed, onOpenPublication)
            }
        }
    }

    if (signingIn && catalogue != null) {
        CatalogueDialog(
            initial = catalogue,
            isNew = false,
            onDismiss = { signingIn = false },
            onSave = {
                browse.catalogues.save(it)
                signingIn = false
                vm.load()
            },
        )
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit, hint: String) {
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

@Composable
private fun FeedError(message: String, onRetry: (() -> Unit)?, onSignIn: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onSignIn != null) {
                Button(onClick = onSignIn) { Text("Sign in") }
                if (onRetry != null) OutlinedButton(onClick = onRetry) { Text("Try again") }
            } else if (onRetry != null) {
                Button(onClick = onRetry) { Text("Try again") }
            }
        }
    }
}

@Composable
private fun EntryList(
    browse: Browse,
    state: FeedViewModel.State,
    vm: FeedViewModel,
    onOpenFeed: (String, String) -> Unit,
    onOpenPublication: (List<OpdsEntry>) -> Unit,
) {
    val downloads by browse.downloads.collectAsStateWithLifecycle()
    val libraryKeys by browse.libraryKeys.collectAsStateWithLifecycle(emptySet())
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp + bottom)) {
        items(state.entries, key = { it.id }) { e ->
            when {
                e.isPublication -> PublicationRow(
                    e,
                    downloads,
                    inLibrary = browse.downloadedBook(e)?.let { it in libraryKeys } == true,
                    onClick = { onOpenPublication(listOf(e)) },
                )
                e.navigationUrl != null -> NavigationRow(e, onClick = { onOpenFeed(e.navigationUrl!!, e.title) })
                else -> NavigationRow(e, onClick = null)
            }
        }
        if (state.nextUrl != null) {
            item(key = "more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (state.moreError != null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.moreError, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                            TextButton(onClick = vm::loadMore) { Text("Try again") }
                        }
                    } else {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        // Shown when the list reaches its end: load the next page.
                        LaunchedEffect(state.nextUrl) { vm.loadMore() }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationRow(e: OpdsEntry, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            val icon = e.thumbnailUrl
            if (icon != null) RemoteIcon(icon, Modifier.size(24.dp)) else Icon(SylphIcons.Folder, contentDescription = null)
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            e.byline?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onClick != null) Icon(SylphIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PublicationRow(e: OpdsEntry, downloads: Map<String, DownloadState>, inLibrary: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteCover(e.thumbnailUrl, e.title, Modifier.width(48.dp).aspectRatio(2f / 3f), corner = 4.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            e.authors.takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val epub = e.epubs.firstOrNull()
            val running = e.epubs.firstNotNullOfOrNull { downloads[it.url] as? DownloadState.Running }
            when {
                running != null -> LinearProgressIndicator(
                    progress = { running.fraction ?: 0f },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                inLibrary -> Text("In your library", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                epub == null -> Text("No EPUB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Text(
                    listOfNotNull("EPUB", epub.length?.let(::formatSize)).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Loads one feed address, then its next pages on demand. */
internal class FeedViewModel(private val client: OpdsClient, private val url: String) : ViewModel() {
    data class State(
        val feed: OpdsFeed? = null,
        val entries: List<OpdsEntry> = emptyList(),
        val nextUrl: String? = null,
        val loading: Boolean = true,
        val error: String? = null,
        /** The server wants a user name and password that Sylph can send (Basic sign-in). */
        val needsSignIn: Boolean = false,
        val loadingMore: Boolean = false,
        val moreError: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = State(loading = true)
        viewModelScope.launch {
            _state.value = try {
                val feed = client.feed(url)
                State(feed = feed, entries = feed.entries.distinctBy { it.id }, nextUrl = feed.nextUrl, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                State(
                    loading = false,
                    error = e.message ?: "Couldn't load the catalogue",
                    needsSignIn = e is OpdsAuthException && e.unsupported == null,
                )
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val next = current.nextUrl ?: return
        if (current.loadingMore) return
        _state.update { it.copy(loadingMore = true, moreError = null) }
        viewModelScope.launch {
            try {
                val page = client.feed(next)
                _state.update { s ->
                    s.copy(
                        entries = (s.entries + page.entries).distinctBy { it.id },
                        // A server that links a page to itself would load forever.
                        nextUrl = page.nextUrl?.takeIf { it != next && it != url },
                        loadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loadingMore = false, moreError = e.message ?: "Couldn't load more") }
            }
        }
    }
}

/**
 * Whether a link's title names the book its page holds. A page of one book is shown as that
 * book when the user opened it by the book's title (Project Gutenberg's lists link every book
 * to such a page), not when it is a shelf that happens to hold one book.
 */
private fun sameTitle(a: String, b: String): Boolean {
    fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    return key(a) == key(b)
}

internal fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}
