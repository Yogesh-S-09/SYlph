package com.msy.sylph.feature.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Fast-scroll bar for long chapter lists: a thumb on the right edge (faint at rest, full
 * while scrolling); drag it to move through the chapters, with the chapter number shown
 * beside it. [headerItems] list items come before the first chapter.
 */
@Composable
internal fun ChapterScrollbar(
    state: LazyListState,
    itemCount: Int,
    headerItems: Int,
    label: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    if (itemCount < 30) return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(false) }

    LaunchedEffect(state.isScrollInProgress, dragging) {
        if (state.isScrollInProgress || dragging) {
            shown = true
        } else {
            delay(1500)
            shown = false
        }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0.35f, tween(if (shown) 120 else 400), label = "scrollbar")
    val listFraction by remember(itemCount, headerItems) {
        derivedStateOf {
            ((state.firstVisibleItemIndex - headerItems).coerceAtLeast(0).toFloat() / (itemCount - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
        }
    }

    BoxWithConstraints(modifier.fillMaxHeight().width(28.dp)) {
        val thumbHeight = with(density) { 52.dp.toPx() }
        val travel = (constraints.maxHeight - thumbHeight).coerceAtLeast(1f)
        val fraction = if (dragging) dragFraction else listFraction
        val chapter = (fraction * (itemCount - 1)).roundToInt()

        fun jump(f: Float) {
            dragFraction = f.coerceIn(0f, 1f)
            scope.launch { state.scrollToItem(headerItems + (dragFraction * (itemCount - 1)).roundToInt()) }
        }

        // A narrow strip on the right edge: vertical drags there move the thumb; taps pass on.
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(itemCount) {
                    detectVerticalDragGestures(
                        onDragStart = { o ->
                            dragging = true
                            jump((o.y - thumbHeight / 2) / travel)
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        jump(dragFraction + amount / travel)
                    }
                },
        )

        Row(
            Modifier.offset { IntOffset(0, (fraction * travel).roundToInt()) }.alpha(alpha).align(Alignment.TopEnd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dragging) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 2.dp,
                    modifier = Modifier.offset(x = (-8).dp),
                ) {
                    Text(
                        label(chapter),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            Box(
                Modifier
                    .padding(end = 4.dp)
                    .width(if (dragging) 8.dp else 6.dp)
                    .height(52.dp)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        RoundedCornerShape(4.dp),
                    ),
            )
        }
    }
}
