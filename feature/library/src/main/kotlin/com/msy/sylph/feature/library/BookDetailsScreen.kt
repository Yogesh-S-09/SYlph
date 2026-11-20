package com.msy.sylph.feature.library

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.ChapterProgress
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Installment
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class BookDetailsViewModel(
    private val repo: LibraryRepository,
    private val session: ListeningSession,
    val bookKey: String,
) : ViewModel() {
    val book: StateFlow<LibraryBook?> = repo.book(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val chapterProgress: StateFlow<Map<Int, ChapterProgress>> =
        repo.chapterProgress(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val listen: StateFlow<ListenState> = session.state

    private val _chapters = MutableStateFlow<List<Installment>?>(null)
    val chapters: StateFlow<List<Installment>?> = _chapters.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            repo.open(bookKey)
                .onSuccess { _chapters.value = it.installments }
                .onFailure { _error.value = it.message ?: "Cannot open this book" }
        }
    }

    /**
     * Listen from the book's saved position, or from where [chapter] was left off (its
     * start if it is finished or new).
     */
    fun listen(chapter: Int? = null) {
        viewModelScope.launch {
            val progress = repo.progress(bookKey)
            val result = if (chapter == null && progress != null) {
                session.play(bookKey, progress.chapterIndex, progress.blockIndex, progress.charOffset)
            } else {
                val index = chapter ?: 0
                val cp = repo.chapterProgress(bookKey, index)?.takeIf { !it.read }
                session.play(bookKey, index, cp?.blockIndex ?: 0, cp?.charOffset ?: 0)
            }
            result.onFailure { _error.value = it.message }
        }
    }

    /** Mark a chapter read, or unread so it starts over (long-press, like Mihon). */
    fun toggleRead(chapter: Int) {
        val read = chapterProgress.value[chapter]?.read == true
        viewModelScope.launch { repo.setChapterRead(bookKey, chapter, !read) }
    }
}

/**
 * Book details: cover and metadata, resume / listen, and a chapter navigator — a seek
 * bar over the chapters plus "go to chapter number" — above the full chapter list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailsScreen(
    repo: LibraryRepository,
    session: ListeningSession,
    bookKey: String,
    onBack: () -> Unit,
    /** Open the reader; null chapter = resume where the reader left off. */
    onRead: (chapterIndex: Int?) -> Unit,
    /** Pin a home-screen shortcut that listens to this book in the background (null = not offered). */
    onAddListenShortcut: ((LibraryBook) -> Unit)? = null,
) {
    val vm: BookDetailsViewModel = viewModel(key = bookKey) { BookDetailsViewModel(repo, session, bookKey) }
    val book by vm.book.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val chapterProgress by vm.chapterProgress.collectAsStateWithLifecycle()
    val listen by vm.listen.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(book?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
            actions = {
                val b = book
                if (onAddListenShortcut != null && b != null) {
                    var open by remember { mutableStateOf(false) }
                    IconButton(onClick = { open = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(
                            text = { Text("Add listening shortcut to home screen") },
                            leadingIcon = { Icon(SylphIcons.Listen, contentDescription = null) },
                            onClick = {
                                open = false
                                onAddListenShortcut(b)
                            },
                        )
                    }
                }
            },
        )
        val b = book
        val list = chapters
        if (b == null || list == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error) else CircularProgressIndicator()
            }
            return@Column
        }

        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val resumeChapter = b.progressChapter
        val listeningHere = listen.entry?.key == bookKey && listen.isActive
        var selected by remember(bookKey) { mutableFloatStateOf((resumeChapter ?: 0).toFloat()) }
        val headerItems = 2 // header + navigator

        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            item(key = "header") {
                Header(b, onRead = { onRead(null) }, onListen = { vm.listen() }, listening = listeningHere)
            }
            item(key = "navigator") {
                ChapterNavigator(
                    chapters = list,
                    selected = selected.roundToInt().coerceIn(0, (list.size - 1).coerceAtLeast(0)),
                    onSeek = { value ->
                        selected = value
                        scope.launch { listState.scrollToItem(headerItems + value.roundToInt(), -200) }
                    },
                    onOpen = { onRead(it) },
                )
            }
            itemsIndexed(list, key = { _, it -> it.key }) { index, chapter ->
                ChapterRow(
                    index = index,
                    chapter = chapter,
                    progress = chapterProgress[index],
                    selected = index == selected.roundToInt(),
                    resume = index == resumeChapter,
                    listening = listeningHere && listen.installmentIndex == index,
                    onOpen = { onRead(index) },
                    onListen = { vm.listen(index) },
                    onToggleRead = { vm.toggleRead(index) },
                )
            }
        }
    }
}

