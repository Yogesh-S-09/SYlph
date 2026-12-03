package com.msy.sylph.feature.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.TextLayoutResult

/** A character position in a chapter: block and offset in the block's text. */
internal data class TextPos(val block: Int, val char: Int) : Comparable<TextPos> {
    override fun compareTo(other: TextPos): Int =
        if (block != other.block) block.compareTo(other.block) else char.compareTo(other.char)
}

/** Selected text from [start] to [end] (exclusive), possibly over several paragraphs. */
internal data class TextSelection(val start: TextPos, val end: TextPos) {
    /** The part of [block] (of [length] characters) that is selected, or null. */
    fun rangeIn(block: Int, length: Int): IntRange? {
        if (block < start.block || block > end.block) return null
        val s = if (block == start.block) start.char else 0
        val e = if (block == end.block) end.char else length
        return if (e > s) s until e else null
    }
}

/** Where each paragraph of the shown page is laid out, to find the text under a finger. */
internal class PageHitMap {
    private class Slice(val block: Int, val start: Int, val layout: TextLayoutResult, val coords: LayoutCoordinates)

    /** The page area the gestures are measured in. */
    var container: LayoutCoordinates? = null
    private var page: Any? = null
    private val slices = HashMap<Int, Slice>()

    /** A new page is shown: forget the old paragraphs. */
    fun showPage(key: Any) {
        if (key != page) {
            page = key
            slices.clear()
        }
    }

    fun register(key: Any, index: Int, block: Int, start: Int, layout: TextLayoutResult, coords: LayoutCoordinates) {
        if (key == page) slices[index] = Slice(block, start, layout, coords)
    }

    /** The text position under [point] (in [container] coordinates), or the nearest one. */
    fun hit(point: Offset): TextPos? {
        val box = container ?: return null
        var best: Pair<Float, TextPos>? = null
        for (s in slices.values) {
            if (!s.coords.isAttached || !box.isAttached) continue
            val origin = box.localPositionOf(s.coords, Offset.Zero)
            val local = point - origin
            val h = s.layout.size.height.toFloat()
            val distance = when {
                local.y < 0 -> -local.y
                local.y > h -> local.y - h
                else -> 0f
            }
            if (best == null || distance < best.first) {
                val y = local.y.coerceIn(0f, (h - 1).coerceAtLeast(0f))
                val offset = s.layout.getOffsetForPosition(Offset(local.x, y))
                best = distance to TextPos(s.block, s.start + offset)
            }
        }
        return best?.second
    }
}

/** The word around [char] in [text] (letters, digits and apostrophes), at least one character. */
internal fun wordAt(text: String, char: Int): IntRange {
    if (text.isEmpty()) return 0 until 0
    val i = char.coerceIn(0, text.length - 1)
    fun inWord(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’'
    if (!inWord(text[i])) return i..i
    var s = i
    while (s > 0 && inWord(text[s - 1])) s--
    var e = i
    while (e < text.length - 1 && inWord(text[e + 1])) e++
    return s..e
}
