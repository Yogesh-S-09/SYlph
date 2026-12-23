package com.msy.sylph.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.msy.sylph.OpenBook
import com.msy.sylph.SylphApplication
import com.msy.sylph.about.AboutScreen
import com.msy.sylph.about.LicensesScreen
import com.msy.sylph.about.PrivacyPolicyScreen
import com.msy.sylph.about.SylphLinks
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.PageBook
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.core.model.StreamBook
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.data.LibraryUpdateService
import com.msy.sylph.feature.browse.BrowseScreen
import com.msy.sylph.feature.browse.ComicEntryScreen
import com.msy.sylph.feature.browse.ComicRepositoriesScreen
import com.msy.sylph.feature.browse.ComicSearchScreen
import com.msy.sylph.feature.browse.ComicSourceScreen
import com.msy.sylph.feature.browse.ExtensionSettingsScreen
import com.msy.sylph.feature.browse.FeedScreen
import com.msy.sylph.feature.browse.GlobalSearchScreen
import com.msy.sylph.feature.browse.MigrateSourceScreen
import com.msy.sylph.feature.browse.MigrationState
import com.msy.sylph.feature.browse.PublicationScreen
import com.msy.sylph.feature.browse.SourcePreferences
import com.msy.sylph.feature.browse.TachiyomiNovels
import com.msy.sylph.feature.browse.WebNovelScreen
import com.msy.sylph.feature.browse.WebPageScreen
import com.msy.sylph.feature.browse.WebSourceScreen
import com.msy.sylph.feature.library.BookDetailsScreen
import com.msy.sylph.feature.library.CategoriesScreen
import com.msy.sylph.feature.library.ChapterSwipeAction
import com.msy.sylph.feature.library.DownloadQueueScreen
import com.msy.sylph.feature.library.HistoryScreen
import com.msy.sylph.feature.library.LibraryScreen
import com.msy.sylph.feature.library.UpdateErrorsScreen
import com.msy.sylph.feature.library.UpdatesScreen
import com.msy.sylph.feature.manga.ComicReaderSettingsScreen
import com.msy.sylph.feature.manga.PageReaderScreen
import com.msy.sylph.feature.player.AudiobookScreen
import com.msy.sylph.feature.player.AudiobookState
import com.msy.sylph.feature.player.VideoPlayerScreen
import com.msy.sylph.feature.reader.BackgroundListeningPrompt
import com.msy.sylph.feature.reader.ReaderScreen
import com.msy.sylph.feature.reader.SpeechSettingsScreen
import com.msy.sylph.playback.ListenState
import com.msy.sylph.settings.Appearance
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.shortcut.ListenShortcuts
import com.msy.sylph.source.opds.OpdsEntry
import com.msy.sylph.ui.more.DataScreen
import com.msy.sylph.ui.more.MoreScreen
import com.msy.sylph.ui.more.SettingsScreen
import com.msy.sylph.ui.more.StatisticsScreen
import com.msy.sylph.ui.more.StorageOnboarding
import com.msy.sylph.ui.more.SubScreen
import com.msy.sylph.ui.settings.AppearanceScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Navigation destinations. */
private data object Home
private data class Details(val bookKey: String)
private data class Reader(val bookKey: String, val chapter: Int?, val block: Int? = null, val char: Int? = null)
private data object AppearanceRoute
private data object CategoriesRoute
private data object SpeechRoute
private data object ComicReaderRoute
private data object UpdateErrorsRoute
private data object StatisticsRoute
private data object DataRoute
private data object DownloadsRoute
private data object SettingsRoute
private data object AboutRoute
private data object LicensesRoute
private data object PrivacyRoute

/**
 * A catalogue page; [nonce] keeps two visits of the same page apart on the back stack. The
 * short [toString] matters: Navigation 3 keys each screen's saved state by it, and entries
 * can carry long summaries and inline images.
 */
private data class CatalogueFeed(val catalogueId: String, val url: String, val title: String, val nonce: Long = System.nanoTime()) {
    override fun toString() = "CatalogueFeed($nonce)"
}

private data class CataloguePublication(val catalogueId: String, val editions: List<OpdsEntry>, val nonce: Long = System.nanoTime()) {
    override fun toString() = "CataloguePublication($nonce)"
}

/** A web novel source's lists, starting on the latest updates or the popular novels. */
private data class WebSource(val sourceId: String, val latest: Boolean = false)

/** Search all sources; with [migrateFrom], to pick where that library book continues. */
private data class GlobalSearch(val query: String, val migrateFrom: String? = null, val nonce: Long = System.nanoTime()) {
    override fun toString() = "GlobalSearch($nonce)"
}

/** Search every comic source; with [migrateFrom], to pick where that library book continues. */
private data class ComicSearch(val query: String, val migrateFrom: String? = null, val nonce: Long = System.nanoTime(), val anime: Boolean = false) {
    override fun toString() = "ComicSearch($nonce)"
}

