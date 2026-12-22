package com.msy.sylph.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons

/**
 * A chapter row that can be swiped, as in TachiyomiSY: to the right for [right]'s action, to
 * the left for [left]'s (More › Settings › Chapter swipe). The row springs back after.
 * [read] and [bookmarked] say which way the toggles go, for their labels.
 */
@Composable
internal fun ChapterSwipe(
    right: ChapterSwipeAction,
    left: ChapterSwipeAction,
    read: Boolean,
    bookmarked: Boolean,
    enabled: Boolean = true,
    onAction: (ChapterSwipeAction) -> Unit,
    content: @Composable () -> Unit,
) {
    val act by rememberUpdatedState(onAction)
    val toRight by rememberUpdatedState(right)
    val toLeft by rememberUpdatedState(left)
    // The swipe acts and is then refused, so the row springs back (as TachiyomiSY's does).
    // The check is asked many times while the finger moves: the action runs once per swipe,
    // and again only after the row is back in place.
    val fired = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    @Suppress("DEPRECATION")
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value != SwipeToDismissBoxValue.Settled && fired.compareAndSet(false, true)) {
                act(if (value == SwipeToDismissBoxValue.StartToEnd) toRight else toLeft)
            }
            false
        },
    )
    LaunchedEffect(state) {
        snapshotFlow { state.dismissDirection }.collect { if (it == SwipeToDismissBoxValue.Settled) fired.set(false) }
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = enabled && right != ChapterSwipeAction.DISABLED,
        enableDismissFromEndToStart = enabled && left != ChapterSwipeAction.DISABLED,
        backgroundContent = {
            val toRight = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val action = if (toRight) right else left
            if (state.dismissDirection != SwipeToDismissBoxValue.Settled && action != ChapterSwipeAction.DISABLED) {
                Row(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 24.dp),
                    horizontalArrangement = if (toRight) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = MaterialTheme.colorScheme.onPrimaryContainer
                    Icon(
                        when (action) {
                            ChapterSwipeAction.READ -> if (read) SylphIcons.MarkUnread else SylphIcons.DoneAll
                            ChapterSwipeAction.BOOKMARK -> if (bookmarked) SylphIcons.Remove else SylphIcons.Bookmark
                            else -> SylphIcons.Download
                        },
                        contentDescription = null,
                        tint = color,
                    )
                    Text(
                        when (action) {
                            ChapterSwipeAction.READ -> if (read) "Mark unread" else "Mark read"
                            ChapterSwipeAction.BOOKMARK -> if (bookmarked) "Remove bookmark" else "Bookmark"
                            else -> "Download"
                        },
                        color = color,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        },
    ) { content() }
}
