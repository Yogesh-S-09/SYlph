package com.msy.sylph.feature.library

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.HistoryItem
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HistoryViewModel(private val repo: LibraryRepository) : ViewModel() {
    val items: StateFlow<List<HistoryItem>?> =
        repo.history.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Removes [item]'s visit; the book's previous visit (if any) then shows instead.
     * With [wholeBook], every visit of the book goes. Read marks and progress are kept.
     */
    fun remove(item: HistoryItem, wholeBook: Boolean) {
        viewModelScope.launch {
            if (wholeBook) repo.removeBookHistory(item.bookKey) else repo.removeHistory(item.bookKey, item.chapterIndex)
        }
    }

    /** Clears the history of one library (the one shown). */
    fun clear(shelf: Shelf) {
        viewModelScope.launch { repo.clearHistory(shelf) }
    }
}

/**
 * The last chapter read or listened to of each book, newest first, grouped by day.
 * Tap to jump back in.
 */
@Composable
fun HistoryScreen(
    repo: LibraryRepository,
    onOpen: (bookKey: String, chapterIndex: Int) -> Unit,
    /** The cover opens the series' page, as in TachiyomiSY. */
    onOpenBook: (bookKey: String) -> Unit = {},
    /** The library chosen with the Library tab's switcher: only its books' history shows. */
    shelf: Shelf = Shelf.NOVELS,
) {
    val vm: HistoryViewModel = viewModel { HistoryViewModel(repo) }
    val all by vm.items.collectAsStateWithLifecycle()
    val items = all?.filter { Shelf.of(it.kind) == shelf }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<HistoryItem?>(null) }
    val context = LocalContext.current

    val list = items
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("History", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            if (!list.isNullOrEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear all") }
        }
        when {
            list == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
                Text(
                    "Chapters you read or listen to show up here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            else -> LazyColumn(Modifier.fillMaxSize()) {
                list.groupBy { dayLabel(it.visitedAt) }.forEach { (day, rows) ->
                    item(key = "day-$day") {
                        Text(
                            day,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                    items(rows, key = { it.bookKey }) { item ->
                        HistoryRow(
                            item,
                            time = DateFormat.getTimeFormat(context).format(item.visitedAt),
                            onClick = { onOpen(item.bookKey, item.chapterIndex) },
                            onCover = { onOpenBook(item.bookKey) },
                            onRemove = { confirmRemove = item },
                        )
                    }
                }
            }
        }
    }

    confirmRemove?.let { item ->
        var wholeBook by remember(item) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove from history?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Ch ${item.chapterIndex + 1} of “${item.bookTitle}” is removed from history; the chapter " +
                            "read before it shows instead. Read marks and your place in the book are kept.",
                    )
                    Row(
                        Modifier.fillMaxWidth().clickable { wholeBook = !wholeBook },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = wholeBook, onCheckedChange = { wholeBook = it })
                        Text("Reset all chapters of this book in history")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.remove(item, wholeBook)
                    confirmRemove = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("Your reading positions and read marks are kept; only this list is cleared.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clear(shelf)
                    confirmClear = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HistoryRow(item: HistoryItem, time: String, onClick: () -> Unit, onCover: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(item.coverPath, item.bookTitle, Modifier.width(44.dp).aspectRatio(2f / 3f).clickable(onClick = onCover), corner = 4.dp)
        Column(Modifier.weight(1f)) {
            Text(item.bookTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${if (item.kind == com.msy.sylph.core.model.MediaKind.ANIME || item.kind == com.msy.sylph.core.model.MediaKind.VIDEO) "Ep" else "Ch"} ${item.chapterIndex + 1} · ${item.chapterTitle}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                    when (item.mode) {
                        VisitMode.LISTEN -> SylphIcons.Listen
                        VisitMode.WATCH -> SylphIcons.Play
                        VisitMode.READ -> SylphIcons.Read
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    when (item.mode) {
                        VisitMode.LISTEN -> "Listened"
                        VisitMode.WATCH -> "Watched"
                        VisitMode.READ -> "Read"
                    } + " · $time",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onRemove) {
            Icon(SylphIcons.Delete, contentDescription = "Remove from history", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Today", "Yesterday", "3 days ago" within a week, else the date (as TachiyomiSY groups). */
internal fun dayLabel(at: Long, now: Long = System.currentTimeMillis()): String {
    val days = ((startOfDay(now) - startOfDay(at)) / DateUtils.DAY_IN_MILLIS).toInt()
    return when {
        days <= 0 -> "Today"
        days == 1 -> "Yesterday"
        days < 7 -> "$days days ago"
        else -> DateFormat.format("EEE, d MMM yyyy", at).toString()
    }
}

private fun startOfDay(at: Long): Long = java.util.Calendar.getInstance().apply {
    timeInMillis = at
    set(java.util.Calendar.HOUR_OF_DAY, 0)
    set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0)
    set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis
