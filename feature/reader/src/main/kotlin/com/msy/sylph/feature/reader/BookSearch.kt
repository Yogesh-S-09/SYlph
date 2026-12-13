package com.msy.sylph.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.data.SearchHit
import com.msy.sylph.core.designsystem.icon.SylphIcons

/** Shortest text searched for. */
internal const val MIN_SEARCH = 2

/** Search in the open book: the text, the places found so far, and how far it got. */
data class SearchUi(
    val query: String = "",
    val hits: List<SearchHit> = emptyList(),
    val searching: Boolean = false,
    /** Chapters searched so far, of [total]. */
    val searched: Int = 0,
    val total: Int = 0,
    /** Stopped at the most results shown. */
    val limited: Boolean = false,
)

/**
 * Finds text in every chapter. Tapping a result opens the page; the headphones read aloud
 * from there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchSheet(
    search: SearchUi,
    /** An online novel: only the chapters on the device can be searched. */
    downloadedOnly: Boolean = false,
    onQuery: (String) -> Unit,
    onOpen: (SearchHit) -> Unit,
    onListen: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(search.query) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                onQuery(it)
            },
            placeholder = { Text("Search in this book") },
            leadingIcon = { Icon(SylphIcons.Search, contentDescription = null) },
            trailingIcon = {
                if (text.isNotEmpty()) {
                    IconButton(onClick = {
                        text = ""
                        onQuery("")
                        focus.requestFocus()
                    }) { Icon(SylphIcons.Close, contentDescription = "Clear") }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
        )
        // A new search starts typing at once; coming back to results keeps the keyboard away.
        LaunchedEffect(Unit) { if (search.hits.isEmpty()) focus.requestFocus() }

        val status = when {
            text.trim().length < MIN_SEARCH -> when {
                text.isNotBlank() -> "Type at least $MIN_SEARCH letters"
                downloadedOnly -> "Finds words in the downloaded chapters"
                else -> "Finds words in every chapter"
            }
            search.searching -> "Searching chapter ${search.searched + 1} of ${search.total} · ${results(search.hits.size)}"
            search.hits.isEmpty() -> if (downloadedOnly) "Nothing found in the downloaded chapters" else "Nothing found"
            search.limited -> "The first ${search.hits.size} results"
            else -> results(search.hits.size)
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (search.searching) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val match = SpanStyle(
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            background = MaterialTheme.colorScheme.primaryContainer,
        )
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            var chapter = -1
            search.hits.forEachIndexed { i, hit ->
                if (hit.chapterIndex != chapter) {
                    chapter = hit.chapterIndex
                    item(key = "chapter-$chapter") {
                        Text(
                            "${hit.chapterIndex + 1}. ${hit.chapterTitle}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp),
                        )
                    }
                }
                item(key = "hit-$i") {
                    ListItem(
                        headlineContent = {
                            Text(
                                buildAnnotatedString {
                                    append(hit.snippet)
                                    addStyle(match, hit.matchStart, hit.matchEnd)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            IconButton(onClick = { onListen(hit) }) {
                                Icon(SylphIcons.Listen, contentDescription = "Listen from here")
                            }
                        },
                        modifier = Modifier.clickable { onOpen(hit) },
                    )
                }
            }
        }
    }
}

private fun results(n: Int): String = if (n == 1) "1 result" else "$n results"