@Composable
private fun Header(book: LibraryBook, onRead: () -> Unit, onListen: () -> Unit, listening: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BookCover(book.coverPath, book.title, Modifier.width(112.dp).aspectRatio(2f / 3f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (book.authors.isNotEmpty()) {
                    Text(
                        book.authors.joinToString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(progressLabel(book), style = MaterialTheme.typography.bodySmall)
                if (book.started) {
                    LinearProgressIndicator(progress = { book.bookFraction }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRead, modifier = Modifier.weight(1f)) {
                Icon(SylphIcons.Read, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (book.started) "Continue · Ch ${book.progressChapter!! + 1}" else "Start reading")
            }
            OutlinedButton(onClick = onListen, enabled = !listening) {
                Icon(SylphIcons.Listen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (listening) "Listening" else "Listen")
            }
        }
        book.description?.takeIf { it.isNotBlank() }?.let { description ->
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.animateContentSize().clickable { expanded = !expanded },
            )
        }
    }
}

@Composable
private fun ChapterNavigator(
    chapters: List<Installment>,
    selected: Int,
    onSeek: (Float) -> Unit,
    onOpen: (Int) -> Unit,
) {
    val count = chapters.size
    var number by remember { mutableStateOf("") }
    var numberError by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    fun jump() {
        val n = number.trim().toIntOrNull()
        if (n == null || n !in 1..count) {
            numberError = true
        } else {
            numberError = false
            focus.clearFocus()
            onOpen(n - 1)
        }
    }

    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Chapters · $count", style = MaterialTheme.typography.titleMedium)
            if (count > 1) {
                Text(
                    "Chapter ${selected + 1}: ${chapters.getOrNull(selected)?.title.orEmpty()}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = selected.toFloat(),
                    onValueChange = onSeek,
                    valueRange = 0f..(count - 1).toFloat(),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text("1", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                    Text("$count", style = MaterialTheme.typography.labelSmall)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = number,
                    onValueChange = { v ->
                        number = v.filter(Char::isDigit).take(5)
                        numberError = false
                    },
                    label = { Text("Go to chapter #") },
                    placeholder = { Text("1–$count") },
                    isError = numberError,
                    supportingText = if (numberError) { { Text("Enter 1 to $count") } } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { jump() }),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = { jump() }) { Text("Go") }
            }
            if (count > 1) {
                TextButton(onClick = { onOpen(selected) }) {
                    Icon(SylphIcons.Read, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Read chapter ${selected + 1}")
                }
            }
        }
    }
}

/**
 * One chapter: finished chapters fade to low opacity with a check, part-read ones show
 * how far they got. Tap to read (resuming inside the chapter), long-press to mark read /
 * unread.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    index: Int,
    chapter: Installment,
    progress: ChapterProgress?,
    selected: Boolean,
    resume: Boolean,
    listening: Boolean,
    onOpen: () -> Unit,
    onListen: () -> Unit,
    onToggleRead: () -> Unit,
) {
    val read = progress?.read == true
    val partial = progress != null && !read && progress.furthest > 0f
    ListItem(
        leadingContent = {
            Text(
                "${index + 1}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(36.dp),
            )
        },
        headlineContent = { Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            when {
                listening -> Text("Listening now", color = MaterialTheme.colorScheme.primary)
                resume && !read -> Text(
                    "Continue here" + if (partial) " · ${(progress!!.furthest * 100).roundToInt()}%" else "",
                    color = MaterialTheme.colorScheme.primary,
                )
                read -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(SylphIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text("Read")
                }
                partial -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${(progress!!.furthest * 100).roundToInt()}% read")
                    LinearProgressIndicator(
                        progress = { progress.furthest },
                        modifier = Modifier.width(120.dp),
                    )
                }
            }
        },
        trailingContent = {
            IconButton(onClick = onListen) {
                Icon(SylphIcons.Listen, contentDescription = "Listen to chapter ${index + 1}")
            }
        },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors()
        },
        modifier = Modifier
            .alpha(if (read && !listening && !selected) 0.45f else 1f)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onToggleRead,
                onLongClickLabel = if (read) "Mark as unread" else "Mark as read",
            ),
    )
}
