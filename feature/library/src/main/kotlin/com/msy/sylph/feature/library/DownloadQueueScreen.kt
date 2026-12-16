package com.msy.sylph.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons

/**
 * More › Download queue, as in TachiyomiSY: each book downloading or waiting its turn (two
 * download at once), the chapter it is on, and Cancel.
 */
@Composable
fun DownloadQueueScreen(repo: LibraryRepository) {
    val downloads by repo.downloads.collectAsStateWithLifecycle()
    val books by repo.library.collectAsStateWithLifecycle(emptyList())
    val byKey = books.associateBy { it.key }
    val queue = downloads.entries.sortedWith(compareBy({ it.value.waiting }, { byKey[it.key]?.title.orEmpty() }))
    Column(Modifier.fillMaxSize()) {
        if (queue.isEmpty()) {
            Text(
                "Nothing is downloading. Download chapters from a book's page or from Updates.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(32.dp),
            )
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${queue.size} book${if (queue.size == 1) "" else "s"} · ${queue.sumOf { it.value.total - it.value.done }} chapters to go",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = repo::cancelAllDownloads) { Text("Cancel all") }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(queue, key = { it.key }) { (key, progress) ->
                val book = byKey[key]
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BookCover(book?.coverPath, book?.title.orEmpty(), Modifier.width(44.dp).aspectRatio(2f / 3f), corner = 4.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(book?.title ?: key, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                progress.waiting -> "Waiting · ${progress.total} chapter${if (progress.total == 1) "" else "s"}"
                                else -> listOfNotNull(progress.chapter, "${progress.done} of ${progress.total}").joinToString(" · ")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (progress.waiting) {
                            LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(progress = { if (progress.total > 0) progress.done.toFloat() / progress.total else 0f }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    IconButton(onClick = { repo.cancelDownload(key) }) { Icon(SylphIcons.Close, contentDescription = "Cancel ${book?.title ?: ""}") }
                }
            }
        }
    }
}
