package com.msy.sylph.feature.manga

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Installment

private enum class Help(val title: String, val text: String) {
    AUTO_SCROLL("Autoscroll", "Turns to the next page (or scrolls the long strip) by itself. The interval is in seconds."),
    RETRY_ALL("Retry all", "Loads every page that failed in this chapter again."),
    BOOST_PAGE(
        "Boost page",
        "Pages load a few at a time, so the page you're on may wait for others to finish. Boost page loads it right away.",
    ),
}

/**
 * The panel under the reader's title bar (TachiyomiSY's): autoscroll with its interval, Retry
 * all and Boost page, each with a "?" that explains it.
 */
@Composable
internal fun ReaderTopPanel(
    autoScroll: Boolean,
    seconds: Float,
    onAutoScroll: (Boolean) -> Unit,
    onSeconds: (Float) -> Unit,
    onRetryAll: () -> Unit,
    onBoost: () -> Unit,
) {
    var help by remember { mutableStateOf<Help?>(null) }
    var expanded by remember { mutableStateOf(true) }
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            if (expanded) {
                // Two even columns, as TachiyomiSY: each option with its "?" at the column's end.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).height(56.dp).clickable { onAutoScroll(!autoScroll) }, verticalAlignment = Alignment.CenterVertically) {
                        Text("Autoscroll", modifier = Modifier.weight(1f))
                        Switch(checked = autoScroll, onCheckedChange = onAutoScroll)
                    }
                    Row(Modifier.weight(1f).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        var text by remember(seconds) { mutableStateOf(seconds.toString()) }
                        OutlinedTextField(
                            value = text,
                            onValueChange = { v ->
                                text = v
                                v.toFloatOrNull()?.takeIf { it in 0.5f..120f }?.let(onSeconds)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { help = Help.AUTO_SCROLL }) { Icon(SylphIcons.Help, contentDescription = "About autoscroll") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).height(48.dp).clickable(onClick = onRetryAll), verticalAlignment = Alignment.CenterVertically) {
                        Text("Retry all", modifier = Modifier.weight(1f))
                        IconButton(onClick = { help = Help.RETRY_ALL }) { Icon(SylphIcons.Help, contentDescription = "About retry all") }
                    }
                    Row(Modifier.weight(1f).padding(start = 16.dp).height(48.dp).clickable(onClick = onBoost), verticalAlignment = Alignment.CenterVertically) {
                        Text("Boost page", modifier = Modifier.weight(1f))
                        IconButton(onClick = { help = Help.BOOST_PAGE }) { Icon(SylphIcons.Help, contentDescription = "About boost page") }
                    }
                }
            }
            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Icon(if (expanded) SylphIcons.ArrowUp else SylphIcons.ArrowDown, contentDescription = if (expanded) "Hide" else "Show more")
            }
        }
    }
    help?.let { h ->
        AlertDialog(
            onDismissRequest = { help = null },
            title = { Text(h.title) },
            text = { Text(h.text) },
            confirmButton = { TextButton(onClick = { help = null }) { Text("OK") } },
        )
    }
}

/** The reader's bottom bar: chapters, the chapter on the web, settings. */
@Composable
internal fun ReaderBottomBar(onChapters: () -> Unit, onWebView: (() -> Unit)?, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalArrangement = Arrangement.SpaceEvenly) {
        IconButton(onClick = onChapters) { Icon(SylphIcons.Contents, contentDescription = "Chapters") }
        if (onWebView != null) IconButton(onClick = onWebView) { Icon(SylphIcons.Public, contentDescription = "Open in WebView") }
        IconButton(onClick = onSettings) { Icon(SylphIcons.Settings, contentDescription = "Settings") }
    }
}

/** The series' chapters; the one being read is marked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChapterListSheet(chapters: List<Installment>, current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val list = rememberLazyListState()
        LaunchedEffect(current) { list.scrollToItem((current - 3).coerceAtLeast(0)) }
        Text(
            "Chapters",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(state = list, modifier = Modifier.heightIn(max = 520.dp).navigationBarsPadding()) {
            itemsIndexed(chapters, key = { i, _ -> i }) { i, c ->
                val here = i == current
                ListItem(
                    headlineContent = {
                        Text(
                            c.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (here) FontWeight.Bold else null,
                            color = if (here) MaterialTheme.colorScheme.primary else Color.Unspecified,
                        )
                    },
                    leadingContent = { Text("${i + 1}", style = MaterialTheme.typography.labelMedium) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { onPick(i) },
                )
            }
        }
    }
}

/** What a long tap on a page offers (TachiyomiSY's page actions). */
@Composable
internal fun PageActionsDialog(page: Int, onSetCover: () -> Unit, onShare: () -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Page ${page + 1}") },
        text = {
            Column {
                for ((label, action) in listOf("Set as cover" to onSetCover, "Share" to onShare, "Save" to onSave)) {
                    ListItem(
                        headlineContent = { Text(label) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            onDismiss()
                            action()
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
