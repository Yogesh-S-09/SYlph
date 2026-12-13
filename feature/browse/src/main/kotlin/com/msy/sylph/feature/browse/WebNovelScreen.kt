package com.msy.sylph.feature.browse

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.lnreader.SourceNovel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A novel's page at its source, read once. */
class WebNovelViewModel(private val web: WebNovels, private val sourceId: String, private val path: String) : ViewModel() {
    data class State(val novel: SourceNovel? = null, val loading: Boolean = true, val error: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    init {
        load()
    }

    fun load() {
        job?.cancel()
        _state.value = _state.value.copy(loading = true, error = null)
        job = viewModelScope.launch {
            _state.value = runCatching { web.preview(sourceId, path) }.fold(
                { State(novel = it, loading = false) },
                { State(novel = _state.value.novel, loading = false, error = it.message ?: "The source failed") },
            )
        }
    }
}

/**
 * A novel from a source before it is in the library: its details, and "Add to library", which
 * reads its whole chapter list and opens it like any book.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WebNovelScreen(
    web: WebNovels,
    sourceId: String,
    path: String,
    name: String,
    cover: String?,
    onBack: () -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
    onOpenSite: (url: String, title: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = viewModel(key = "novel:$sourceId:$path") { WebNovelViewModel(web, sourceId, path) }
    val state by vm.state.collectAsStateWithLifecycle()
    val adding by web.adding.collectAsStateWithLifecycle()
    val libraryKeys by web.libraryKeys.collectAsStateWithLifecycle(emptySet())
    val installed by web.extensions.installed.collectAsStateWithLifecycle()
    val sourceName = installed.firstOrNull { it.id == sourceId }?.name ?: sourceId
    val headers = remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(sourceId) {
        headers.value = coverHeaders(
            runCatching { web.extensions.using(sourceId) { it.info.imageHeaders } }.getOrDefault(emptyMap()),
            web.userAgent(),
        )
    }
    val key = web.keyOf(sourceId, path)
    val inLibrary = key in libraryKeys
    val addState = adding[key]
    // Whether "Add to library" was pressed on this page (not on an earlier visit).
    var requested by rememberSaveable { mutableStateOf(false) }

    // Added: open it in the library, if it was asked for here.
    LaunchedEffect(addState) {
        when (addState) {
            is AddState.Done -> {
                web.clear(key)
                if (requested) {
                    requested = false
                    onOpenBook(addState.bookKey)
                }
            }
            is AddState.Failed -> {
                Toast.makeText(context, addState.message, Toast.LENGTH_LONG).show()
                web.clear(key)
                requested = false
            }
            else -> Unit
        }
    }

    fun openSite() {
        scope.launch {
            val url = runCatching { web.webUrl(sourceId, path) }.getOrNull()
            if (url == null) {
                Toast.makeText(context, "This novel has no web page", Toast.LENGTH_SHORT).show()
            } else {
                onOpenSite(url, state.novel?.name ?: name)
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(state.novel?.name ?: name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = ::openSite) { Icon(SylphIcons.Public, contentDescription = "Open the web page") }
                    IconButton(
                        onClick = {
                            scope.launch {
                                val page = runCatching { web.webUrl(sourceId, path) }.getOrNull() ?: return@launch
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, page)
                                context.startActivity(Intent.createChooser(send, null))
                            }
                        },
                    ) { Icon(SylphIcons.Share, contentDescription = "Share the link") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            val novel = state.novel
            val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp + bottom)) {
                item(key = "header") {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        SourceCover(novel?.cover ?: cover, novel?.name ?: name, headers.value, Modifier.width(112.dp).aspectRatio(2f / 3f))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(novel?.name ?: name, style = MaterialTheme.typography.titleLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            novel?.author?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val status = novel?.status?.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                            Text(
                                listOfNotNull(status, sourceName).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item(key = "actions") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        when {
                            inLibrary -> Button(onClick = { onOpenBook(key) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(SylphIcons.Library, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Open in library")
                            }
                            addState == AddState.Running -> Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Reading the chapter list…")
                            }
                            else -> Button(
                                onClick = {
                                    requested = true
                                    web.addToLibrary(sourceId, path, novel)
                                },
                                enabled = novel != null || state.error == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(SylphIcons.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Add to library")
                            }
                        }
                    }
                }
                when {
                    state.loading && novel == null -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                    state.error != null && novel == null -> item(key = "error") {
                        Box(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                            SourceError(state.error!!, onRetry = vm::load, onOpenSite = ::openSite)
                        }
                    }
                    novel != null -> {
                        novel.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                            item(key = "summary") { Summary(summary) }
                        }
                        if (novel.genres.isNotEmpty()) {
                            item(key = "genres") {
                                FlowRow(
                                    Modifier.padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    for (g in novel.genres) AssistChip(onClick = {}, label = { Text(g) })
                                }
                            }
                        }
                        item(key = "count") {
                            val pages = novel.totalPages ?: 1
                            Text(
                                when {
                                    pages > 1 -> "Chapters (${novel.chapters.size} on the first of $pages pages)"
                                    novel.chapters.size == 1 -> "1 chapter"
                                    else -> "${novel.chapters.size} chapters"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        // A taste of the list; the library shows all of it.
                        items(novel.chapters.take(PREVIEW_CHAPTERS), key = { "ch:" + it.path }) { c ->
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                c.releaseTime?.takeIf { it.isNotBlank() }?.let {
                                    Text(releaseDate(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        }
                        if (novel.chapters.size > PREVIEW_CHAPTERS) {
                            item(key = "more") {
                                Text(
                                    "…and ${novel.chapters.size - PREVIEW_CHAPTERS} more. Add the novel to read them.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Summary(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Text(
        text.trim(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 5,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .animateContentSize()
            .clickable { expanded = !expanded },
    )
}

private const val PREVIEW_CHAPTERS = 30

/** Sources give release times as ISO dates ("2018-10-28T21:34:43Z") or in their own words ("2 days ago"). */
internal fun releaseDate(text: String): String {
    val date = runCatching { java.time.OffsetDateTime.parse(text).toLocalDate() }.getOrNull()
        ?: runCatching { java.time.LocalDateTime.parse(text).toLocalDate() }.getOrNull()
        ?: runCatching { java.time.LocalDate.parse(text.take(10)) }.getOrNull()?.takeIf { text.length == 10 }
        ?: return text
    return date.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
}
