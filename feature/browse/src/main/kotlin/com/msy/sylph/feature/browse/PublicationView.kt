@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import android.util.Base64
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.opds.OpdsAcquisition
import com.msy.sylph.source.opds.OpdsEntry

/** A book listed in a catalogue, on a page of its own. */
@Composable
fun PublicationScreen(
    browse: Browse,
    editions: List<OpdsEntry>,
    onBack: () -> Unit,
    onOpenFeed: (url: String, title: String) -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(editions.first().title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            PublicationView(browse, editions, onOpenFeed, onOpenBook, Modifier.fillMaxSize())
        }
    }
}

/**
 * Cover, details and downloads of a book, given as one or more editions of it (Project
 * Gutenberg offers one without and one with images). EPUBs are offered smallest first:
 * Sylph doesn't show pictures yet, so the smaller file reads the same.
 */
@Composable
fun PublicationView(
    browse: Browse,
    editions: List<OpdsEntry>,
    onOpenFeed: (url: String, title: String) -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val book = editions.first()
    val downloads by browse.downloads.collectAsStateWithLifecycle()
    val libraryKeys by browse.libraryKeys.collectAsStateWithLifecycle(emptySet())
    val offers = remember(editions) {
        editions.flatMap { e -> e.epubs.map { e to it } }.distinctBy { it.second.url }.sortedBy { it.second.length ?: Long.MAX_VALUE }
    }
    // A book downloaded earlier may have been removed from the library since.
    val inLibrary = (
        offers.firstNotNullOfOrNull { (_, a) -> (downloads[a.url] as? DownloadState.Done)?.bookKey }
            ?: editions.firstNotNullOfOrNull { browse.downloadedBook(it) }
        )?.takeIf { it in libraryKeys }
    var showAll by remember { mutableStateOf(false) }

    Column(modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RemoteCover(book.coverUrl, book.title, Modifier.width(112.dp).aspectRatio(2f / 3f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleLarge)
                if (book.authors.isNotEmpty()) {
                    Text(book.authors.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val facts = listOfNotNull(
                    book.language?.let(::languageName),
                    book.issued?.take(4)?.takeIf { y -> y.all(Char::isDigit) },
                    book.publisher,
                )
                if (facts.isNotEmpty()) {
                    Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (inLibrary != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(SylphIcons.Check, contentDescription = null)
                    Text("In your library", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { onOpenBook(inLibrary) }) { Text("Open") }
                }
            }
        }

        SectionTitle("Download")
        if (offers.isEmpty()) {
            Text(
                "No EPUB to download. Sylph opens EPUB books; PDFs and comics come with the manga reader.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val shown = if (showAll || inLibrary != null) offers else offers.take(1)
        shown.forEachIndexed { i, (entry, offer) ->
            val current = downloads[offer.url]
            val book = ((current as? DownloadState.Done)?.bookKey ?: browse.downloadedBook(offer.url))?.takeIf { it in libraryKeys }
            DownloadRow(
                offer = offer,
                state = if (book != null) DownloadState.Done(book) else current.takeUnless { it is DownloadState.Done },
                primary = i == 0 && inLibrary == null,
                onDownload = { browse.download(entry, offer) },
                onRetry = {
                    browse.clear(offer.url)
                    browse.download(entry, offer)
                },
                onOpen = onOpenBook,
            )
        }
        if (!showAll && inLibrary == null && offers.size > 1) {
            TextButton(onClick = { showAll = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("Other editions (${offers.size - 1})")
            }
        }

        val about = book.summary ?: editions.firstNotNullOfOrNull { it.summary }
        if (about != null) {
            SectionTitle("About")
            Text(about, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (book.categories.isNotEmpty()) {
            SectionTitle("Subjects")
            Text(
                book.categories.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val related = editions.flatMap { it.related }.distinctBy { it.url }
        if (related.isNotEmpty()) {
            SectionTitle("More like this")
            related.forEach { link ->
                val label = link.title?.trimEnd('…', '.', ' ') ?: "Related"
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenFeed(link.url, label) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Icon(SylphIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    offer: OpdsAcquisition,
    state: DownloadState?,
    primary: Boolean,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(offer.title ?: "EPUB", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull("EPUB", offer.length?.let(::formatSize), "free".takeIf { offer.isFree }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (state) {
                is DownloadState.Running -> Unit
                is DownloadState.Done -> FilledTonalButton(onClick = { onOpen(state.bookKey) }) { Text("Open") }
                is DownloadState.Failed -> OutlinedButton(onClick = onRetry) { Text("Try again") }
                null -> if (primary) {
                    Button(onClick = onDownload) {
                        Icon(SylphIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download")
                    }
                } else {
                    OutlinedButton(onClick = onDownload) { Text("Download") }
                }
            }
        }
        when (state) {
            is DownloadState.Running -> {
                Spacer(Modifier.height(8.dp))
                val fraction = state.fraction
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    if (fraction != null) "Downloading… ${(fraction * 100).toInt()}%" else "Downloading…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            is DownloadState.Failed -> Text(
                state.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
            is DownloadState.Done -> Text(
                "In your library",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
            null -> Unit
        }
    }
}

/** A catalogue's cover image over the generated cover, which shows until (or if never) it loads. */
@Composable
internal fun RemoteCover(url: String?, title: String, modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    Box(modifier.clip(RoundedCornerShape(corner))) {
        BookCover(null, title, Modifier.fillMaxSize(), corner = corner)
        if (url != null) {
            AsyncImage(
                model = imageModel(url),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** A small catalogue icon (OPDS navigation entries often carry one, sometimes inline). */
@Composable
internal fun RemoteIcon(url: String, modifier: Modifier = Modifier) {
    AsyncImage(model = imageModel(url), contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier)
}

/** Inline `data:` images become bytes, which the image loader reads directly. */
private fun imageModel(url: String): Any {
    if (!url.startsWith("data:", ignoreCase = true)) return url
    val comma = url.indexOf(',')
    if (comma < 0 || !url.substring(0, comma).endsWith(";base64", ignoreCase = true)) return url
    return runCatching { Base64.decode(url.substring(comma + 1), Base64.DEFAULT) }.getOrDefault(url)
}

private fun languageName(code: String): String =
    runCatching { java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.getDefault()) }
        .getOrNull()?.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
        ?.replaceFirstChar { it.titlecase() } ?: code
