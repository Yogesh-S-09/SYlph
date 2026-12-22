package com.msy.sylph.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.LibraryUpdater
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import kotlinx.coroutines.launch

/**
 * More › Library update errors, as Anikku's: the series the last updates couldn't check, and
 * the series whose source's extension isn't installed (after a restore, say), grouped by what
 * went wrong. Tap one for its page; long-press to select, then migrate it to
 * another source or clear the errors. The bar jumps between groups.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UpdateErrorsScreen(
    repo: LibraryRepository,
    updater: LibraryUpdater,
    onOpenBook: (String) -> Unit,
    onMigrate: ((key: String, title: String) -> Unit)?,
    /** Opens a series' source site in the WebView (pass a bot check), if it has one. */
    onWebView: ((key: String) -> Unit)? = null,
) {
    val errors by updater.allErrors.collectAsStateWithLifecycle(emptyList())
    val books by repo.library.collectAsStateWithLifecycle(emptyList())
    val covers = remember(books) { books.associate { it.key to it.coverPath } }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    val groups = remember(errors) { errors.groupBy { it.message }.toList().sortedByDescending { it.second.size } }
    // Where each group's header sits in the list, for the bar's jumps.
    val headers = remember(groups) {
        var at = 0
        groups.map { (_, rows) -> at.also { at += rows.size + 1 } }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        if (errors.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No errors. Series a library update couldn't check, and series whose extension isn't installed, show here.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(32.dp))
            }
        } else {
            LazyColumn(state = list, modifier = Modifier.weight(1f)) {
                for ((message, rows) in groups) {
                    item(key = "h:$message") {
                        Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(message, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Badge { Text("${rows.size}") }
                            // A failed update: check the site in the WebView, then try these again.
                            if (!message.startsWith("Extension not installed")) {
                                if (onWebView != null) {
                                    IconButton(onClick = { onWebView(rows.first().key) }) { Icon(SylphIcons.Public, contentDescription = "Open the site in WebView") }
                                }
                                IconButton(onClick = { updater.start(keys = rows.mapTo(HashSet()) { it.key }) }) {
                                    Icon(SylphIcons.Refresh, contentDescription = "Retry these")
                                }
                            }
                        }
                    }
                    items(rows, key = { "e:${it.key}" }) { e ->
                        val selected = e.key in selection
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                                .combinedClickable(
                                    onClick = {
                                        if (selection.isEmpty()) onOpenBook(e.key) else selection = if (selected) selection - e.key else selection + e.key
                                    },
                                    onLongClick = { selection = if (selected) selection - e.key else selection + e.key },
                                )
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BookCover(covers[e.key], e.title, Modifier.width(52.dp).aspectRatio(2f / 3f), corner = 4.dp)
                            Column(Modifier.weight(1f)) {
                                Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(e.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalArrangement = Arrangement.SpaceEvenly) {
                fun jump(to: Int) = scope.launch { list.animateScrollToItem(to.coerceAtLeast(0)) }
                val here = list.firstVisibleItemIndex
                IconButton(onClick = { jump(0) }, enabled = errors.isNotEmpty()) { Icon(SylphIcons.ArrowUp, contentDescription = "Scroll to top") }
                IconButton(onClick = { jump(headers.lastOrNull { it < here } ?: 0) }, enabled = errors.isNotEmpty()) {
                    Icon(SylphIcons.SkipPrevious, contentDescription = "Previous group")
                }
                val one = selection.singleOrNull()?.let { k -> errors.firstOrNull { it.key == k } }
                if (onMigrate != null) {
                    IconButton(onClick = {
                        one?.let { onMigrate(it.key, it.title) }
                        selection = emptySet()
                    }, enabled = one != null) { Icon(SylphIcons.SwapHoriz, contentDescription = "Migrate") }
                }
                IconButton(onClick = {
                    updater.clearErrors(selection.takeIf { it.isNotEmpty() })
                    selection = emptySet()
                }, enabled = errors.isNotEmpty()) {
                    Icon(SylphIcons.Delete, contentDescription = if (selection.isEmpty()) "Clear all errors" else "Clear the selected errors")
                }
                IconButton(onClick = { jump(headers.firstOrNull { it > here } ?: headers.lastOrNull() ?: 0) }, enabled = errors.isNotEmpty()) {
                    Icon(SylphIcons.SkipNext, contentDescription = "Next group")
                }
                IconButton(onClick = { jump(list.layoutInfo.totalItemsCount - 1) }, enabled = errors.isNotEmpty()) {
                    Icon(SylphIcons.ArrowDown, contentDescription = "Scroll to bottom")
                }
            }
        }
    }
}
