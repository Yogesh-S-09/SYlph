package com.msy.sylph.feature.library

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

/**
 * The bits of Markdown sources put in descriptions (as Mihon shows them): **bold**, *italic*,
 * # headings, - lists, [links](…) and --- rules (dropped). Anything else stays as written.
 */
internal object SimpleMarkdown {
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val inline = Regex("""\*\*(.+?)\*\*|__(.+?)__|(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])|(?<!\w)_(?!\s)(.+?)(?<!\s)_(?!\w)|\[([^\]]+)]\((https?://[^)\s]+)\)""")

    fun looksLikeMarkdown(text: String) = text.contains("**") || text.contains("](") || text.lines().any { rule.matches(it) || it.trimStart().startsWith("#") }

    fun render(text: String): AnnotatedString = buildAnnotatedString {
        val lines = text.lines().filterNot { rule.matches(it) }
            // Rules leave blank lines behind: no more than one in a row.
            .fold(mutableListOf<String>()) { acc, l -> if (l.isBlank() && acc.lastOrNull()?.isBlank() == true) acc else acc.apply { add(l) } }
            .dropWhile { it.isBlank() }
        lines.forEachIndexed { i, raw ->
            if (i > 0) append('\n')
            val trimmed = raw.trimStart()
            when {
                trimmed.startsWith("#") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(trimmed.trimStart('#').trim()) }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    append("• ")
                    inline(trimmed.drop(2))
                }
                else -> inline(raw)
            }
        }
    }

    private fun AnnotatedString.Builder.inline(text: String) {
        var at = 0
        for (m in inline.findAll(text)) {
            append(text.substring(at, m.range.first))
            val g = m.groups
            when {
                g[1] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(g[1]!!.value) }
                g[2] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(g[2]!!.value) }
                g[3] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(g[3]!!.value) }
                g[4] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(g[4]!!.value) }
                g[5] != null -> withLink(LinkAnnotation.Url(g[6]!!.value)) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(g[5]!!.value) }
                }
            }
            at = m.range.last + 1
        }
        append(text.substring(at))
    }
}
