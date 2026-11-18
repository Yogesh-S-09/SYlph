package com.msy.sylph.reader.epub

import com.msy.sylph.core.model.TextBlock.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlBlocksTest {

    private fun kinds(html: String) = HtmlBlocks.parse(html).map { it.kind to it.text }

    @Test
    fun headingsParagraphsAndInlineMarkup() {
        val html = """
            <html><head><title>ignored</title><style>p{}</style></head><body>
              <h1>Chapter&nbsp;One</h1>
              <p>The wind <em>turned</em>, and the <a href="#">sylph</a> woke.</p>
              <p>   </p>
              <p>Second   paragraph.</p>
            </body></html>
        """.trimIndent()
        assertEquals(
            listOf(
                Kind.HEADING to "Chapter One",
                Kind.PARAGRAPH to "The wind turned, and the sylph woke.",
                Kind.PARAGRAPH to "Second paragraph.",
            ),
            kinds(html),
        )
    }

    @Test
    fun nestedContainersQuotesBreaksAndCaptions() {
        val html = """
            <body><section><div>Loose text in a <i>div</i>.<p>Inside.</p></div>
            <blockquote><p>Quoted one.</p><p>Quoted two.</p></blockquote>
            <p>* * *</p><hr/>
            <figure><img src="a.png"/><figcaption>A map.</figcaption></figure>
            <ul><li>Item</li></ul></section></body>
        """.trimIndent()
        assertEquals(
            listOf(
                Kind.PARAGRAPH to "Loose text in a div.",
                Kind.PARAGRAPH to "Inside.",
                Kind.QUOTE to "Quoted one.",
                Kind.QUOTE to "Quoted two.",
                Kind.SEPARATOR to "",
                Kind.IMAGE_CAPTION to "A map.",
                Kind.PARAGRAPH to "Item",
            ),
            kinds(html),
        )
    }

    @Test
    fun indicesAreSequentialAndBreaksCollapse() {
        val blocks = HtmlBlocks.parse("<hr/><p>a</p><hr/><hr/><p>b</p><hr/>")
        assertEquals(listOf(0, 1, 2), blocks.map { it.index })
        assertEquals(listOf(Kind.PARAGRAPH, Kind.SEPARATOR, Kind.PARAGRAPH), blocks.map { it.kind })
    }
}
