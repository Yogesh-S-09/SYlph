package com.msy.sylph.feature.library

import kotlin.math.abs
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.SwipeToDismissBoxState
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    // Only a swipe that has moved the row SWIPE_SHARE of its width acts: a short or quick flick
    // springs back without marking anything.
    var width by remember { mutableIntStateOf(0) }
    val self = remember { arrayOfNulls<SwipeToDismissBoxState>(1) }
    fun farEnough(): Boolean {
        val offset = self[0]?.let { runCatching { it.requireOffset() }.getOrNull() } ?: return false
        return width > 0 && abs(offset) >= width * SWIPE_SHARE
    }
    @Suppress("DEPRECATION")
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value != SwipeToDismissBoxValue.Settled && farEnough() && fired.compareAndSet(false, true)) {
                act(if (value == SwipeToDismissBoxValue.StartToEnd) toRight else toLeft)
            }
            false
        },
        positionalThreshold = { total -> total * SWIPE_SHARE },
    )
    self[0] = state
    // The label says what the swipe does as it starts; the toggle it causes mustn't change the
    // label while the row springs back.
    val nowRead by rememberUpdatedState(read)
    val nowBookmarked by rememberUpdatedState(bookmarked)
    var shownRead by remember { mutableStateOf(read) }
    var shownBookmarked by remember { mutableStateOf(bookmarked) }
    LaunchedEffect(state) {
        snapshotFlow { state.dismissDirection }.collect {
            if (it == SwipeToDismissBoxValue.Settled) {
                fired.set(false)
            } else if (!fired.get()) {
                shownRead = nowRead
                shownBookmarked = nowBookmarked
            }
        }
    }
    SwipeToDismissBox(
        modifier = Modifier.onSizeChanged { width = it.width },
        state = state,
        enableDismissFromStartToEnd = enabled && right != ChapterSwipeAction.DISABLED,
        enableDismissFromEndToStart = enabled && left != ChapterSwipeAction.DISABLED,
        backgroundContent = {
            val toRight = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val action = if (toRight) right else left
            if (state.dismissDirection != SwipeToDismissBoxValue.Settled && action != ChapterSwipeAction.DISABLED) {
                // Faint until the swipe is far enough to act.
                val ready = width > 0 && runCatching { abs(state.requireOffset()) }.getOrDefault(0f) >= width * SWIPE_SHARE
                Row(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (ready) 1f else 0.45f))
                        .alpha(if (ready) 1f else 0.6f)
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = if (toRight) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = MaterialTheme.colorScheme.onPrimaryContainer
                    Icon(
                        when (action) {
                            ChapterSwipeAction.READ -> if (shownRead) SylphIcons.MarkUnread else SylphIcons.DoneAll
                            ChapterSwipeAction.BOOKMARK -> if (shownBookmarked) SylphIcons.Remove else SylphIcons.Bookmark
                            else -> SylphIcons.Download
                        },
                        contentDescription = null,
                        tint = color,
                    )
                    Text(
                        when (action) {
                            ChapterSwipeAction.READ -> if (shownRead) "Mark unread" else "Mark read"
                            ChapterSwipeAction.BOOKMARK -> if (shownBookmarked) "Remove bookmark" else "Bookmark"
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

/** How far (a share of the row's width) a swipe must go to act. */
private const val SWIPE_SHARE = 0.4f
