package com.msy.sylph.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.LibraryStats
import com.msy.sylph.core.data.ReadingModes
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.model.Shelf

/** The More tab, laid out as TachiyomiSY's: modes, app pages, then settings and help. */
@Composable
fun MoreScreen(
    modes: ReadingModes,
    onDownloads: () -> Unit,
    onCategories: () -> Unit,
    onStatistics: () -> Unit,
    onData: () -> Unit,
    onUpdateErrors: () -> Unit = {},
    /** How many series the library updates couldn't check. */
    updateErrors: Int = 0,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
    onHelp: () -> Unit,
    /** Books downloading now, shown beside Download queue. */
    downloading: Int = 0,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SylphLogo(Modifier.size(72.dp), showBadge = true)
        }
        val downloadedOnly by modes.downloadedOnly.collectAsStateWithLifecycle()
        val incognito by modes.incognito.collectAsStateWithLifecycle()
        SwitchRow(
            SylphIcons.CloudOff,
            "Downloaded only",
            "Show only downloaded books and chapters; nothing is fetched from the web to read",
            downloadedOnly,
            modes::setDownloadedOnly,
        )
        SwitchRow(SylphIcons.Incognito, "Incognito mode", "Reading and listening leave no history or progress", incognito, modes::setIncognito)
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        MoreRow(
            SylphIcons.Download,
            "Download queue",
            if (downloading > 0) "$downloading book${if (downloading == 1) "" else "s"} downloading" else "Chapters being downloaded",
            onDownloads,
        )
        MoreRow(SylphIcons.Label, "Categories", "Add, rename, reorder and delete library categories", onCategories)
        MoreRow(SylphIcons.Stats, "Statistics", "Time spent reading, listening and watching", onStatistics)
        MoreRow(
            SylphIcons.Info,
            "Library update errors",
            if (updateErrors == 0) "Failed updates and missing extensions" else "$updateErrors series: failed updates or missing extensions",
            onUpdateErrors,
        )
        MoreRow(SylphIcons.Folder, "Data and storage", "Storage folder, backup and restore", onData)
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        MoreRow(SylphIcons.Settings, "Settings", "Appearance and text-to-speech", onSettings)
        MoreRow(SylphIcons.Info, "About", "Version, updates, licences, privacy", onAbout)
        MoreRow(SylphIcons.Help, "Help", "How to use Sylph, on its website", onHelp)
    }
}

