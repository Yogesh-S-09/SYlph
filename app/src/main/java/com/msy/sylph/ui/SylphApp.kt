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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.feature.library.BookDetailsScreen
import com.msy.sylph.feature.library.HistoryScreen
import com.msy.sylph.feature.library.LibraryScreen
import com.msy.sylph.feature.reader.ReaderScreen
import com.msy.sylph.playback.ListenState
import com.msy.sylph.settings.Appearance
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.shortcut.ListenShortcuts
import com.msy.sylph.ui.settings.AppearanceScreen

/** Navigation destinations. */
private data object Home
private data class Details(val bookKey: String)
private data class Reader(val bookKey: String, val chapter: Int?)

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

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<Home> {
                HomeScreen(app, appearance, store, onReplaySplash, push)
            }
            entry<Details> { key ->
                BookDetailsScreen(
                    repo = app.library,
                    session = app.listening,
                    bookKey = key.bookKey,
                    onBack = { backStack.removeLastOrNull() },
                    onRead = { chapter -> push(Reader(key.bookKey, chapter)) },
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
                )
            }
        },
    )
}

@Composable
private fun HomeScreen(
    app: SylphApplication,
    appearance: Appearance,
    store: AppearanceStore,
    onReplaySplash: () -> Unit,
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
                    onOpenBook = { push(Details(it)) },
                    onContinue = { push(Reader(it, null)) },
                )
                Tab.HISTORY -> HistoryScreen(app.library, onOpen = { key, chapter -> push(Reader(key, chapter)) })
                Tab.BROWSE -> ComingSoon(
                    "Browse",
                    "Sources arrive in Phase 5: OPDS catalogues, then extensions for novels, manga and video.",
                )
                Tab.MORE -> AppearanceScreen(appearance, store, onReplaySplash)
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

@Composable
private fun ComingSoon(title: String, message: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SylphLogo(Modifier.size(112.dp), showBadge = true)
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
