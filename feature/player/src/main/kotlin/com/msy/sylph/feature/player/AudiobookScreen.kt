@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.player

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons

/** An audiobook: cover, chapter, position, ±30 s, chapters, speed and a sleep timer. */
@Composable
fun AudiobookScreen(books: Audiobooks, bookKey: String, chapter: Int?, onBack: () -> Unit) {
    val state by books.state.collectAsStateWithLifecycle()
    var chapters by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    LaunchedEffect(bookKey, chapter) {
        if (state.key != bookKey || chapter != null && chapter != state.chapter) books.play(bookKey, chapter)
    }
    val here = state.key == bookKey

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(if (here) state.title else "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = { chapters = true }, enabled = here) { Icon(SylphIcons.Contents, contentDescription = "Chapters") }
                    IconButton(onClick = {
                        books.stop()
                        onBack()
                    }, enabled = here) { Icon(SylphIcons.Stop, contentDescription = "Stop") }
                },
            )
            if (!here) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    state.error?.let { Text(it, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp)) } ?: CircularProgressIndicator()
                }
                return@Column
            }
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookCover(state.coverUrl?.let { Uri.parse(it).path }, state.title, Modifier.fillMaxWidth(0.62f).aspectRatio(1f), corner = 12.dp)
                Spacer(Modifier.height(4.dp))
                Text(
                    state.chapters.getOrNull(state.chapter)?.title.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.authors.isNotEmpty()) {
                    Text(state.authors.joinToString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "Chapter ${state.chapter + 1} of ${state.chapters.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                var dragging by remember { mutableStateOf(false) }
                var dragged by remember { mutableFloatStateOf(0f) }
                val duration = state.durationMs.coerceAtLeast(1)
                Slider(
                    value = if (dragging) dragged else (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = {
                        dragging = true
                        dragged = it
                    },
                    onValueChangeFinished = {
                        books.seekTo((dragged * duration).toLong())
                        dragging = false
                    },
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(clock(if (dragging) (dragged * duration).toLong() else state.positionMs), style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    Text(clock(state.durationMs), style = MaterialTheme.typography.labelMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconButton(onClick = { books.chapter(state.chapter - 1) }, enabled = state.chapter > 0) {
                        Icon(SylphIcons.SkipPrevious, contentDescription = "Previous chapter")
                    }
                    TextButton(onClick = { books.skip(-Audiobooks.SKIP_MS) }) { Text("−30 s") }
                    FilledIconButton(onClick = books::toggle, modifier = Modifier.size(64.dp)) {
                        Icon(if (state.playing) SylphIcons.Pause else SylphIcons.Play, contentDescription = if (state.playing) "Pause" else "Play", modifier = Modifier.size(32.dp))
                    }
                    TextButton(onClick = { books.skip(Audiobooks.SKIP_MS) }) { Text("+30 s") }
                    IconButton(onClick = { books.chapter(state.chapter + 1) }, enabled = state.chapter < state.chapters.lastIndex) {
                        Icon(SylphIcons.SkipNext, contentDescription = "Next chapter")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        TextButton(onClick = { speedMenu = true }) { Text("Speed ${"%.2f".format(state.speed).trimEnd('0').trimEnd('.')}×") }
                        DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                            for (s in SPEEDS) {
                                DropdownMenuItem(text = { Text("${s}×") }, onClick = {
                                    speedMenu = false
                                    books.setSpeed(s)
                                })
                            }
                        }
                    }
                    Column {
                        TextButton(onClick = { sleepMenu = true }) {
                            Icon(SylphIcons.Timer, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text(state.sleepAt?.let { "Sleep ${((it - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min" } ?: "Sleep timer")
                        }
                        DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
                            for (m in SLEEP_MINUTES) {
                                DropdownMenuItem(text = { Text("$m minutes") }, onClick = {
                                    sleepMenu = false
                                    books.sleepIn(m)
                                })
                            }
                            if (state.sleepAt != null) {
                                DropdownMenuItem(text = { Text("Turn off") }, onClick = {
                                    sleepMenu = false
                                    books.sleepIn(null)
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    if (chapters) {
        ModalBottomSheet(onDismissRequest = { chapters = false }) {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = (state.chapter - 2).coerceAtLeast(0))
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                itemsIndexed(state.chapters) { i, c ->
                    Text(
                        "${i + 1}. ${c.title}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (i == state.chapter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().clickable {
                            books.chapter(i)
                            chapters = false
                        }.padding(horizontal = 24.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}

internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private val SPEEDS = listOf(0.75f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
private val SLEEP_MINUTES = listOf(5, 10, 15, 30, 45, 60, 90)