/** More › Settings: the settings pages. */
@Composable
fun SettingsScreen(
    onAppearance: () -> Unit,
    onSpeech: () -> Unit,
    onComicReader: () -> Unit = {},
    /** Chapter swipe: what swiping right and left does (labels), the choices, and choosing. */
    swipeRight: String = "",
    swipeLeft: String = "",
    swipeChoices: List<String> = emptyList(),
    onSwipe: (right: Boolean, choice: String) -> Unit = { _, _ -> },
    /** Whether Android shows Sylph's notifications (downloads, library updates, listening). */
    notificationsOn: Boolean = true,
    onNotifications: () -> Unit = {},
    /** The tab Sylph opens on (its label), and choosing it. */
    startTab: String = "Library",
    startTabs: List<String> = emptyList(),
    onStartTab: (String) -> Unit = {},
    /** Libraries in use, and turning one on or off. */
    shelves: Set<Shelf> = Shelf.entries.toSet(),
    onShelf: (Shelf, Boolean) -> Unit = { _, _ -> },
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (!notificationsOn) {
            MoreRow(
                SylphIcons.Info,
                "Notifications are off",
                "Library updates, downloads and listening show no progress. Tap to allow them",
                onNotifications,
            )
        }
        MoreRow(SylphIcons.Palette, "Appearance", "Theme, dark mode, AMOLED", onAppearance)
        MoreRow(SylphIcons.Listen, "Text-to-speech", "Engine, voice, rate, pitch, timer sound, pronunciation", onSpeech)
        MoreRow(SylphIcons.Image, "Comic reader", "Default reading mode, rotation, tap zones and crop borders", onComicReader)
        var choosingSwipe by remember { mutableStateOf(false) }
        MoreRow(SylphIcons.SwapHoriz, "Chapter swipe", "Right: $swipeRight · Left: $swipeLeft", onClick = { choosingSwipe = true })
        if (choosingSwipe) {
            AlertDialog(
                onDismissRequest = { choosingSwipe = false },
                title = { Text("Chapter swipe") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        for ((right, current) in listOf(true to swipeRight, false to swipeLeft)) {
                            Text(
                                if (right) "Swipe right" else "Swipe left",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            )
                            for (choice in swipeChoices) {
                                Row(
                                    Modifier.fillMaxWidth().selectable(selected = choice == current, role = Role.RadioButton) { onSwipe(right, choice) }
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = choice == current, onClick = null)
                                    Text(choice, Modifier.padding(start = 12.dp))
                                }
                            }
                        }
                        Text(
                            "In chapter lists and Updates, as in TachiyomiSY.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { choosingSwipe = false }) { Text("Done") } },
            )
        }
        var choosingTab by remember { mutableStateOf(false) }
        MoreRow(SylphIcons.Library, "Start screen", "$startTab · Back from another tab returns here, then leaves Sylph") { choosingTab = true }
        if (choosingTab) {
            AlertDialog(
                onDismissRequest = { choosingTab = false },
                title = { Text("Start screen") },
                text = {
                    Column {
                        for (t in startTabs) {
                            Row(
                                Modifier.fillMaxWidth().selectable(selected = t == startTab, role = Role.RadioButton) {
                                    onStartTab(t)
                                    choosingTab = false
                                }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = t == startTab, onClick = null)
                                Text(t, Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { choosingTab = false }) { Text("Cancel") } },
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text(
            "Libraries",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        for (shelf in Shelf.entries) {
            val on = shelf in shelves
            SwitchRow(
                SylphIcons.Library,
                shelf.label,
                when (shelf) {
                    Shelf.NOVELS -> "EPUB, PDF, audiobooks and web novels"
                    Shelf.COMICS -> "CBZ / CBR and Mihon sources"
                    Shelf.ANIME -> "Videos"
                } + if (on && shelves.size == 1) " · the last one stays on" else "",
                on,
            ) { onShelf(shelf, it) }
        }
    }
}

@Composable
private fun MoreRow(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

/** A pushed page with a back arrow; the Surface gives text the theme's content colour. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubScreen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            content()
        }
    }
}

/** Library and listening statistics. */
@Composable
fun StatisticsScreen(repo: LibraryRepository) {
    val stats by repo.stats.collectAsStateWithLifecycle(LibraryStats())
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            StatCard("Overview") {
                StatRow(
                    "In library" to "${stats.books}",
                    "Started" to "${stats.started}",
                    "Completed" to "${stats.completed}",
                )
                if (stats.categories > 0) StatRow("Categories" to "${stats.categories}")
            }
        }
        item {
            StatCard("Chapters") {
                StatRow(
                    "Total" to "${stats.totalChapters}",
                    "Read" to "${stats.chaptersRead}",
                    "Unread" to "${(stats.totalChapters - stats.chaptersRead).coerceAtLeast(0)}",
                )
                if (stats.totalChapters > 0) {
                    LinearProgressIndicator(
                        progress = { stats.chaptersRead.toFloat() / stats.totalChapters },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            }
        }
        item {
            StatCard("Time") {
                StatRow(
                    "Reading" to duration(stats.readingMillis),
                    "Listening" to duration(stats.listeningMillis),
                    "Total" to duration(stats.readingMillis + stats.listeningMillis),
                )
                StatRow(
                    "Chapters opened" to "${stats.chaptersVisitedReading}",
                    "Chapters listened" to "${stats.chaptersVisitedListening}",
                )
            }
        }
        if (stats.topBooks.isNotEmpty()) {
            item {
                StatCard("Most time spent") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        stats.topBooks.forEach { b ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                BookCover(b.coverPath, b.title, Modifier.width(36.dp).aspectRatio(2f / 3f), corner = 4.dp)
                                Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(duration(b.millis), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
        item {
            Text(
                "Time is counted from this version on, while a book is open in the reader or being read aloud.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun StatRow(vararg values: Pair<String, String>) {
    Row(Modifier.fillMaxWidth()) {
        values.forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, style = MaterialTheme.typography.headlineSmall)
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun duration(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        minutes < 1 -> "0m"
        minutes < 60 -> "${minutes}m"
        minutes < 60 * 24 -> "${minutes / 60}h ${minutes % 60}m"
        else -> "${minutes / (60 * 24)}d ${(minutes / 60) % 24}h"
    }
}
