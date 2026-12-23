package com.msy.sylph.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import com.msy.sylph.source.tachiyomi.imageHeaders
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** The Feed's rows: each source's first page, loaded a few at a time. */
class ComicFeedViewModel(private val extensions: TachiyomiExtensions, private val novels: TachiyomiNovels) : ViewModel() {
    data class Row(val items: List<SManga>? = null, val error: String? = null, val headers: Map<String, String> = emptyMap())

    private val _rows = MutableStateFlow<Map<FeedEntry, Row>>(emptyMap())
    val rows: StateFlow<Map<FeedEntry, Row>> = _rows.asStateFlow()
    private val permits = Semaphore(PARALLEL)

    /** Loads the rows of [entries] not loaded yet (or all, to refresh). */
    fun load(entries: List<FeedEntry>, refresh: Boolean = false) {
        val wanted = if (refresh) entries else entries.filter { it !in _rows.value }
        if (refresh) _rows.value = emptyMap()
        for (entry in wanted) {
            _rows.update { it + (entry to Row()) }
            viewModelScope.launch {
                val source = extensions.source(entry.sourceId)
                val result = permits.withPermit {
                    runCatching {
                        source ?: error("This source isn't installed")
                        withContext(Dispatchers.IO) { if (entry.latest) source.getLatestUpdates(1) else source.getPopularManga(1) }.mangas
                    }
                }
                result.getOrNull()?.forEach { novels.remember(entry.sourceId, it) }
                val headers = source?.imageHeaders().orEmpty()
                _rows.update { m ->
                    m + (entry to result.fold({ Row(it, headers = headers) }, { e -> Row(emptyList(), e.message ?: e.javaClass.simpleName, headers) }))
                }
            }
        }
    }

    private companion object {
        const val PARALLEL = 2
    }
}

/** Browse › Feed, as in TachiyomiSY: the newest series of the sources you chose, one row each. */
@Composable
internal fun ComicFeedTab(
    extensions: TachiyomiExtensions,
    novels: TachiyomiNovels,
    prefs: SourcePreferences,
    libraryKeys: Set<String>,
    onOpenSource: (Long, Boolean) -> Unit,
    onOpen: (sourceId: Long, url: String, title: String, cover: String?) -> Unit,
    onAdd: () -> Unit,
) {
    val vm = viewModel(key = "comic-feed:${novels.prefix}") { ComicFeedViewModel(extensions, novels) }
    val feed by prefs.feed.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val installed by extensions.installed.collectAsStateWithLifecycle()
    LaunchedEffect(feed, installed) { vm.load(feed) }
    if (feed.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Your feed is empty", style = MaterialTheme.typography.titleMedium)
            Text(
                "Add sources to see their newest series here, all on one page.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onAdd) { Text("Add a source") }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(feed, key = { "${it.sourceId}:${it.latest}" }) { entry ->
            val source = extensions.source(entry.sourceId)
            val row = rows[entry]
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenSource(entry.sourceId, entry.latest) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SourceIcon(extensions.iconUrlFor(entry.sourceId), source?.name ?: "?", size = 32.dp)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(source?.name ?: "Source not installed", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(source?.language?.let(::sourceLanguageName), if (entry.latest) "Latest" else "Popular").joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { prefs.removeFeed(entry) }) { Icon(SylphIcons.Close, contentDescription = "Remove from the feed") }
                    Icon(SylphIcons.ChevronRight, contentDescription = "Open the source", modifier = Modifier.padding(end = 8.dp))
                }
                when {
                    row?.items == null -> CircularProgressIndicator(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).size(24.dp), strokeWidth = 2.dp)
                    row.error != null -> Text(row.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp), maxLines = 2)
                    row.items.isEmpty() -> Text("Nothing here", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                    else -> CoverRow(
                        row.items,
                        row.headers,
                        inLibrary = { novels.webKey(entry.sourceId, it.url) in libraryKeys },
                        onOpen = { m -> onOpen(entry.sourceId, m.url, runCatching { m.title }.getOrDefault(""), m.thumbnail_url) },
                    )
                }
            }
        }
    }
}

/** Picks a source (and Latest or Popular) to add to the Feed. */
@Composable
internal fun AddFeedDialog(sources: List<CatalogueSource>, onAdd: (FeedEntry) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf<CatalogueSource?>(null) }
    var latest by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to the feed") },
        text = {
            Column {
                if (sources.isEmpty()) Text("Install extensions first, in Browse › Extensions.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = latest, onClick = { latest = true }, label = { Text("Latest") }, enabled = chosen?.supportsLatest != false)
                    FilterChip(selected = !latest, onClick = { latest = false }, label = { Text("Popular") })
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(sources, key = { it.id }) { s ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                chosen = s
                                if (!s.supportsLatest) latest = false
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = chosen?.id == s.id, onClick = {
                                chosen = s
                                if (!s.supportsLatest) latest = false
                            })
                            Text("${s.name} (${sourceLanguageName(s.language)})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen != null, onClick = {
                chosen?.let { onAdd(FeedEntry(it.id, latest && it.supportsLatest)) }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
