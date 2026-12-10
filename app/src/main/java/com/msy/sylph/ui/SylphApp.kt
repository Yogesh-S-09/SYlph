package com.msy.sylph.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.msy.sylph.SylphApplication
import com.msy.sylph.about.AboutScreen
import com.msy.sylph.about.LicensesScreen
import com.msy.sylph.about.PrivacyPolicyScreen
import com.msy.sylph.ui.more.DataScreen
import com.msy.sylph.ui.more.MoreScreen
import com.msy.sylph.ui.more.StatisticsScreen
import com.msy.sylph.ui.more.StorageOnboarding
import com.msy.sylph.ui.more.SubScreen
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.feature.browse.BrowseScreen
import com.msy.sylph.feature.browse.FeedScreen
import com.msy.sylph.feature.browse.PublicationScreen
import com.msy.sylph.feature.library.BookDetailsScreen
import com.msy.sylph.feature.library.CategoriesScreen
import com.msy.sylph.feature.library.HistoryScreen
import com.msy.sylph.feature.library.LibraryScreen
import com.msy.sylph.feature.reader.BackgroundListeningPrompt
import com.msy.sylph.feature.reader.ReaderScreen
import com.msy.sylph.feature.reader.SpeechSettingsScreen
import com.msy.sylph.playback.ListenState
import com.msy.sylph.source.opds.OpdsEntry
import com.msy.sylph.settings.Appearance
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.shortcut.ListenShortcuts
import com.msy.sylph.ui.settings.AppearanceScreen

/** Navigation destinations. */
private data object Home
private data class Details(val bookKey: String)
private data class Reader(val bookKey: String, val chapter: Int?, val block: Int? = null, val char: Int? = null)
private data object AppearanceRoute
private data object CategoriesRoute
private data object SpeechRoute
private data object StatisticsRoute
private data object DataRoute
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

private enum class Tab(val label: String, val icon: ImageVector) {
    LIBRARY("Library", SylphIcons.Library),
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
) {
    val context = LocalContext.current
    val app = context.applicationContext as SylphApplication
    val backStack = remember { mutableStateListOf<Any>(Home) }
    val push: (Any) -> Unit = { backStack.add(it) }
    val storage by app.storageSettings.state.collectAsStateWithLifecycle()

    // First start: ask for a storage folder (or a backup to restore), like Mihon.
    if (!storage.onboarded) {
        StorageOnboarding(app)
        return
    }

    NavDisplay(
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
                )
            }
            entry<Reader> { key ->
                ReaderScreen(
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
            entry<AppearanceRoute> {
                SubScreen("Appearance", onBack = { backStack.removeLastOrNull() }) {
                    AppearanceScreen(appearance, store, onReplaySplash, showTitle = false)
                }
            }
            entry<CategoriesRoute> {
                SubScreen("Categories", onBack = { backStack.removeLastOrNull() }) { CategoriesScreen(app.library) }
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
            entry<PrivacyRoute> {
                SubScreen("Privacy policy", onBack = { backStack.removeLastOrNull() }) { PrivacyPolicyScreen() }
            }
        },
    )

    // The first time speech plays while battery optimisation still applies, ask to be left out.
    val listen by app.listening.state.collectAsStateWithLifecycle()
    BackgroundListeningPrompt(playing = listen.status == PlaybackStatus.PLAYING)
}

@Composable
private fun HomeScreen(
    app: SylphApplication,
    push: (Any) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.LIBRARY) }
    val listen by app.listening.state.collectAsStateWithLifecycle()

    Scaffold(
        bottomBar = {
            Column {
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
                        NavigationBarItem(
                            selected = tab == dest,
                            onClick = { tab = dest },
                            icon = { Icon(dest.icon, contentDescription = null) },
                            label = { Text(dest.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                Tab.LIBRARY -> LibraryScreen(
                    repo = app.library,
                    preferences = app.libraryPrefs,
                    onOpenBook = { push(Details(it)) },
                    onContinue = { push(Reader(it, null)) },
                )
                Tab.HISTORY -> HistoryScreen(app.library, onOpen = { key, chapter -> push(Reader(key, chapter)) })
                Tab.BROWSE -> BrowseScreen(app.browse, onOpen = { c -> push(CatalogueFeed(c.id, c.url, c.title)) })
                Tab.MORE -> MoreScreen(
                    onAppearance = { push(AppearanceRoute) },
                    onCategories = { push(CategoriesRoute) },
                    onSpeech = { push(SpeechRoute) },
                    onStatistics = { push(StatisticsRoute) },
                    onData = { push(DataRoute) },
                    onAbout = { push(AboutRoute) },
                )
            }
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