/** A Mihon source's settings. */
private data class ExtensionSettings(val sourceId: Long, val anime: Boolean = false)

/** Comic (or anime) extension repositories (Browse › Extensions › ⋮). */
private data class ComicRepositories(val anime: Boolean = false)

/** A Mihon source's series. */
private data class ComicSource(val sourceId: Long, val latest: Boolean = false, val anime: Boolean = false)

/** A series at a Mihon source, before it is in the library. */
private data class ComicEntry(val sourceId: Long, val url: String, val title: String, val cover: String?, val nonce: Long = System.nanoTime(), val anime: Boolean = false) {
    override fun toString() = "ComicEntry($nonce)"
}

/** Browse › Migrate › a source (null: the EPUB files). */
private data class MigrateSource(val sourceId: String?)

/** A novel at a source, before it is in the library. */
private data class WebNovel(val sourceId: String, val path: String, val name: String, val cover: String?, val nonce: Long = System.nanoTime()) {
    override fun toString() = "WebNovel($nonce)"
}

/** A site in Sylph's own browser (bot checks, sign-in). */
private data class WebPage(val url: String, val title: String, val nonce: Long = System.nanoTime()) {
    override fun toString() = "WebPage($nonce)"
}

/**
 * Keeps the screens on the back stack when Android recreates the app (after it was stopped
 * in the background, or a configuration change the activity doesn't handle itself). A book
 * page of a catalogue can't be rebuilt without its feed and is left out: Back is its feed.
 */
private val BackStackSaver = listSaver<SnapshotStateList<Any>, String>(
    save = { stack -> stack.mapNotNull(::encodeRoute) },
    restore = { saved ->
        mutableStateListOf<Any>().apply {
            saved.mapNotNullTo(this, ::decodeRoute)
            if (firstOrNull() != Home) add(0, Home)
        }
    },
)

private val SimpleRoutes: Map<String, Any> = mapOf(
    "home" to Home, "appearance" to AppearanceRoute, "categories" to CategoriesRoute, "speech" to SpeechRoute, "comic-reader" to ComicReaderRoute, "update-errors" to UpdateErrorsRoute,
    "statistics" to StatisticsRoute, "data" to DataRoute, "about" to AboutRoute, "licenses" to LicensesRoute,
    "privacy" to PrivacyRoute, "downloads" to DownloadsRoute, "settings" to SettingsRoute,
)

private fun encodeRoute(route: Any): String? {
    SimpleRoutes.entries.firstOrNull { it.value == route }?.let { return JSONObject().put("r", it.key).toString() }
    val o = when (route) {
        is Details -> JSONObject().put("r", "details").put("key", route.bookKey)
        is Reader -> JSONObject().put("r", "reader").put("key", route.bookKey)
            .apply {
                route.chapter?.let { put("chapter", it) }
                route.block?.let { put("block", it) }
                route.char?.let { put("char", it) }
            }
        is CatalogueFeed -> JSONObject().put("r", "feed").put("catalogue", route.catalogueId)
            .put("url", route.url).put("title", route.title).put("nonce", route.nonce)
        is WebSource -> JSONObject().put("r", "source").put("id", route.sourceId).put("latest", route.latest)
        is GlobalSearch -> JSONObject().put("r", "search").put("q", route.query).put("nonce", route.nonce)
            .apply { route.migrateFrom?.let { put("from", it) } }
        is MigrateSource -> JSONObject().put("r", "migrate").apply { route.sourceId?.let { put("id", it) } }
        is ComicSource -> JSONObject().put("r", "comics").put("id", route.sourceId).put("latest", route.latest).put("anime", route.anime)
        is ExtensionSettings -> JSONObject().put("r", "ext-settings").put("id", route.sourceId).put("anime", route.anime)
        is ComicRepositories -> JSONObject().put("r", "comic-repos").put("anime", route.anime)
        is ComicSearch -> JSONObject().put("r", "comic-search").put("q", route.query).put("nonce", route.nonce).put("anime", route.anime)
            .apply { route.migrateFrom?.let { put("from", it) } }
        is ComicEntry -> JSONObject().put("r", "comic").put("id", route.sourceId).put("url", route.url).put("title", route.title)
            .put("nonce", route.nonce).put("anime", route.anime).apply { route.cover?.takeIf { it.length < 2048 }?.let { put("cover", it) } }
        is WebNovel -> JSONObject().put("r", "novel").put("source", route.sourceId).put("path", route.path)
            .put("name", route.name).put("nonce", route.nonce)
            // Inline (data:) covers can be large; the page shows the novel's own once it loads.
            .apply { route.cover?.takeIf { it.length < 2048 }?.let { put("cover", it) } }
        is WebPage -> JSONObject().put("r", "web").put("url", route.url).put("title", route.title).put("nonce", route.nonce)
        else -> return null
    }
    return o.toString()
}

