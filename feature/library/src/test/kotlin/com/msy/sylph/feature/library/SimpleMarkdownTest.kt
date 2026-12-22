package com.msy.sylph.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleMarkdownTest {
    @Test
    fun rendersWhatSourcesUse() {
        val text = "★ 4.58\n**Type:** Manhua · **Origin:** Chinese\n\n---\n\nStory *here*.\n\n**Alternative Names:**\n- One\n- Two\n[Site](https://example.org)"
        assertTrue(SimpleMarkdown.looksLikeMarkdown(text))
        val out = SimpleMarkdown.render(text)
        assertEquals("★ 4.58\nType: Manhua · Origin: Chinese\n\nStory here.\n\nAlternative Names:\n• One\n• Two\nSite", out.text)
        assertEquals(3, out.spanStyles.count { it.item.fontWeight != null })
    }

    @Test
    fun leavesPlainTextAlone() {
        val text = "snake_case_name and 2*3*4"
        assertEquals(text, SimpleMarkdown.render(text).text)
    }
}
