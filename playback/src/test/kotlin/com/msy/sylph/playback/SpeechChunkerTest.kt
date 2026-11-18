package com.msy.sylph.playback

import com.msy.sylph.core.model.TextBlock
import com.msy.sylph.core.model.TextBlock.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SpeechChunkerTest {

    private fun block(i: Int, text: String, kind: Kind = Kind.PARAGRAPH) = TextBlock(i, kind, text)

    @Test
    fun shortBlocksAreOneChunkAndSeparatorsAreSkipped() {
        val chunks = SpeechChunker.chunks(
            listOf(block(0, "Chapter One", Kind.HEADING), block(1, "", Kind.SEPARATOR), block(2, "Hello there.")),
            locale = Locale.ENGLISH,
        )
        assertEquals(
            listOf(SpeechChunk(0, 0, "Chapter One"), SpeechChunk(2, 0, "Hello there.")),
            chunks,
        )
    }

    @Test
    fun longBlocksSplitAtSentencesWithFirstSentenceIndex() {
        val text = "One one one one. Two two two two. Three three three. Four four four four. Five."
        val chunks = SpeechChunker.chunks(listOf(block(5, text)), maxChars = 40, locale = Locale.ENGLISH)
        assertEquals(
            listOf(
                SpeechChunk(5, 0, "One one one one. Two two two two."),
                SpeechChunk(5, 2, "Three three three. Four four four four."),
                SpeechChunk(5, 4, "Five."),
            ),
            chunks,
        )
    }

    @Test
    fun runOnSentenceIsHardSplitAtWords() {
        val text = List(30) { "word" }.joinToString(" ")
        val chunks = SpeechChunker.chunks(listOf(block(0, text)), maxChars = 40, locale = Locale.ENGLISH)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.text.length <= 40 })
        assertEquals(text, chunks.joinToString(" ") { it.text })
    }
}
