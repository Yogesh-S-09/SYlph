@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.source.lnreader.InstalledPlugin
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import kotlinx.coroutines.launch

/**
 * The Browse tab, like Mihon's: Sources (last used and pinned first, web sources by
 * language, each with a "Latest" button), Extensions, and Migrate.
 */
@Composable
fun BrowseScreen(
    browse: Browse,
    web: WebNovels,
    prefs: SourcePreferences,
    onOpen: (Catalogue) -> Unit,
    onOpenSource: (sourceId: String, latest: Boolean) -> Unit,
    onGlobalSearch: () -> Unit,
    /** The library's books from a source (null: the EPUB files), to migrate. */
    onMigrateSource: (sourceId: String?) -> Unit,
    /** The library chosen with the Library tab's switcher: its sources and extensions show. */
    shelf: Shelf = Shelf.NOVELS,
    comics: TachiyomiExtensions? = null,
    onOpenComicSource: (id: Long, latest: Boolean) -> Unit = { _, _ -> },
    /** Search every comic source (TachiyomiSY's global search). */
    onComicSearch: () -> Unit = {},
    /** A Mihon source's settings. */
    onComicSettings: (Long) -> Unit = {},
    /** The comic extension repositories. */
    onComicRepositories: () -> Unit = {},
    /** A series from the Feed. */
    onOpenComic: (sourceId: Long, url: String, title: String, cover: String?) -> Unit = { _, _, _, _ -> },
) {
    val store = browse.catalogues
    val scope = rememberCoroutineScope()
    // Comics get TachiyomiSY's Feed tab.
    val pages = if (shelf == Shelf.COMICS) BrowsePage.entries else BrowsePage.entries - BrowsePage.FEED
    var chosen by rememberSaveable { mutableStateOf(BrowsePage.SOURCES) }
    val page = if (chosen in pages) chosen else BrowsePage.SOURCES
    var editing by remember { mutableStateOf<Catalogue?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var addingFeed by remember { mutableStateOf(false) }
    var extensionMenu by remember { mutableStateOf(false) }
    var choosingLanguages by remember { mutableStateOf(false) }
    val comicLanguages by prefs.comicLanguages.collectAsStateWithLifecycle()
    val catalogues by store.catalogues.collectAsStateWithLifecycle()
    val sources by web.extensions.installed.collectAsStateWithLifecycle()
    val repositories by web.extensions.repositories.collectAsStateWithLifecycle()
    val comicInstalled by (comics?.installed ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsStateWithLifecycle()
    val comicRepos by (comics?.repositories ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsStateWithLifecycle()
    val libraryKeys by web.libraryKeys.collectAsStateWithLifecycle(emptySet())
    val updates = when (shelf) {
        Shelf.COMICS -> remember(comicInstalled, comicRepos) { comicInstalled.count { comics?.updateFor(it) != null } }
        Shelf.NOVELS -> remember(sources, repositories) { sources.count { web.extensions.updateFor(it) != null } }
        Shelf.ANIME -> 0
    }
    val byCount by prefs.migrateByCount.collectAsStateWithLifecycle()
    val addNew = { editing = Catalogue(id = store.newId(), title = "", url = "") }
    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                if (shelf == Shelf.COMICS) comics?.refreshRepositories() else web.extensions.refreshRepositories()
                refreshing = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Browse") },
            // The home Scaffold already pads for the status bar and cutout.
            windowInsets = WindowInsets(0),
            actions = {
                when (page) {
                    BrowsePage.SOURCES -> when (shelf) {
                        Shelf.NOVELS -> {
                            if (sources.isNotEmpty()) {
                                IconButton(onClick = onGlobalSearch) { Icon(SylphIcons.Search, contentDescription = "Search all sources") }
                            }
                            IconButton(onClick = addNew) { Icon(SylphIcons.Add, contentDescription = "Add catalogue") }
                        }
                        Shelf.COMICS -> if (comicInstalled.any { it.sources.isNotEmpty() }) {
                            IconButton(onClick = onComicSearch) { Icon(SylphIcons.Search, contentDescription = "Search all comic sources") }
                        }
                        Shelf.ANIME -> Unit
                    }
                    BrowsePage.FEED -> IconButton(onClick = { addingFeed = true }) { Icon(SylphIcons.Add, contentDescription = "Add a source to the feed") }
                    BrowsePage.EXTENSIONS -> {
                        if (refreshing) {
                            CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                        } else if (if (shelf == Shelf.COMICS) comicRepos.isNotEmpty() else repositories.isNotEmpty()) {
                            IconButton(onClick = refresh) { Icon(SylphIcons.Refresh, contentDescription = "Check the repositories again") }
                        }
                        // As Mihon: extension languages and repositories in the ⋮ menu.
                        if (shelf == Shelf.COMICS && comics != null) {
                            Box {
                                IconButton(onClick = { extensionMenu = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More") }
                                DropdownMenu(expanded = extensionMenu, onDismissRequest = { extensionMenu = false }) {
                                    DropdownMenuItem(text = { Text("Languages") }, onClick = {
                                        extensionMenu = false
                                        choosingLanguages = true
                                    })
                                    DropdownMenuItem(text = { Text("Repositories") }, onClick = {
                                        extensionMenu = false
                                        onComicRepositories()
                                    })
                                }
                            }
                        }
                    }
                    BrowsePage.MIGRATE -> IconButton(onClick = { prefs.setMigrateByCount(!byCount) }) {
                        Icon(SylphIcons.Sort, contentDescription = if (byCount) "Sort by name" else "Sort by number of books")
                    }
                }
            },
        )
        PrimaryTabRow(selectedTabIndex = pages.indexOf(page)) {
            for (p in pages) {
                Tab(
                    selected = page == p,
                    onClick = { chosen = p },
                    text = {
                        if (p == BrowsePage.EXTENSIONS && updates > 0) {
                            BadgedBox(badge = { Badge { Text("$updates") } }) { Text(p.title, maxLines = 1) }
                        } else {
                            Text(p.title, maxLines = 1)
                        }
                    },
                )
            }
        }
        when {
            shelf == Shelf.ANIME && page != BrowsePage.MIGRATE -> NotYet()
            page == BrowsePage.MIGRATE -> MigrateTab(web, byCount, onMigrateSource, shelf)
            shelf == Shelf.COMICS && comics != null -> when (page) {
                BrowsePage.SOURCES -> ComicSourcesTab(comics, prefs, onOpenComicSource, onExtensions = { chosen = BrowsePage.EXTENSIONS }, onSettings = onComicSettings)
                BrowsePage.FEED -> ComicFeedTab(
                    comics,
                    web.tachiyomi ?: return@Column,
                    prefs,
                    libraryKeys,
                    onOpenSource = onOpenComicSource,
                    onOpen = onOpenComic,
                    onAdd = { addingFeed = true },
                )
                else -> ComicExtensionsTab(comics, refreshing, onRefresh = refresh, languages = comicLanguages, onSettings = onComicSettings)
            }
            page == BrowsePage.SOURCES -> SourcesTab(
                browse,
                web,
                prefs,
                onOpen = { c ->
                    prefs.used(SourcePreferences.catalogue(c.id))
                    onOpen(c)
                },
                onOpenSource = { id, latest ->
                    prefs.used(SourcePreferences.web(id))
                    onOpenSource(id, latest)
                },
                onEdit = { editing = it },
                onAdd = addNew,
                onExtensions = { chosen = BrowsePage.EXTENSIONS },
            )
            else -> ExtensionsTab(web, refreshing, onRefresh = refresh)
        }
    }

    editing?.let { c ->
        CatalogueDialog(
            initial = c,
            isNew = catalogues.none { it.id == c.id },
            onDismiss = { editing = null },
            onSave = {
                store.save(it)
                editing = null
            },
        )
    }
    if (choosingLanguages && comics != null) {
        ComicLanguagesDialog(comics, prefs, onDismiss = { choosingLanguages = false })
    }
    if (addingFeed && comics != null) {
        AddFeedDialog(
            sources = remember(comicInstalled) { comics.sources().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }) },
            onAdd = {
                prefs.addFeed(it)
                addingFeed = false
            },
            onDismiss = { addingFeed = false },
        )
    }
}

/** Browse's tabs; Feed is for comics. */
private enum class BrowsePage(val title: String) {
    SOURCES("Sources"),
    FEED("Feed"),
    EXTENSIONS("Extensions"),
    MIGRATE("Migrate"),
}

/** One entry of the Sources list; [pin] is its name among pins and "last used". */
private sealed interface SourceEntry {
    val pin: String

    data class Web(val plugin: InstalledPlugin) : SourceEntry {
        override val pin get() = SourcePreferences.web(plugin.id)
    }

    data class Opds(val catalogue: Catalogue) : SourceEntry {
        override val pin get() = SourcePreferences.catalogue(catalogue.id)
    }
}

@Composable
private fun SourcesTab(
    browse: Browse,
    web: WebNovels,
    prefs: SourcePreferences,
    onOpen: (Catalogue) -> Unit,
    onOpenSource: (String, Boolean) -> Unit,
    onEdit: (Catalogue) -> Unit,
    onAdd: () -> Unit,
    onExtensions: () -> Unit,
) {
    val store = browse.catalogues
    val catalogues by store.catalogues.collectAsStateWithLifecycle()
    val sources by web.extensions.installed.collectAsStateWithLifecycle()
    val pinned by prefs.pinned.collectAsStateWithLifecycle()
    val lastUsed by prefs.lastUsed.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<Catalogue?>(null) }

    val all = remember(catalogues, sources) {
        catalogues.map { SourceEntry.Opds(it) } +
            sources.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }).map { SourceEntry.Web(it) }
    }
    val last = all.firstOrNull { it.pin == lastUsed }
    val pinnedEntries = all.filter { it.pin in pinned }
    val byLanguage = remember(all, pinned) {
        all.filterIsInstance<SourceEntry.Web>()
            .filter { it.pin !in pinned }
            .groupBy { it.plugin.lang.ifBlank { "Other" } }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
    }

    @Composable
    fun EntryRow(entry: SourceEntry) {
        val isPinned = entry.pin in pinned
        when (entry) {
            is SourceEntry.Web -> WebSourceRow(
                entry.plugin,
                pinned = isPinned,
                onClick = { onOpenSource(entry.plugin.id, false) },
                onLatest = { onOpenSource(entry.plugin.id, true) },
                onPin = { prefs.togglePin(entry.pin) },
            )
            is SourceEntry.Opds -> CatalogueRow(
                entry.catalogue,
                pinned = isPinned,
                onClick = { onOpen(entry.catalogue) },
                onPin = { prefs.togglePin(entry.pin) },
                onEdit = { onEdit(entry.catalogue) },
                onRemove = { removing = entry.catalogue },
            )
        }
    }

    // Section titles have no keys: at the top, the list stays at the top when sources are
    // pinned or used (a keyed first row would keep its place and hide what is added above).
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (last != null) {
            item { SectionTitle("Last used") }
            item(key = "last:" + last.pin) { EntryRow(last) }
        }
        if (pinnedEntries.isNotEmpty()) {
            item { SectionTitle("Pinned") }
            items(pinnedEntries, key = { "pinned:" + it.pin }) { EntryRow(it) }
        }
        item { SectionTitle("Catalogues (OPDS)") }
        items(all.filterIsInstance<SourceEntry.Opds>().filter { it.pin !in pinned }, key = { it.pin }) { EntryRow(it) }
        item(key = "add") { AddRow("Add a catalogue", onAdd) }
        if (store.missingPresets) {
            item(key = "presets") {
                TextButton(onClick = store::restorePresets, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Add Project Gutenberg again")
                }
            }
        }
        for ((lang, list) in byLanguage) {
            item { SectionTitle(lang) }
            items(list, key = { it.pin }) { EntryRow(it) }
        }
        if (sources.isEmpty()) {
            item { SectionTitle("Web novels") }
            item(key = "extensions") {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onExtensions).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SylphIcons.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(24.dp))
                    Text("Add sources from Extensions", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        item(key = "about") { AboutCatalogues() }
    }

    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${c.title}?") },
            text = { Text("Books you downloaded from it stay in your library.") },
            confirmButton = {
                TextButton(onClick = {
                    store.remove(c.id)
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** Pins a source to the top of the list, or unpins it. */
@Composable
internal fun PinButton(pinned: Boolean, name: String, onPin: () -> Unit) {
    IconButton(onClick = onPin) {
        Icon(
            if (pinned) SylphIcons.PushPin else SylphIcons.PushPinOutline,
            contentDescription = if (pinned) "Unpin $name" else "Pin $name",
            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WebSourceRow(p: InstalledPlugin, pinned: Boolean, onClick: () -> Unit, onLatest: () -> Unit, onPin: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceIcon(p.iconUrl, p.name)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(p.lang, hostOf(p.site)).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onLatest) { Text("Latest") }
        PinButton(pinned, p.name, onPin)
    }
}

/** A source the library's books come from, and how many. */
private data class MigrateGroup(val sourceId: String?, val name: String, val count: Int)

/** Browse › Migrate: the sources the library's books come from. */
@Composable
private fun MigrateTab(web: WebNovels, byCount: Boolean, onMigrateSource: (String?) -> Unit, shelf: Shelf) {
    val all by web.libraryBooks.collectAsStateWithLifecycle(emptyList())
    val books = all.filter { it.shelf == shelf }
    val installed by web.extensions.installed.collectAsStateWithLifecycle()
    val groups = remember(books, byCount) {
        val list = books.groupBy { it.sourceId }.map { (id, same) ->
            MigrateGroup(id, if (id == null) "Local files" else same.first().sourceName ?: id, same.size)
        }
        if (byCount) {
            list.sortedWith(compareByDescending<MigrateGroup> { it.count }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        } else {
            list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                if (shelf == Shelf.COMICS) {
                    "Move series to another source and keep read chapters, categories and history. " +
                        "Pick a source, then a series, then where it continues."
                } else {
                    "Move novels to another source and keep read chapters, bookmarks, categories and history. " +
                        "Pick a source, then a novel, then where it continues."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        if (groups.isEmpty()) {
            item { Text("Your library is empty.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp)) }
        }
        items(groups, key = { it.sourceId ?: "" }) { g ->
            val plugin = installed.firstOrNull { it.id == g.sourceId }
            // Comics' sources are Mihon extensions.
            val comic = g.sourceId?.startsWith(TachiyomiNovels.PREFIX) == true
            val missing = g.sourceId != null && if (comic) web.tachiyomi?.sourceName(g.sourceId) == null else plugin == null
            Row(
                Modifier.fillMaxWidth().clickable { onMigrateSource(g.sourceId) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceIcon(if (comic) web.tachiyomi?.iconUrl(g.sourceId!!) else plugin?.iconUrl, g.name)
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(g.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (missing) "Not installed" else "${g.count} " + if (comic) "series" else "book${if (g.count == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(SylphIcons.ChevronRight, contentDescription = null)
            }
        }
    }
}

/** Anime sources aren't here yet. */
@Composable
private fun NotYet() {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Anime sources are coming", style = MaterialTheme.typography.titleMedium)
        Text(
            "Aniyomi extensions aren't supported yet. Add your own videos (MKV, MP4, WebM) in the Library with Add files.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
