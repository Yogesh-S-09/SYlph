package com.msy.sylph.feature.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Page text with the spoken [sentence] tinted and the spoken [word] marked by a rounded
 * highlight that glides from word to word (and jumps when the line changes).
 */
@Composable
internal fun HighlightedText(
    text: String,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    sentence: IntRange?,
    word: IntRange?,
    sentenceColor: Color,
    wordColor: Color,
    fontSizePx: Float,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val target = layout?.let { l -> word?.let { l.wordRect(it, fontSizePx) } }
    val marker = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    var markerVisible by remember { mutableStateOf(false) }

    LaunchedEffect(target) {
        if (target == null) {
            markerVisible = false
            return@LaunchedEffect
        }
        val sameLine = markerVisible && abs(marker.value.center.y - target.center.y) < 1f
        markerVisible = true
        if (sameLine) marker.animateTo(target, tween(durationMillis = 140)) else marker.snapTo(target)
    }

    BasicText(
        text = text,
        style = style,
        maxLines = maxLines,
        onTextLayout = { layout = it },
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val l = layout ?: return@drawBehind
                val radius = CornerRadius(5.dp.toPx())
                sentence?.let { range ->
                    l.lineRects(range, fontSizePx).forEach { r -> drawRoundRect(sentenceColor, r.topLeft, r.size, radius) }
                }
                if (markerVisible && word != null) {
                    val r = marker.value
                    drawRoundRect(wordColor, r.topLeft, r.size, radius)
                }
            },
    )
}

/** Rectangle around [range] on the line where it starts, sized to the glyphs, not the leading. */
private fun TextLayoutResult.wordRect(range: IntRange, fontSizePx: Float): Rect? {
    val len = layoutInput.text.length
    if (len == 0) return null
    val start = range.first.coerceIn(0, len - 1)
    val line = getLineForOffset(start)
    val endExclusive = (range.last + 1).coerceIn(start + 1, getLineEnd(line, visibleEnd = true).coerceAtLeast(start + 1))
    return band(line, start, endExclusive, fontSizePx)
}

private fun TextLayoutResult.lineRects(range: IntRange, fontSizePx: Float): List<Rect> {
    val len = layoutInput.text.length
    if (len == 0) return emptyList()
    val start = range.first.coerceIn(0, len - 1)
    val endExclusive = (range.last + 1).coerceIn(start + 1, len)
    return (getLineForOffset(start)..getLineForOffset(endExclusive - 1)).mapNotNull { line ->
        val s = maxOf(start, getLineStart(line))
        val e = minOf(endExclusive, getLineEnd(line, visibleEnd = true))
        if (e <= s) null else band(line, s, e, fontSizePx)
    }
}

/**
 * Horizontal positions come from getHorizontalPosition (Android's primary horizontal),
 * which includes the extra word spacing of justified lines; bounding boxes do not.
 */
private fun TextLayoutResult.band(line: Int, start: Int, endExclusive: Int, fontSizePx: Float): Rect {
    val left = getHorizontalPosition(start, usePrimaryDirection = true)
    val right = if (endExclusive >= getLineEnd(line, visibleEnd = true)) {
        getLineRight(line)
    } else {
        getHorizontalPosition(endExclusive, usePrimaryDirection = true)
    }
    val center = (getLineTop(line) + getLineBottom(line)) / 2f
    val half = fontSizePx * 0.7f
    val pad = fontSizePx * 0.12f
    return Rect(minOf(left, right) - pad, center - half, maxOf(left, right) + pad, center + half)
}
