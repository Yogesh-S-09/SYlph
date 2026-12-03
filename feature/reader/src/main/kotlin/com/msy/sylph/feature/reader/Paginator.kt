package com.msy.sylph.feature.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.msy.sylph.core.model.TextBlock
import kotlin.math.roundToInt

/**
 * Part of one block shown on a page: `block.text.substring(start, end)`.
 *
 * [lines] > 0 means the paragraph continues on the next page after this many lines. The
 * page then draws the whole rest of the paragraph clipped to [lines], so the bottom line
 * is laid out (and justified) as a middle line rather than as a paragraph's last line.
 */
data class PageSlice(val blockIndex: Int, val start: Int, val end: Int, val lines: Int = 0)

data class ReaderPage(val slices: List<PageSlice>) {
    val first: PageSlice get() = slices.first()
}

/**
 * Text styles and spacing for the page. The paginator measures with exactly these, and
 * the page renders with exactly these, so measured pages and drawn pages match.
 */
class ReaderTypography(private val settings: ReaderSettings, private val density: Density, private val color: Color) {
    private val size = settings.fontSize
    private val family = settings.font.family
    private val lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

    val fontSizePx: Float = with(density) { size.sp.toPx() }

    fun style(kind: TextBlock.Kind, continuation: Boolean): TextStyle = when (kind) {
        TextBlock.Kind.HEADING -> TextStyle(
            color = color,
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = (size * 1.3f).sp,
            lineHeight = (size * 1.3f * 1.3f).sp,
            textAlign = TextAlign.Center,
            lineHeightStyle = lineHeightStyle,
        )
        TextBlock.Kind.QUOTE -> body(continuation).copy(
            fontStyle = FontStyle.Italic,
            textIndent = TextIndent(firstLine = size.sp, restLine = size.sp),
        )
        TextBlock.Kind.IMAGE_CAPTION -> body(true).copy(
            fontStyle = FontStyle.Italic,
            fontSize = (size * 0.85f).sp,
            lineHeight = (size * 0.85f * settings.lineSpacing).sp,
            textAlign = TextAlign.Center,
        )
        else -> body(continuation)
    }

    /**
     * Justify body text. It is laid out start-aligned and justified by [justified], not by
     * TextAlign.Justify: some OEM builds (ColorOS on Android 15) ignore the platform's
     * inter-word justification and leave the lines ragged.
     */
    val justify: Boolean = settings.justify

    // Greedy line breaking: widening a line's spaces to fill it cannot move its breaks,
    // so pages measured here match the justified text drawn on them.
    private fun body(continuation: Boolean) = TextStyle(
        color = color,
        fontFamily = family,
        fontSize = size.sp,
        lineHeight = (size * settings.lineSpacing).sp,
        textAlign = TextAlign.Start,
        lineBreak = LineBreak.Simple,
        textIndent = if (continuation) null else TextIndent(firstLine = (size * 1.5f).sp),
        lineHeightStyle = lineHeightStyle,
    )

    /** Space above a block; none at the top of a page. */
    fun gapPx(previous: TextBlock.Kind?, kind: TextBlock.Kind): Int {
        if (previous == null) return 0
        val sp = when {
            kind == TextBlock.Kind.HEADING -> size * 1.2f
            previous == TextBlock.Kind.HEADING -> size * 0.9f
            else -> size * 0.45f
        }
        return with(density) { sp.sp.toPx() }.roundToInt()
    }

    val separatorPx: Int = with(density) { (size * 2.2f).sp.toPx() }.roundToInt()
}

/**
 * Splits a chapter into pages of [heightPx]. Blocks that do not fit are cut at a line
 * boundary and continue on the next page; headings are never split across pages.
 */
fun paginate(
    blocks: List<TextBlock>,
    measurer: TextMeasurer,
    typography: ReaderTypography,
    widthPx: Int,
    heightPx: Int,
): List<ReaderPage> {
    val pages = mutableListOf<ReaderPage>()
    var current = mutableListOf<PageSlice>()
    var used = 0
    var previousKind: TextBlock.Kind? = null
    val constraints = Constraints(maxWidth = widthPx.coerceAtLeast(1))

    fun newPage() {
        if (current.isNotEmpty()) pages += ReaderPage(current)
        current = mutableListOf()
        used = 0
        previousKind = null
    }

    for (block in blocks) {
        if (block.kind == TextBlock.Kind.SEPARATOR) {
            val gap = typography.gapPx(previousKind, block.kind)
            if (current.isNotEmpty() && used + gap + typography.separatorPx > heightPx) newPage()
            if (current.isEmpty()) continue // a scene break at the top of a page adds nothing
            current += PageSlice(block.index, 0, 0)
            used += gap + typography.separatorPx
            previousKind = block.kind
            continue
        }

        val text = block.text
        var start = 0
        while (start < text.length) {
            val gap = typography.gapPx(previousKind, block.kind)
            val style = typography.style(block.kind, continuation = start > 0)
            val layout = measurer.measure(text.substring(start), style, constraints = constraints)
            val available = heightPx - used - gap

            if (layout.size.height <= available) {
                current += PageSlice(block.index, start, text.length)
                used += gap + layout.size.height
                previousKind = block.kind
                break
            }

            var lines = 0
            while (lines < layout.lineCount && layout.getLineBottom(lines) <= available) lines++
            val splittable = block.kind != TextBlock.Kind.HEADING || current.isEmpty()
            if (lines == 0 || !splittable) {
                if (current.isEmpty()) lines = 1.coerceAtMost(layout.lineCount) else {
                    newPage()
                    continue
                }
            }
            if (lines >= layout.lineCount) {
                current += PageSlice(block.index, start, text.length)
                newPage()
                break
            }
            val cut = start + layout.getLineEnd(lines - 1)
            current += PageSlice(block.index, start, cut, lines)
            newPage()
            start = cut
            while (start < text.length && text[start].isWhitespace()) start++
        }
    }
    newPage()
    if (pages.isEmpty()) pages += ReaderPage(listOf(PageSlice(0, 0, 0)))
    return pages
}

/** The page showing ([blockIndex], [charOffset]). */
fun pageIndexFor(pages: List<ReaderPage>, blockIndex: Int, charOffset: Int): Int {
    var index = 0
    for ((i, page) in pages.withIndex()) {
        val f = page.first
        if (f.blockIndex < blockIndex || (f.blockIndex == blockIndex && f.start <= charOffset)) index = i else break
    }
    return index
}
