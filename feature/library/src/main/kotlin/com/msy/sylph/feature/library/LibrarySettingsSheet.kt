package com.msy.sylph.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import kotlin.math.roundToInt
import kotlin.random.Random

/** The library's Filter, Sort, Display and Group options, like TachiyomiSY's sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySettingsSheet(
    prefs: LibraryPrefs,
    onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit,
    /** Downloaded only (More) is on: the Downloaded filter is fixed. */
    downloadedOnly: Boolean,
    onDismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf("Filter", "Sort", "Display", "Group").forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 12.dp).padding(bottom = 24.dp),
        ) {
            when (tab) {
                0 -> FilterTab(prefs, onChange, downloadedOnly)
                1 -> SortTab(prefs, onChange)
                2 -> DisplayTab(prefs, onChange)
                else -> GroupTab(prefs, onChange)
            }
        }
    }
}

@Composable
private fun FilterTab(prefs: LibraryPrefs, onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit, downloadedOnly: Boolean) {
    TriRow(
        "Downloaded",
        if (downloadedOnly) TriState.INCLUDE else prefs.filterDownloaded,
        enabled = !downloadedOnly,
        note = if (downloadedOnly) "Downloaded only is on (More)" else null,
    ) { onChange { it.copy(filterDownloaded = it.filterDownloaded.next()) } }
    TriRow("Unread", prefs.filterUnread) { onChange { it.copy(filterUnread = it.filterUnread.next()) } }
    TriRow("Started", prefs.filterStarted) { onChange { it.copy(filterStarted = it.filterStarted.next()) } }
    TriRow("Bookmarked", prefs.filterBookmarked) { onChange { it.copy(filterBookmarked = it.filterBookmarked.next()) } }
    TriRow("Completed", prefs.filterCompleted) { onChange { it.copy(filterCompleted = it.filterCompleted.next()) } }
    Hint(
        "Tap once to show only matching books, again to hide them. EPUBs are always downloaded. " +
            "Completed is the series' status: from the source for web novels, set in Edit info for EPUBs.",
    )
}

@Composable
private fun SortTab(prefs: LibraryPrefs, onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit) {
    for (sort in LibrarySort.entries) {
        val selected = prefs.sort == sort
        Row(
            Modifier.fillMaxWidth().clickable {
                onChange { p ->
                    when {
                        // Random again: a new order.
                        sort == LibrarySort.RANDOM -> p.copy(sort = sort, randomSeed = if (selected || p.randomSeed == 0L) Random.nextLong() else p.randomSeed)
                        selected -> p.copy(sortAscending = !p.sortAscending)
                        // Names A to Z; counts and dates most first.
                        else -> p.copy(sort = sort, sortAscending = sort == LibrarySort.TITLE)
                    }
                }
            }.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                !selected -> Spacer(Modifier.size(24.dp))
                sort == LibrarySort.RANDOM -> Icon(SylphIcons.Refresh, contentDescription = "Tap again to shuffle", tint = MaterialTheme.colorScheme.primary)
                else -> Icon(
                    if (prefs.sortAscending) SylphIcons.ArrowUp else SylphIcons.ArrowDown,
                    contentDescription = if (prefs.sortAscending) "Ascending" else "Descending",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(20.dp))
            Text(
                sort.label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    Hint("Tap the chosen order again to reverse it (or, for Random, to shuffle again).")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplayTab(prefs: LibraryPrefs, onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit) {
    SheetTitle("Display mode")
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (mode in DisplayMode.entries) {
            FilterChip(
                selected = prefs.displayMode == mode,
                onClick = { onChange { it.copy(displayMode = mode) } },
                label = { Text(mode.label) },
            )
        }
    }
    if (prefs.displayMode != DisplayMode.LIST) {
        SheetTitle("Items per row")
        ColumnsSlider("Portrait", prefs.columnsPortrait) { v -> onChange { it.copy(columnsPortrait = v) } }
        ColumnsSlider("Landscape", prefs.columnsLandscape) { v -> onChange { it.copy(columnsLandscape = v) } }
    }
    SheetTitle("Overlay")
    CheckRow("Downloaded chapters", prefs.showDownloadBadge) { v -> onChange { it.copy(showDownloadBadge = v) } }
    CheckRow("Unread chapters", prefs.showUnreadBadge) { v -> onChange { it.copy(showUnreadBadge = v) } }
    CheckRow("Local (EPUB files)", prefs.showLocalBadge) { v -> onChange { it.copy(showLocalBadge = v) } }
    CheckRow("Language", prefs.showLanguageBadge) { v -> onChange { it.copy(showLanguageBadge = v) } }
    CheckRow("Source logo", prefs.showSourceBadge) { v -> onChange { it.copy(showSourceBadge = v) } }
    CheckRow("Continue button", prefs.showContinueButton) { v -> onChange { it.copy(showContinueButton = v) } }
    CheckRow("\"Continue reading\" card", prefs.showContinueCard) { v -> onChange { it.copy(showContinueCard = v) } }
    SheetTitle("Tabs")
    CheckRow("Show tabs", prefs.showCategoryTabs) { v -> onChange { it.copy(showCategoryTabs = v) } }
    CheckRow("Show number of books", prefs.showTabCounts) { v -> onChange { it.copy(showTabCounts = v) } }
}

@Composable
private fun GroupTab(prefs: LibraryPrefs, onChange: ((LibraryPrefs) -> LibraryPrefs) -> Unit) {
    for (group in LibraryGroup.entries) {
        RadioRow(group.label, prefs.group == group) { onChange { it.copy(group = group) } }
    }
    Hint(
        "Categories shows your categories as tabs. Source, Status and Author give a tab to each " +
            "(a book by several authors is under each of them). Ungrouped shows every book together.",
    )
}

/** Books per row; 0 is "Auto" (as many as fit). */
@Composable
private fun ColumnsSlider(label: String, value: Int, onChange: (Int) -> Unit) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val shown = local.roundToInt()
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(if (shown == 0) "Auto" else "$shown", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onChange(local.roundToInt()) },
            valueRange = 0f..MAX_COLUMNS.toFloat(),
            steps = MAX_COLUMNS - 1,
        )
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

private const val MAX_COLUMNS = 10
