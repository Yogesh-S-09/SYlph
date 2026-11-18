package com.msy.sylph.reader.epub

import com.msy.sylph.core.model.TextBlock
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Turns one (X)HTML resource into addressable [TextBlock]s: headings, paragraphs, quotes,
 * scene breaks and captions. Inline markup (em, a, span …) is flattened into its block.
 * Block indices are what progress, bookmarks and TTS positions refer to, so the mapping
 * must stay deterministic for a given input.
 */
object HtmlBlocks {

    fun parse(html: String): List<TextBlock> {
        val out = mutableListOf<Pair<TextBlock.Kind, String>>()
        walk(Jsoup.parse(html).body(), out, inQuote = false)

        // Drop leading, trailing and repeated scene breaks.
        val cleaned = mutableListOf<Pair<TextBlock.Kind, String>>()
        for (block in out) {
            if (block.first == TextBlock.Kind.SEPARATOR &&
                (cleaned.isEmpty() || cleaned.last().first == TextBlock.Kind.SEPARATOR)
            ) continue
            cleaned += block
        }
        if (cleaned.lastOrNull()?.first == TextBlock.Kind.SEPARATOR) cleaned.removeAt(cleaned.lastIndex)

        return cleaned.mapIndexed { i, (kind, text) -> TextBlock(i, kind, text) }
    }

    private fun walk(el: Element, out: MutableList<Pair<TextBlock.Kind, String>>, inQuote: Boolean) {
        val pending = StringBuilder()
        val textKind = if (inQuote) TextBlock.Kind.QUOTE else TextBlock.Kind.PARAGRAPH

        fun add(kind: TextBlock.Kind, raw: String) {
            val text = clean(raw)
            when {
                text.isEmpty() -> Unit
                kind != TextBlock.Kind.HEADING && isSceneBreak(text) -> out += TextBlock.Kind.SEPARATOR to ""
                else -> out += kind to text
            }
        }

        fun flush() {
            add(textKind, pending.toString())
            pending.clear()
        }

        for (node in el.childNodes()) {
            when (node) {
                is TextNode -> pending.append(node.wholeText)
                is Element -> when (node.normalName()) {
                    in HEADINGS -> { flush(); add(TextBlock.Kind.HEADING, node.text()) }
                    in TEXT_BLOCKS -> { flush(); add(textKind, node.text()) }
                    "blockquote" -> { flush(); walk(node, out, inQuote = true) }
                    "hr" -> { flush(); out += TextBlock.Kind.SEPARATOR to "" }
                    "figcaption", "caption" -> { flush(); add(TextBlock.Kind.IMAGE_CAPTION, node.text()) }
                    "br" -> pending.append(' ')
                    in SKIPPED -> Unit
                    in INLINE -> pending.append(node.text())
                    else -> { flush(); walk(node, out, inQuote) }
                }
            }
        }
        flush()
    }

    private fun clean(s: String): String =
        s.replace(' ', ' ').replace(WHITESPACE, " ").trim()

    private fun isSceneBreak(text: String): Boolean = text.length <= 12 && SCENE_BREAK.matches(text)

    private val WHITESPACE = Regex("\\s+")
    private val SCENE_BREAK = Regex("[*~#•·◇◆○●=_ -]+")
    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val TEXT_BLOCKS = setOf("p", "li", "dt", "dd", "pre", "address")
    private val SKIPPED = setOf("script", "style", "head", "title", "img", "svg", "audio", "video", "object", "iframe")
    private val INLINE = setOf(
        "a", "abbr", "b", "bdi", "bdo", "cite", "code", "data", "dfn", "em", "i", "kbd", "mark", "q",
        "rb", "rp", "rt", "ruby", "s", "samp", "small", "span", "strong", "sub", "sup", "time", "u", "var", "wbr",
    )
}
