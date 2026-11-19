package com.msy.sylph.feature.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LibraryViewModel(private val repo: LibraryRepository) : ViewModel() {
    data class Ui(val importing: Boolean = false, val message: String? = null)

    val books: StateFlow<List<LibraryBook>?> =
        repo.library.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _ui.update { it.copy(importing = true) }
        viewModelScope.launch {
            val result = repo.import(uris)
            val message = buildString {
                if (result.imported > 0) append("Added ${result.imported} book${if (result.imported == 1) "" else "s"}")
                if (result.failures.isNotEmpty()) {
                    if (isNotEmpty()) append(". ")
                    append("Could not add ${result.failures.size}: ${result.failures.first()}")
                }
            }
            _ui.value = Ui(importing = false, message = message.ifEmpty { null })
        }
    }

    fun delete(key: String) {
        viewModelScope.launch { repo.delete(key) }
    }

    fun messageShown() = _ui.update { it.copy(message = null) }
}

/**
 * The library: every imported book as a cover grid, most recently read first, with a
 * "continue reading" card for the latest one.
 */
@Composable
fun LibraryScreen(
    repo: LibraryRepository,
    onOpenBook: (String) -> Unit,
    onContinue: (String) -> Unit,
) {
    val vm: LibraryViewModel = viewModel { LibraryViewModel(repo) }
    val books by vm.books.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf<LibraryBook?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.import(uris)
    }
    val import = { picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        val list = books
        when {
            list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            list.isEmpty() -> EmptyLibrary(importing = ui.importing, onImport = import)
            else -> {
                val continueBook = list.firstOrNull { it.lastReadAt != null }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("Library", style = MaterialTheme.typography.headlineMedium)
                    }
                    if (continueBook != null) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ContinueCard(continueBook, onContinue = { onContinue(continueBook.key) })
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "${list.size} book${if (list.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(list, key = { it.key }) { book ->
                        BookTile(book, onClick = { onOpenBook(book.key) }, onLongClick = { confirmDelete = book })
                    }
                }
            }
        }

        if (!list.isNullOrEmpty()) {
            ExtendedFloatingActionButton(
                onClick = import,
                icon = {
                    if (ui.importing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(SylphIcons.Add, contentDescription = null)
                    }
                },
                text = { Text(if (ui.importing) "Adding…" else "Add EPUBs") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }

    confirmDelete?.let { book ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Remove book?") },
            text = { Text("“${book.title}” and its reading history will be removed from Sylph. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(book.key)
                    confirmDelete = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun EmptyLibrary(importing: Boolean, onImport: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SylphLogo(Modifier.size(112.dp), showBadge = true)
        Text("Your library is empty", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Add EPUB files from your device. You can pick several at once.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onImport, enabled = !importing) {
            Icon(SylphIcons.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (importing) "Adding…" else "Add EPUBs")
        }
    }
}

@Composable
private fun ContinueCard(book: LibraryBook, onContinue: () -> Unit) {
    Card(
        onClick = onContinue,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            BookCover(book.coverPath, book.title, Modifier.width(56.dp).aspectRatio(2f / 3f), corner = 6.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Continue reading",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    book.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    progressLabel(book),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                LinearProgressIndicator(progress = { book.bookFraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            Icon(SylphIcons.Read, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookTile(book: LibraryBook, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Remove")) {
        Box {
            BookCover(book.coverPath, book.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            if (book.started) {
                LinearProgressIndicator(
                    progress = { book.bookFraction },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp).height(4.dp),
                )
            }
        }
        Text(
            book.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            if (book.started) "Ch ${book.progressChapter!! + 1} of ${book.chapterCount}" else "${book.chapterCount} chapters · new",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun progressLabel(book: LibraryBook): String =
    if (book.started) {
        "Chapter ${book.progressChapter!! + 1} of ${book.chapterCount} · ${(book.bookFraction * 100).toInt()}%"
    } else {
        "${book.chapterCount} chapters"
    }