private fun decodeRoute(saved: String): Any? = runCatching {
    val o = JSONObject(saved)
    val r = o.getString("r")
    SimpleRoutes[r] ?: when (r) {
        "details" -> Details(o.getString("key"))
        "reader" -> Reader(
            o.getString("key"),
            o.optInt("chapter", -1).takeIf { o.has("chapter") },
            o.optInt("block", -1).takeIf { o.has("block") },
            o.optInt("char", -1).takeIf { o.has("char") },
        )
        "feed" -> CatalogueFeed(o.getString("catalogue"), o.getString("url"), o.getString("title"), o.getLong("nonce"))
        "source" -> WebSource(o.getString("id"), o.optBoolean("latest"))
        "search" -> GlobalSearch(o.getString("q"), o.optString("from").ifEmpty { null }, o.getLong("nonce"))
        "migrate" -> MigrateSource(o.optString("id").ifEmpty { null })
        "comics" -> ComicSource(o.getLong("id"), o.optBoolean("latest"), o.optBoolean("anime"))
        "ext-settings" -> ExtensionSettings(o.getLong("id"), o.optBoolean("anime"))
        "comic-repos" -> ComicRepositories(o.optBoolean("anime"))
        "comic-search" -> ComicSearch(o.getString("q"), o.optString("from").ifEmpty { null }, o.getLong("nonce"), o.optBoolean("anime"))
        "comic" -> ComicEntry(o.getLong("id"), o.getString("url"), o.optString("title"), o.optString("cover").ifEmpty { null }, o.getLong("nonce"), o.optBoolean("anime"))
        "novel" -> WebNovel(o.getString("source"), o.getString("path"), o.getString("name"), o.optString("cover").ifEmpty { null }, o.getLong("nonce"))
        "web" -> WebPage(o.getString("url"), o.getString("title"), o.getLong("nonce"))
        else -> null
    }
}.getOrNull()

// Comics' sources are Mihon's extensions; anime's, Aniyomi's (each with its own Browse choices).
private fun SylphApplication.extOf(anime: Boolean) = if (anime) aniyomi else tachiyomi
private fun SylphApplication.novelsOf(anime: Boolean) = if (anime) aniyomiNovels else tachiyomiNovels
private fun SylphApplication.prefsOf(anime: Boolean) = if (anime) animeSourcePrefs else sourcePrefs

/** How a book is opened. */
private enum class Opened { TEXT, PAGES, VIDEO, AUDIO }

private suspend fun openedAs(app: SylphApplication, key: String): Opened = app.library.open(key).fold(
    { book ->
        when (book) {
            is PageBook -> Opened.PAGES
            is StreamBook -> if (book.entry.kind == MediaKind.AUDIOBOOK) Opened.AUDIO else Opened.VIDEO
            else -> Opened.TEXT
        }
    },
    { Opened.TEXT },
)

private enum class Tab(val label: String, val icon: ImageVector) {
    LIBRARY("Library", SylphIcons.Library),
    UPDATES("Updates", SylphIcons.NewReleases),
    HISTORY("History", SylphIcons.History),
    BROWSE("Browse", SylphIcons.Browse),
    MORE("More", SylphIcons.More),
}

