package com.msy.sylph.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.icon.SylphIcons

/**
 * A book in a library grid: the cover with its badges, progress and continue button, and
 * (comfortable grid) the title and progress below it, (compact grid) the title on the cover,
 * or (cover-only grid) nothing else.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryGridItem(
    book: LibraryBook,
    mode: DisplayMode,
    prefs: LibraryPrefs,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onContinue: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val continueButton = prefs.showContinueButton && !selected
    Column(
        Modifier
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            .then(if (mode == DisplayMode.COMFORTABLE_GRID) Modifier else Modifier.semantics { contentDescription = book.title }),
    ) {
        Box {
            BookCover(
                book.coverPath,
                book.title,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier),
            )
            if (mode == DisplayMode.COMPACT_GRID) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clip(shape)
                        .background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.8f))),
                )
                Text(
                    book.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, end = if (continueButton) 44.dp else 8.dp, bottom = if (book.started) 16.dp else 8.dp),
                )
            }
            if (selected) {
                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), shape = shape, modifier = Modifier.matchParentSize()) {}
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp), contentAlignment = Alignment.Center) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape, modifier = Modifier.matchParentSize()) {}
                    Icon(SylphIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                }
            } else {
                Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LanguageBadge(book, prefs, Modifier)
                    SourceBadge(book, prefs)
                }
            }
            CountBadges(book, prefs, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (book.started) {
                LinearProgressIndicator(
                    progress = { book.bookFraction },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp).height(4.dp),
                )
            }
            if (continueButton) {
                FilledIconButton(
                    onClick = onContinue,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(start = 6.dp, end = 6.dp, bottom = 14.dp).size(32.dp),
                ) {
                    Icon(SylphIcons.Play, contentDescription = "Continue ${book.title}", modifier = Modifier.size(18.dp))
                }
            }
        }
        if (mode == DisplayMode.COMFORTABLE_GRID) {
            Text(
                book.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                shortProgress(book),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A book in the library list: a small cover, title, author and progress, badges. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryListItem(
    book: LibraryBook,
    prefs: LibraryPrefs,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onContinue: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            BookCover(book.coverPath, book.title, Modifier.width(44.dp).aspectRatio(2f / 3f), corner = 4.dp)
            if (selected) {
                Box(Modifier.align(Alignment.Center).size(22.dp), contentAlignment = Alignment.Center) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape, modifier = Modifier.matchParentSize()) {}
                    Icon(SylphIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                }
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(book.authors.firstOrNull(), book.sourceName, shortProgress(book)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            CountBadges(book, prefs, Modifier)
            if (!selected) LanguageBadge(book, prefs, Modifier)
            if (!selected) SourceBadge(book, prefs)
        }
        if (prefs.showContinueButton && !selected) {
            IconButton(onClick = onContinue) { Icon(SylphIcons.Play, contentDescription = "Continue ${book.title}") }
        }
    }
}

/** Downloaded chapters, unread chapters and "Local", as chosen in the library's Display options. */
@Composable
private fun CountBadges(book: LibraryBook, prefs: LibraryPrefs, modifier: Modifier) {
    val downloaded = prefs.showDownloadBadge && !book.isLocal && book.downloadedCount > 0
    val unread = prefs.showUnreadBadge && book.unreadCount > 0
    val local = prefs.showLocalBadge && book.isLocal
    if (!downloaded && !unread && !local) return
    // One joined pill, as TachiyomiSY draws them: downloaded, unread, local.
    val parts = buildList {
        if (downloaded) add(Triple("${book.downloadedCount}", MaterialTheme.colorScheme.tertiary to MaterialTheme.colorScheme.onTertiary, "${book.downloadedCount} downloaded"))
        if (unread) add(Triple("${book.unreadCount}", MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary, "${book.unreadCount} unread"))
        if (local) add(Triple("Local", MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.onSecondary, "Local"))
    }
    Row(modifier.clip(RoundedCornerShape(6.dp)).semantics(mergeDescendants = true) { contentDescription = parts.joinToString(", ") { it.third } }) {
        for ((text, colors, _) in parts) {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = colors.second,
                modifier = Modifier.background(colors.first).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** The source's logo, as Mihon's library can show it; nothing for local files or a missing extension. */
@Composable
private fun SourceBadge(book: LibraryBook, prefs: LibraryPrefs) {
    if (!prefs.showSourceBadge) return
    val icon = book.sourceIcon ?: return
    coil3.compose.AsyncImage(
        model = icon,
        contentDescription = book.sourceName,
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun LanguageBadge(book: LibraryBook, prefs: LibraryPrefs, modifier: Modifier) {
    if (!prefs.showLanguageBadge) return
    val code = book.language?.substringBefore('-')?.substringBefore('_')?.uppercase()?.takeIf { it.isNotBlank() } ?: return
    Badge(code, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, null, modifier)
}

@Composable
private fun Badge(text: String, color: Color, onColor: Color, description: String?, modifier: Modifier = Modifier) {
    Surface(
        color = color,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier.then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = onColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** "Ch 3 of 40" when started, else "40 chapters · new". */
internal fun shortProgress(book: LibraryBook): String {
    val video = book.kind == com.msy.sylph.core.model.MediaKind.ANIME || book.kind == com.msy.sylph.core.model.MediaKind.VIDEO
    return if (book.started) "${if (video) "Ep" else "Ch"} ${book.progressChapter!! + 1} of ${book.chapterCount}" else "${book.chapterCount} ${if (video) "episode" else "chapter"}${if (book.chapterCount == 1) "" else "s"} · new"
}
