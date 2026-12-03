package com.msy.sylph.feature.reader

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em

/** Kept free on each line so rounding can never push its last word onto the next line. */
private const val SAFETY_PX = 1f

/**
 * [text] justified to [widthPx]: every line but the last is filled by widening its spaces
 * (letter spacing on the space characters only). [style] must be start-aligned with
 * greedy line breaking, so the widened lines break exactly where the plain ones did.
 *
 * Done here rather than with TextAlign.Justify because some OEM Android builds ignore the
 * platform's inter-word justification. If the line breaks would change anyway, the text is
 * returned unjustified so pagination stays correct.
 */
internal fun justified(text: String, style: TextStyle, measurer: TextMeasurer, widthPx: Int, density: Density): AnnotatedString {
    val plain = AnnotatedString(text)
    if (widthPx <= 0 || text.isEmpty()) return plain
    val constraints = Constraints(maxWidth = widthPx)
    val layout = measurer.measure(plain, style, constraints = constraints)
    if (layout.lineCount < 2 || layout.getParagraphDirection(0) == ResolvedTextDirection.Rtl) return plain

    val fontSizePx = with(density) { style.fontSize.toPx() }
    if (fontSizePx <= 0f) return plain

    val builder = AnnotatedString.Builder(plain)
    var changed = false
    for (line in 0 until layout.lineCount - 1) {
        val start = layout.getLineStart(line)
        val end = layout.getLineEnd(line, visibleEnd = true)
        val spaces = (start until end).filter { text[it] == ' ' }
        if (spaces.isEmpty()) continue
        val slack = widthPx - layout.getLineRight(line) - SAFETY_PX
        if (slack <= 0f) continue
        val spacing = (slack / spaces.size / fontSizePx).em
        for (i in spaces) builder.addStyle(SpanStyle(letterSpacing = spacing), i, i + 1)
        changed = true
    }
    if (!changed) return plain

    val result = builder.toAnnotatedString()
    val check = measurer.measure(result, style, constraints = constraints)
    val sameBreaks = check.lineCount == layout.lineCount &&
        (0 until layout.lineCount).all { check.getLineEnd(it) == layout.getLineEnd(it) }
    return if (sameBreaks) result else plain
}