/** App shell: tabs on the home screen; book details and the reader are pushed on top. */
@Composable
fun SylphApp(
    appearance: Appearance,
    store: AppearanceStore,
    onReplaySplash: () -> Unit,
    openRequest: StateFlow<OpenBook?> = MutableStateFlow(null),
    onOpenHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as SylphApplication
    val backStack = rememberSaveable(saver = BackStackSaver) { mutableStateListOf<Any>(Home) }
    val push: (Any) -> Unit = { backStack.add(it) }
    val storage by app.storageSettings.state.collectAsStateWithLifecycle()
    val mihonSources by app.tachiyomi.installed.collectAsStateWithLifecycle()
    val animeSources by app.aniyomi.installed.collectAsStateWithLifecycle()
    val comicSources = mihonSources + animeSources
    val sources by app.webNovels.extensions.installed.collectAsStateWithLifecycle()
    val downloadedOnly by app.modes.downloadedOnly.collectAsStateWithLifecycle()
    val incognito by app.modes.incognito.collectAsStateWithLifecycle()

    // First start: ask for a storage folder (or a backup to restore), like Mihon.
    if (!storage.onboarded) {
        StorageOnboarding(app)
        return
    }

    // A book opened from another app ("Open with", "Share"): shown on top of the library.
    val opening by openRequest.collectAsStateWithLifecycle()
    LaunchedEffect(opening) {
        val open = opening ?: return@LaunchedEffect
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        backStack.add(
            when {
                open.key == LibraryUpdateService.UPDATE_ERRORS -> UpdateErrorsRoute
                open.read -> Reader(open.key, null)
                else -> Details(open.key)
            },
        )
        onOpenHandled()
    }

    // Like Mihon: what's on shows above every page but the reader.
    val banners = (downloadedOnly || incognito) && backStack.lastOrNull() !is Reader
    Column(Modifier.fillMaxSize()) {
    if (banners) {
        Column(Modifier.fillMaxWidth().background(if (downloadedOnly) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            if (downloadedOnly) ModeBanner("Downloaded only", MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)
            if (incognito) ModeBanner("Incognito mode", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
        }
    }
    // After a migration: the search goes; the old book's pages become the new book's (or go).
    val afterMigration: (Any, MigrationState.Done) -> Unit = { route, done ->
        backStack.remove(route)
        val old = backStack.indexOfLast { it is Details && it.bookKey == done.from }
        if (old >= 0) backStack[old] = Details(done.to)
        if (done.replaced) backStack.removeAll { (it is Details && it.bookKey == done.from) || (it is Reader && it.bookKey == done.from) }
        Toast.makeText(
            context,
            if (done.replaced) "Migrated to “${done.title}”" else "Copied to “${done.title}”",
            Toast.LENGTH_SHORT,
        ).show()
    }
    // Comics are found at Mihon sources; novels at LNReader sources.
    val migrateSearch: (key: String, title: String) -> Any = { bookKey, title ->
        when {
            bookKey.startsWith("web:" + TachiyomiNovels.ANIME_PREFIX) -> ComicSearch(title, bookKey, anime = true)
            bookKey.startsWith("web:" + TachiyomiNovels.PREFIX) || app.library.isComic(bookKey) -> ComicSearch(title, bookKey)
            else -> GlobalSearch(title, migrateFrom = bookKey)
        }
    }

    NavDisplay(
        modifier = Modifier.weight(1f).then(if (banners) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier),
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<Home> {
                HomeScreen(app, push)
            }
            entry<Details> { key ->
                BookDetailsScreen(
                    repo = app.library,
                    session = app.listening,
                    preferences = app.libraryPrefs,
                    bookKey = key.bookKey,
                    onBack = { backStack.removeLastOrNull() },
                    onRead = { chapter -> push(Reader(key.bookKey, chapter)) },
                    onOpenAt = { chapter, block, char -> push(Reader(key.bookKey, chapter, block, char)) },
                    onAddListenShortcut = { book ->
                        if (!ListenShortcuts.pin(context, book)) {
                            Toast.makeText(context, "Your launcher doesn't support shortcuts", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenWebPage = { url, title -> push(WebPage(url, title)) },
                    onMigrate = if (sources.isNotEmpty() || comicSources.isNotEmpty()) {
                        { title -> push(migrateSearch(key.bookKey, title)) }
                    } else {
                        null
                    },
                    downloadedOnly = downloadedOnly,
                )
            }
            entry<Reader> { key ->
                // What opens the book depends on what it is: text, pages, or something to play.
                val opened by produceState<Opened?>(null, key.bookKey) { value = openedAs(app, key.bookKey) }
                when (opened) {
                    null -> Box(Modifier.fillMaxSize())
                    Opened.VIDEO -> VideoPlayerScreen(app.library, key.bookKey, key.chapter, onBack = { backStack.removeLastOrNull() })
                    Opened.AUDIO -> AudiobookScreen(app.audiobooks, key.bookKey, key.chapter, onBack = { backStack.removeLastOrNull() })
                    Opened.PAGES -> PageReaderScreen(
                        repo = app.library,
                        settings = app.pageSettings,
                        images = app.pageImages,
                        bookKey = key.bookKey,
                        chapter = key.chapter,
                        onBack = { backStack.removeLastOrNull() },
                        page = key.block,
                        onOpenWeb = { url, title -> push(WebPage(url, title)) },
                        hiddenScanlators = remember(key.bookKey) { app.libraryPrefs.excludedScanlators(key.bookKey) }
                            .collectAsStateWithLifecycle(emptySet()).value,
                    )
                    else -> ReaderScreen(
                        repo = app.library,
                        session = app.listening,
                        settingsStore = app.readerSettings,
                        bookKey = key.bookKey,
                        chapter = key.chapter,
                        onBack = { backStack.removeLastOrNull() },
                        block = key.block,
                        char = key.char,
                    )
                }
            }
            entry<AppearanceRoute> {
                SubScreen("Appearance", onBack = { backStack.removeLastOrNull() }) {
                    AppearanceScreen(appearance, store, onReplaySplash, showTitle = false)
                }
            }
            entry<DownloadsRoute> {
                SubScreen("Download queue", onBack = { backStack.removeLastOrNull() }) { DownloadQueueScreen(app.library) }
            }
            entry<SettingsRoute> {
                SubScreen("Settings", onBack = { backStack.removeLastOrNull() }) {
                    val prefs by app.libraryPrefs.values.collectAsStateWithLifecycle()
                    // Notifications off (denied, or never answered): a row to turn them on.
                    var notificationsOn by remember { mutableStateOf(notificationsAllowed(context)) }
                    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                        notificationsOn = notificationsAllowed(context)
                        onPauseOrDispose { }
                    }
                    SettingsScreen(
                        notificationsOn = notificationsOn,
                        onNotifications = {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        },
                        onAppearance = { push(AppearanceRoute) },
                        onSpeech = { push(SpeechRoute) },
                        onComicReader = { push(ComicReaderRoute) },
                        swipeRight = prefs.swipeRight.label,
                        swipeLeft = prefs.swipeLeft.label,
                        swipeChoices = ChapterSwipeAction.entries.map { it.label },
                        onSwipe = { right, label ->
                            val action = ChapterSwipeAction.entries.first { it.label == label }
                            app.libraryPrefs.update { if (right) it.copy(swipeRight = action) else it.copy(swipeLeft = action) }
                        },
                        startTab = Tab.entries.firstOrNull { it.name == prefs.startTab }?.label ?: Tab.LIBRARY.label,
                        startTabs = Tab.entries.map { it.label },
                        onStartTab = { label ->
                            val chosen = Tab.entries.first { it.label == label }
                            app.libraryPrefs.update { it.copy(startTab = chosen.name) }
                        },
                        shelves = prefs.shelves,
                        onShelf = { shelf, on ->
                            app.libraryPrefs.update { p ->
                                val next = if (on) p.shelves + shelf else p.shelves - shelf
                                if (next.isEmpty()) {
                                    p
                                } else {
                                    // Leaving a turned-off library: show one still on.
                                    p.copy(shelves = next, shelf = if (p.shelf in next) p.shelf else Shelf.entries.first { it in next })
                                }
                            }
                        },
                    )
                }
            }
            entry<CategoriesRoute> {
                val shelf = app.libraryPrefs.values.collectAsStateWithLifecycle().value.shelf
                SubScreen("${shelf.label} categories", onBack = { backStack.removeLastOrNull() }) { CategoriesScreen(app.library, shelf) }
            }
            entry<UpdateErrorsRoute> {
                // Repository lists from before 0.6.5 don't say which source is whose: read them again.
                LaunchedEffect(Unit) { if (app.tachiyomi.repositoriesLackIds()) runCatching { app.tachiyomi.refreshRepositories() } }
                val errors by app.libraryUpdater.allErrors.collectAsStateWithLifecycle(emptyList())
                SubScreen(if (errors.isEmpty()) "Library update errors" else "Library update errors (${errors.size})", onBack = { backStack.removeLastOrNull() }) {
                    UpdateErrorsScreen(
                        app.library,
                        app.libraryUpdater,
                        onOpenBook = { push(Details(it)) },
                        onMigrate = if (comicSources.isNotEmpty() || sources.isNotEmpty()) { { key, title -> push(migrateSearch(key, title)) } } else null,
                        onWebView = { key ->
                            val source = key.removePrefix("web:").substringBefore(':')
                            val novels = app.webNovels.extensionSourcesOf(source)
                            val site = novels?.id(source)?.let(novels::siteUrl)
                            if (site != null) push(WebPage(site, app.library.onlineSourceName(key) ?: "Source"))
                        },
                    )
                }
            }
            entry<ComicReaderRoute> {
                SubScreen("Comic reader", onBack = { backStack.removeLastOrNull() }) { ComicReaderSettingsScreen(app.pageSettings) }
            }
            entry<SpeechRoute> {
                SubScreen("Text-to-speech", onBack = { backStack.removeLastOrNull() }) { SpeechSettingsScreen(app.speechSettings) }
            }
            entry<StatisticsRoute> {
                SubScreen("Statistics", onBack = { backStack.removeLastOrNull() }) { StatisticsScreen(app.library) }
            }
            entry<DataRoute> {
                SubScreen("Data and storage", onBack = { backStack.removeLastOrNull() }) { DataScreen(app) }
            }
            entry<AboutRoute> {
                SubScreen("About", onBack = { backStack.removeLastOrNull() }) {
                    AboutScreen(onOpenLicenses = { push(LicensesRoute) }, onOpenPrivacy = { push(PrivacyRoute) })
                }
            }
            entry<LicensesRoute> {
                SubScreen("Open source licenses", onBack = { backStack.removeLastOrNull() }) { LicensesScreen() }
            }
            entry<CatalogueFeed> { key ->
                FeedScreen(
                    browse = app.browse,
                    catalogueId = key.catalogueId,
                    url = key.url,
                    title = key.title,
                    onBack = { backStack.removeLastOrNull() },
                    onOpenFeed = { url, title -> push(CatalogueFeed(key.catalogueId, url, title)) },
                    onOpenPublication = { editions -> push(CataloguePublication(key.catalogueId, editions)) },
                    onOpenBook = { push(Details(it)) },
                )
            }
            entry<CataloguePublication> { key ->
                PublicationScreen(
                    browse = app.browse,
                    editions = key.editions,
                    onBack = { backStack.removeLastOrNull() },
                    onOpenFeed = { url, title -> push(CatalogueFeed(key.catalogueId, url, title)) },
                    onOpenBook = { push(Details(it)) },
                )
            }
            entry<WebSource> { key ->
                WebSourceScreen(
                    web = app.webNovels,
                    sourceId = key.sourceId,
                    onBack = { backStack.removeLastOrNull() },
                    onOpenNovel = { novel -> push(WebNovel(key.sourceId, novel.path, novel.name, novel.cover)) },
                    onOpenSite = { url, title -> push(WebPage(url, title)) },
                    latest = key.latest,
                )
            }
            entry<GlobalSearch> { key ->
                GlobalSearchScreen(
                    web = app.webNovels,
                    prefs = app.sourcePrefs,
                    initialQuery = key.query,
                    migrateFrom = key.migrateFrom,
                    onBack = { backStack.removeLastOrNull() },
                    onOpenNovel = { source, novel -> push(WebNovel(source, novel.path, novel.name, novel.cover)) },
                    onOpenSource = { source ->
                        app.sourcePrefs.used(SourcePreferences.web(source))
                        push(WebSource(source))
                    },
                    onMigrated = { done -> afterMigration(key, done) },
                )
            }
            entry<ComicRepositories> { key ->
                ComicRepositoriesScreen(app.extOf(key.anime), onBack = { backStack.removeLastOrNull() })
            }
            entry<ExtensionSettings> { key ->
                ExtensionSettingsScreen(app.extOf(key.anime), key.sourceId, onBack = { backStack.removeLastOrNull() })
            }
            entry<ComicSearch> { key ->
                ComicSearchScreen(
                    web = app.webNovels,
                    extensions = app.extOf(key.anime),
                    novels = app.novelsOf(key.anime),
                    prefs = app.prefsOf(key.anime),
                    initialQuery = key.query,
                    migrateFrom = key.migrateFrom,
                    onBack = { backStack.removeLastOrNull() },
                    onOpen = { id, url, title, cover -> push(ComicEntry(id, url, title, cover, anime = key.anime)) },
                    onOpenSource = { id -> push(ComicSource(id, anime = key.anime)) },
                    onMigrated = { done -> afterMigration(key, done) },
                )
            }
            entry<ComicSource> { key ->
                val keys by app.webNovels.libraryKeys.collectAsStateWithLifecycle(emptySet())
                ComicSourceScreen(
                    novels = app.novelsOf(key.anime),
                    libraryKeys = keys,
                    sourceId = key.sourceId,
                    latest = key.latest,
                    onBack = { backStack.removeLastOrNull() },
                    onOpen = { url, title, cover -> push(ComicEntry(key.sourceId, url, title, cover, anime = key.anime)) },
                    onWebView = { url, title -> push(WebPage(url, title)) },
                )
            }
            entry<ComicEntry> { key ->
                ComicEntryScreen(
                    web = app.webNovels,
                    novels = app.novelsOf(key.anime),
                    sourceId = key.sourceId,
                    url = key.url,
                    title = key.title,
                    cover = key.cover,
                    onBack = { backStack.removeLastOrNull() },
                    onOpenBook = { backStack[backStack.lastIndex] = Details(it) },
                )
            }
            entry<MigrateSource> { key ->
                MigrateSourceScreen(
                    web = app.webNovels,
                    sourceId = key.sourceId,
                    onBack = { backStack.removeLastOrNull() },
                    onMigrate = { book -> push(migrateSearch(book.key, book.title)) },
                    shelf = app.libraryPrefs.values.collectAsStateWithLifecycle().value.shelf,
                )
            }
            entry<WebNovel> { key ->
                WebNovelScreen(
                    web = app.webNovels,
                    sourceId = key.sourceId,
                    path = key.path,
                    name = key.name,
                    cover = key.cover,
                    onBack = { backStack.removeLastOrNull() },
                    onOpenBook = { push(Details(it)) },
                    onOpenSite = { url, title -> push(WebPage(url, title)) },
                )
            }
            entry<WebPage> { key ->
                val headers = remember(key.url) { app.tachiyomi.webHeaders(key.url) ?: app.aniyomi.webHeaders(key.url) ?: emptyMap() }
                WebPageScreen(key.url, key.title, app.webUserAgent, onBack = { backStack.removeLastOrNull() }, headers = headers)
            }
            entry<PrivacyRoute> {
                SubScreen("Privacy policy", onBack = { backStack.removeLastOrNull() }) { PrivacyPolicyScreen() }
            }
        },
    )

    }

    // The first time speech plays while battery optimisation still applies, ask to be left out.
    val listen by app.listening.state.collectAsStateWithLifecycle()
    BackgroundListeningPrompt(playing = listen.status == PlaybackStatus.PLAYING)

    // Speech that stops with an error (no speech engine, the engine failed) says why, wherever
    // the user is; the mini player and the reader's controls just disappear otherwise.
    val speechError = listen.error
    LaunchedEffect(speechError) {
        if (speechError != null) Toast.makeText(context, "Speech stopped: $speechError", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun HomeScreen(
    app: SylphApplication,
    push: (Any) -> Unit,
) {
    val libraryPrefs by app.libraryPrefs.values.collectAsStateWithLifecycle()
    // Sylph opens on the start screen (More › Settings); Back from another tab returns to it,
    // and Back there leaves the app.
    val startTab = Tab.entries.firstOrNull { it.name == libraryPrefs.startTab } ?: Tab.LIBRARY
    var tab by rememberSaveable { mutableStateOf(startTab) }
    BackHandler(enabled = tab != startTab) { tab = startTab }
    val homeScope = rememberCoroutineScope()
    val homeContext = LocalContext.current
    // As TachiyomiSY's resume: a finished chapter goes on to the next one, and with none left
    // says so instead of opening the end of the last one again.
    val resume: (String, Int?) -> Unit = { key, chapter ->
        homeScope.launch {
            val book = app.library.book(key).first()
            val at = chapter ?: app.library.progress(key)?.chapterIndex
            val readable = book != null && (book.kind == MediaKind.MANGA || book.kind == MediaKind.NOVEL)
            val finished = at != null && readable && app.library.chapterProgress(key, at)?.read == true
            when {
                !finished -> push(Reader(key, at))
                at!! + 1 < book!!.chapterCount -> push(Reader(key, at + 1))
                else -> Toast.makeText(homeContext, "No new chapters found", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val listen by app.listening.state.collectAsStateWithLifecycle()
    val audiobook by app.audiobooks.state.collectAsStateWithLifecycle()
    val shelf = libraryPrefs.shelf
    // As TachiyomiSY: the Updates tab counts the unread chapters found since it was last opened.
    val updates by app.library.updates.collectAsStateWithLifecycle(emptyList())
    val unseenUpdates = updates.count { !it.read && it.foundAt > libraryPrefs.updatesSeenAt && Shelf.of(it.kind) == shelf }
    NotificationPermission(
        busy = app.library.downloads.collectAsStateWithLifecycle().value.isNotEmpty() || listen.isActive || audiobook.active ||
            app.libraryUpdater.progress.collectAsStateWithLifecycle().value != null,
    )
    LaunchedEffect(tab, updates.size) {
        if (tab == Tab.UPDATES) app.libraryPrefs.update { it.copy(updatesSeenAt = System.currentTimeMillis()) }
    }
    var switching by remember { mutableStateOf(false) }

    Scaffold(
        bottomBar = {
            Column {
                if (audiobook.active && !listen.isActive) {
                    AudiobookBar(
                        audiobook,
                        onOpen = { audiobook.key?.let { push(Reader(it, null)) } },
                        onTogglePause = app.audiobooks::toggle,
                        onStop = app.audiobooks::stop,
                    )
                }
                if (listen.isActive) {
                    MiniPlayer(
                        listen,
                        onOpen = { listen.entry?.let { push(Reader(it.key, listen.installmentIndex)) } },
                        onTogglePause = app.listening::togglePause,
                        onStop = app.listening::stop,
                    )
                }
                NavigationBar {
                    Tab.entries.forEach { dest ->
                        val library = dest == Tab.LIBRARY
                        NavigationBarItem(
                            selected = tab == dest,
                            // Like Mihon forks: Library again switches between novels, comics and anime.
                            // Tapping the tab you're on, as in TachiyomiSY: Library switches libraries,
                            // Updates opens the download queue, History resumes the last series read.
                            onClick = {
                                when {
                                    tab != dest -> tab = dest
                                    library -> switching = true
                                    dest == Tab.UPDATES -> push(DownloadsRoute)
                                    dest == Tab.HISTORY -> homeScope.launch {
                                        val last = app.library.history.first().firstOrNull { Shelf.of(it.kind) == shelf }
                                        if (last == null) {
                                            Toast.makeText(homeContext, "Nothing read yet", Toast.LENGTH_SHORT).show()
                                        } else {
                                            resume(last.bookKey, last.chapterIndex)
                                        }
                                    }
                                }
                            },
                            icon = {
                                Box {
                                    if (dest == Tab.UPDATES && unseenUpdates > 0) {
                                        BadgedBox(badge = { Badge { Text(if (unseenUpdates > 99) "99+" else "$unseenUpdates") } }) {
                                            Icon(dest.icon, contentDescription = null)
                                        }
                                    } else {
                                        Icon(dest.icon, contentDescription = null)
                                    }
                                    if (library) {
                                        DropdownMenu(expanded = switching, onDismissRequest = { switching = false }) {
                                            for (s in Shelf.entries.filter { it in libraryPrefs.shelves }) {
                                                DropdownMenuItem(
                                                    text = { Text(s.label) },
                                                    leadingIcon = { if (s == shelf) Icon(SylphIcons.Check, contentDescription = null) },
                                                    onClick = {
                                                        switching = false
                                                        app.libraryPrefs.update { it.copy(shelf = s) }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            label = { Text(if (library) shelf.label else dest.label) },
                            modifier = if (library) {
                                Modifier.semantics { onClick(label = "Switch library") { switching = true; true } }
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                Tab.LIBRARY -> LibraryScreen(
                    updater = app.libraryUpdater,
                    repo = app.library,
                    preferences = app.libraryPrefs,
                    modes = app.modes,
                    onOpenBook = { push(Details(it)) },
                    onContinue = { resume(it, null) },
                )
                Tab.UPDATES -> UpdatesScreen(
                    app.library,
                    app.libraryUpdater,
                    shelf = shelf,
                    onOpen = { key, chapter -> push(Reader(key, chapter)) },
                    onOpenBook = { push(Details(it)) },
                    swipeRight = libraryPrefs.swipeRight,
                    swipeLeft = libraryPrefs.swipeLeft,
                )
                Tab.HISTORY -> HistoryScreen(app.library, onOpen = resume, onOpenBook = { push(Details(it)) }, shelf = shelf)
                Tab.BROWSE -> BrowseScreen(
                    app.browse,
                    app.webNovels,
                    app.prefsOf(shelf == Shelf.ANIME),
                    onOpen = { c -> push(CatalogueFeed(c.id, c.url, c.title)) },
                    onOpenSource = { id, latest -> push(WebSource(id, latest)) },
                    onGlobalSearch = { push(GlobalSearch("")) },
                    onMigrateSource = { push(MigrateSource(it)) },
                    shelf = shelf,
                    comics = app.extOf(shelf == Shelf.ANIME),
                    onOpenComicSource = { id, latest -> push(ComicSource(id, latest, anime = shelf == Shelf.ANIME)) },
                    onComicSearch = { push(ComicSearch("", anime = shelf == Shelf.ANIME)) },
                    onComicSettings = { push(ExtensionSettings(it, anime = shelf == Shelf.ANIME)) },
                    onComicRepositories = { push(ComicRepositories(anime = shelf == Shelf.ANIME)) },
                    onOpenComic = { id, url, title, cover -> push(ComicEntry(id, url, title, cover, anime = shelf == Shelf.ANIME)) },
                )
                Tab.MORE -> {
                    val downloads by app.library.downloads.collectAsStateWithLifecycle()
                    val context = LocalContext.current
                    MoreScreen(
                        modes = app.modes,
                        onDownloads = { push(DownloadsRoute) },
                        onCategories = { push(CategoriesRoute) },
                        onStatistics = { push(StatisticsRoute) },
                        onUpdateErrors = { push(UpdateErrorsRoute) },
                        updateErrors = app.libraryUpdater.allErrors.collectAsStateWithLifecycle(emptyList()).value.size,
                        onData = { push(DataRoute) },
                        onSettings = { push(SettingsRoute) },
                        onAbout = { push(AboutRoute) },
                        onHelp = {
                            runCatching {
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("${SylphLinks.REPOSITORY}#readme")))
                            }
                        },
                        downloading = downloads.size,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeBanner(text: String, color: Color, onColor: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = onColor,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().background(color).padding(vertical = 3.dp),
    )
}

@Composable
private fun AudiobookBar(state: AudiobookState, onOpen: () -> Unit, onTogglePause: () -> Unit, onStop: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCover(state.coverUrl?.let { Uri.parse(it).path }, state.title, Modifier.width(32.dp).aspectRatio(1f), corner = 4.dp)
            Column(Modifier.weight(1f)) {
                Text(state.chapters.getOrNull(state.chapter)?.title.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onTogglePause) {
                Icon(if (state.playing) SylphIcons.Pause else SylphIcons.Play, contentDescription = if (state.playing) "Pause" else "Play")
            }
            IconButton(onClick = onStop) { Icon(SylphIcons.Close, contentDescription = "Stop the audiobook") }
        }
    }
}

@Composable
private fun MiniPlayer(listen: ListenState, onOpen: () -> Unit, onTogglePause: () -> Unit, onStop: () -> Unit) {
    val entry = listen.entry ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCover(entry.coverUrl?.let { Uri.parse(it).path }, entry.title, Modifier.width(32.dp).aspectRatio(2f / 3f), corner = 4.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        listen.installment?.title.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        entry.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val playing = listen.status == PlaybackStatus.PLAYING || listen.status == PlaybackStatus.BUFFERING
                IconButton(onClick = onTogglePause) {
                    Icon(if (playing) SylphIcons.Pause else SylphIcons.Play, contentDescription = if (playing) "Pause" else "Play")
                }
                IconButton(onClick = onStop) { Icon(SylphIcons.Close, contentDescription = "Stop listening") }
            }
        }
    }
}

/**
 * Android 13+ hides the notifications of downloads, read-aloud and audiobooks until the app may
 * post them: asked once, the first time one of them starts.
 */
private fun notificationsAllowed(context: android.content.Context): Boolean =
    androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()

@Composable
private fun NotificationPermission(busy: Boolean) {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("modes", android.content.Context.MODE_PRIVATE) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(busy) {
        if (!busy || prefs.getBoolean("askedNotifications", false)) return@LaunchedEffect
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            prefs.edit().putBoolean("askedNotifications", true).apply()
            launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
