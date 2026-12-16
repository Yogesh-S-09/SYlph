@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.msy.sylph.feature.library

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.UpdateItem
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class UpdatesViewModel(private val repo: LibraryRepository) : ViewModel() {
    val updates: StateFlow<List<UpdateItem>?> = repo.updates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val lastChecked: StateFlow<Long?> = repo.lastChecked.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Chapters on the device, by book (asked for the books listed). */
    private val _downloaded = MutableStateFlow<Map<String, Set<Int>>>(emptyMap())
    val downloaded: StateFlow<Map<String, Set<Int>>> = _downloaded.asStateFlow()

    /** Books downloading now (their next chapters). */
    val downloading = repo.downloads

    private val _checking = MutableStateFlow<Pair<Int, Int>?>(null)
    val checking: StateFlow<Pair<Int, Int>?> = _checking.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        // What is downloaded follows the list, and each finished download.
        viewModelScope.launch {
            combine(updates, repo.downloads.map { m -> m.mapValues { it.value.done } }.distinctUntilChanged()) { list, _ ->
                list.orEmpty().map { it.bookKey }.toSet()
            }.collect { keys -> _downloaded.value = keys.associateWith { repo.downloadedChapters(it) } }
        }
    }

    fun refresh() {
        if (_checking.value != null) return
        _checking.value = 0 to 0
        viewModelScope.launch {
            val result = repo.refreshAllOnline { done, total -> _checking.value = done to total }
            val found = result.updated.sumOf { it.second }
            _message.value = when {
                result.checked == 0 -> "Nothing in the library to check: add series from Browse"
                found == 0 && result.failed.isEmpty() -> "No new chapters"
                found == 0 -> "No new chapters. Couldn't check ${result.failed.size}: ${result.failed.first().second}"
                else -> "$found new chapter${if (found == 1) "" else "s"} in ${result.updated.size} series"
            }
            _checking.value = null
        }
    }

    fun download(items: Collection<UpdateItem>) {
        items.groupBy { it.bookKey }.forEach { (key, list) -> repo.downloadChapters(key, list.map { it.chapterIndex }) }
    }

    fun setRead(items: Collection<UpdateItem>, read: Boolean) {
        viewModelScope.launch {
            items.groupBy { it.bookKey }.forEach { (key, list) -> repo.setChaptersRead(key, list.map { it.chapterIndex }, read) }
        }
    }

    fun remove(items: Collection<UpdateItem>) {
        viewModelScope.launch { items.forEach { repo.removeUpdate(it.bookKey, it.chapterIndex) } }
    }

    fun messageShown() {
        _message.value = null
    }
}

/**
 * New chapters found by checks, as TachiyomiSY lists them: by day, unread ones marked, each
 * with a download button. Tap to read; long-press to select.
 */
@Composable
fun UpdatesScreen(
    repo: LibraryRepository,
    shelf: Shelf,
    onOpen: (bookKey: String, chapterIndex: Int) -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
) {
    val vm: UpdatesViewModel = viewModel { UpdatesViewModel(repo) }
    val all by vm.updates.collectAsStateWithLifecycle()
    val lastChecked by vm.lastChecked.collectAsStateWithLifecycle()
    val downloaded by vm.downloaded.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var selection by rememberSaveable { mutableStateOf(setOf<String>()) }
    val items = all?.filter { Shelf.of(it.kind) == shelf }
    val selected = items.orEmpty().filter { id(it) in selection }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selection.isEmpty()) {
                TopAppBar(
                    title = { Text("Updates") },
                    windowInsets = WindowInsets(0),
                    actions = {
                        val progress = checking
                        if (progress != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                                if (progress.second > 0) Text("${progress.first}/${progress.second}", style = MaterialTheme.typography.labelMedium)
                                CircularProgressIndicator(Modifier.padding(start = 8.dp).size(22.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            IconButton(onClick = vm::refresh) { Icon(SylphIcons.Refresh, contentDescription = "Check the library for new chapters") }
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("${selection.size} selected") },
                    windowInsets = WindowInsets(0),
                    navigationIcon = { IconButton(onClick = { selection = emptySet() }) { Icon(SylphIcons.Close, contentDescription = "Cancel selection") } },
                    actions = {
                        IconButton(onClick = {
                            vm.setRead(selected, true)
                            selection = emptySet()
                        }) { Icon(SylphIcons.DoneAll, contentDescription = "Mark read") }
                        IconButton(onClick = {
                            vm.setRead(selected, false)
                            selection = emptySet()
                        }) { Icon(SylphIcons.MarkUnread, contentDescription = "Mark unread") }
                        IconButton(onClick = {
                            vm.download(selected)
                            selection = emptySet()
                        }) { Icon(SylphIcons.Download, contentDescription = "Download") }
                        IconButton(onClick = {
                            vm.remove(selected)
                            selection = emptySet()
                        }) { Icon(SylphIcons.Delete, contentDescription = "Remove from updates") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            }
            when {
                items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item {
                        Text(
                            lastChecked?.let { "Library last updated: " + relativeTime(it) }
                                ?: "The library hasn't been checked for new chapters yet",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    if (items.isEmpty()) {
                        item {
                            Text(
                                "No new chapters yet. Tap ↻ to check the series in your library.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                            )
                        }
                    }
                    var lastDay: String? = null
                    for (item in items) {
                        val day = dayLabel(item.foundAt)
                        if (day != lastDay) {
                            lastDay = day
                            item(key = "day:$day") {
                                Text(
                                    day,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                )
                            }
                        }
                        item(key = id(item)) {
                            val isSelected = id(item) in selection
                            val progress = downloading[item.bookKey]
                            UpdateRow(
                                item = item,
                                selected = isSelected,
                                downloaded = downloaded[item.bookKey]?.contains(item.chapterIndex) == true,
                                downloading = progress != null,
                                onClick = {
                                    if (selection.isNotEmpty()) selection = if (isSelected) selection - id(item) else selection + id(item)
                                    else onOpen(item.bookKey, item.chapterIndex)
                                },
                                onLongClick = { selection = if (isSelected) selection - id(item) else selection + id(item) },
                                onCover = { onOpenBook(item.bookKey) },
                                onDownload = { vm.download(listOf(item)) },
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

private fun id(item: UpdateItem) = "${item.bookKey}#${item.chapterIndex}"

/** "just now" for the last minute, then "5 minutes ago", "2 hours ago"… */
private fun relativeTime(at: Long, now: Long = System.currentTimeMillis()): String =
    if (now - at < DateUtils.MINUTE_IN_MILLIS) "just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
private fun UpdateRow(
    item: UpdateItem,
    selected: Boolean,
    downloaded: Boolean,
    downloading: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCover: () -> Unit,
    onDownload: () -> Unit,
) {
    val faded = item.read && !selected
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface.copy(alpha = 0f))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(
            item.coverPath,
            item.bookTitle,
            Modifier.width(48.dp).aspectRatio(1f).combinedClickable(onClick = onCover),
            corner = 6.dp,
        )
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.bookTitle,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (faded) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!item.read) {
                    Box(Modifier.padding(end = 6.dp).size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
                Text(
                    item.chapterTitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (item.read) FontWeight.Normal else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            downloaded -> Icon(
                SylphIcons.DownloadDone,
                contentDescription = "Downloaded",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(12.dp),
            )
            downloading -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            else -> IconButton(onClick = onDownload) {
                Icon(SylphIcons.Download, contentDescription = "Download ${item.chapterTitle}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
