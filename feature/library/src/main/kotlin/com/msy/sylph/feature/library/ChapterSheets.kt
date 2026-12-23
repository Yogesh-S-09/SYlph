package com.msy.sylph.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.data.Bookmark
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.Installment

/** Filter, sort and display options of the chapter list, like Tachiyomi's sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChapterOptionsSheet(
    prefs: LibraryPrefs,
    onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit,
    onDismiss: () -> Unit,
    /** A web novel: its chapters can be filtered by whether they are downloaded. */
    online: Boolean = false,
    /** Downloaded only (More) is on: only downloaded chapters show. */
    downloadedOnly: Boolean = false,
    /** The series' scanlators, and those hidden (TachiyomiSY's scanlator filter). */
    scanlators: List<String> = emptyList(),
    excludedScanlators: Set<String> = emptySet(),
    onExcludedScanlators: (Set<String>) -> Unit = {},
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var choosingScanlators by remember { mutableStateOf(false) }
    if (choosingScanlators) {
        ScanlatorDialog(scanlators, excludedScanlators, onDone = { onExcludedScanlators(it); choosingScanlators = false }, onDismiss = { choosingScanlators = false })
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf("Filter", "Sort", "Display").forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp).padding(bottom = 24.dp)) {
            when (tab) {
                0 -> {
                    if (online) {
                        TriRow(
                            "Downloaded",
                            if (downloadedOnly) TriState.INCLUDE else prefs.chapterFilterDownloaded,
                            enabled = !downloadedOnly,
                            note = if (downloadedOnly) "Downloaded only is on (More)" else null,
                        ) { onChange { p -> p.copy(chapterFilterDownloaded = p.chapterFilterDownloaded.next()) } }
                    }
                    TriRow("Unread", prefs.chapterFilterUnread) { onChange { p -> p.copy(chapterFilterUnread = p.chapterFilterUnread.next()) } }
                    TriRow("Bookmarked", prefs.chapterFilterBookmarked) {
                        onChange { p -> p.copy(chapterFilterBookmarked = p.chapterFilterBookmarked.next()) }
                    }
                    if (scanlators.size > 1) {
                        TextButton(onClick = { choosingScanlators = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(if (excludedScanlators.isEmpty()) "Scanlators: all" else "Scanlators: ${scanlators.size - excludedScanlators.count { it in scanlators }} of ${scanlators.size}")
                        }
                    }
                    Text(
                        "Tap once to show only matching chapters, again to hide them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                1 -> {
                    // Tapping the chosen order again turns it around, as in Mihon.
                    ChapterOrder.entries.forEach { order ->
                        val chosen = prefs.chapterOrder == order
                        RadioRow(
                            order.label + if (chosen) "  ·  " + order.direction(prefs.chapterSortDescending) else "",
                            chosen,
                        ) {
                            onChange { if (chosen) it.copy(chapterSortDescending = !it.chapterSortDescending) else it.copy(chapterOrder = order) }
                        }
                    }
                    Text(
                        "Tap the chosen order again to reverse it. Seasons and parts stay together; " +
                            "chapters without a number or date keep the source's order, after the others.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                else -> {
                    CheckRow("Show serial number", prefs.showChapterNumbers) { v -> onChange { it.copy(showChapterNumbers = v) } }
                    CheckRow("Cover as background", prefs.coverBackdrop) { v -> onChange { it.copy(coverBackdrop = v) } }
                    Text(
                        "Groups (seasons, parts, runs of 100)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                    )
                    listOf(GROUPS_OFF to "Off: one list", 1 to "One level", 2 to "Two levels", GROUPS_ALL to "All levels").forEach { (depth, label) ->
                        RadioRow(label, prefs.chapterGroupDepth == depth) { onChange { it.copy(chapterGroupDepth = depth) } }
                    }
                }
            }
        }
    }
}

/** A tri-state filter box: tap to show only matching items, again to hide them, again for all. */
@Composable
internal fun TriRow(label: String, state: TriState, enabled: Boolean = true, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TriStateCheckbox(
            state = when (state) {
                TriState.OFF -> ToggleableState.Off
                TriState.INCLUDE -> ToggleableState.On
                TriState.EXCLUDE -> ToggleableState.Indeterminate
            },
            onClick = onClick,
            enabled = enabled,
        )
        Column {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val detail = note ?: when (state) {
                TriState.OFF -> null
                TriState.INCLUDE -> "Only ${label.lowercase()}"
                TriState.EXCLUDE -> "Hide ${label.lowercase()}"
            }
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Every bookmark of the book; tap to open the reader there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarksSheet(
    bookmarks: List<Bookmark>,
    chapters: List<Installment>,
    onOpen: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Bookmarks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (bookmarks.isEmpty()) {
            Text(
                "No bookmarks yet. Open the reader menu and tap the bookmark icon to save a place.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(Modifier.heightIn(max = 560.dp)) {
            items(bookmarks, key = { it.id }) { b ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(b) }.padding(start = 24.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            chapters.getOrNull(b.chapterIndex)?.title ?: "Chapter ${b.chapterIndex + 1}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (b.note.isNotBlank()) Text(b.note, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            b.snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onDelete(b) }) { Icon(SylphIcons.Delete, contentDescription = "Delete bookmark", modifier = Modifier.size(20.dp)) }
                }
            }
        }
    }
}

/**
 * Edit the title, authors and description shown for a book, and an EPUB's status (a web
 * novel's comes from its source).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditInfoDialog(
    book: LibraryBook,
    onSave: (title: String, authors: List<String>, description: String, status: EntryStatus?) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(book.title) }
    var authors by remember { mutableStateOf(book.authors.joinToString(", ")) }
    var description by remember { mutableStateOf(book.description.orEmpty()) }
    var status by remember { mutableStateOf(book.status) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit info") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    title, { title = it }, label = { Text("Title") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
                OutlinedTextField(
                    authors, { authors = it }, label = { Text("Authors") }, singleLine = true,
                    supportingText = { Text("Separate several with commas") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
                OutlinedTextField(
                    description, { description = it }, label = { Text("Description") }, minLines = 3, maxLines = 8,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                if (book.isLocal) {
                    Text("Status", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (s in EntryStatus.entries) {
                            FilterChip(selected = status == s, onClick = { status = s }, label = { Text(statusLabel(s)) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(title, authors.split(','), description, if (book.isLocal) status else null) },
                enabled = title.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Which scanlators' chapters show (unchecked ones are hidden), as TachiyomiSY's filter. */
@Composable
private fun ScanlatorDialog(scanlators: List<String>, excluded: Set<String>, onDone: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    var hidden by remember { mutableStateOf(excluded.intersect(scanlators.toSet())) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scanlators") },
        text = {
            LazyColumn {
                items(scanlators) { name ->
                    val shown = name !in hidden
                    Row(
                        Modifier.fillMaxWidth().clickable { hidden = if (shown) hidden + name else hidden - name }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = shown, onCheckedChange = null)
                        Text(name, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(hidden) }) { Text("OK") } },
        dismissButton = {
            Row {
                TextButton(onClick = { hidden = emptySet() }) { Text("Reset") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
