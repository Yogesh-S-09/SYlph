package com.msy.sylph.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PronunciationTest {
    @Test
    fun noEntriesKeepsTextAndIdentityMap() {
        val p = Pronunciation.apply("Han Li smiled", emptyList())
        assertEquals("Han Li smiled", p.text)
        assertEquals(4, p.original(4))
        assertEquals(13, p.original(13))
    }

    @Test
    fun replacesWholeWordsIgnoringCase() {
        val p = Pronunciation.apply("Qi and qi but not Qing", listOf(PronunciationEntry("qi", "chee")))
        assertEquals("chee and chee but not Qing", p.text)
    }

    @Test
    fun mapsRangesBackToOriginalWords() {
        // "Han Li smiled" -> "Hahn Lee smiled"
        val p = Pronunciation.apply(
            "Han Li smiled",
            listOf(PronunciationEntry("Han", "Hahn"), PronunciationEntry("Li", "Lee")),
        )
        assertEquals("Hahn Lee smiled", p.text)
        // "Lee" is 5..8 in the new text, "Li" is 4..6 in the original.
        assertEquals(4, p.original(5))
        assertEquals(6, p.original(8))
        // "smiled" 9..15 -> 7..13
        assertEquals(7, p.original(9))
        assertEquals(13, p.original(15))
        // "Hahn" 0..4 -> "Han" 0..3
        assertEquals(0, p.original(0))
        assertEquals(3, p.original(4))
    }

    @Test
    fun partialWordsOnlyWhenNotWholeWord() {
        val whole = Pronunciation.apply("Qingyun", listOf(PronunciationEntry("Qing", "Ching")))
        assertEquals("Qingyun", whole.text)
        val part = Pronunciation.apply("Qingyun", listOf(PronunciationEntry("Qing", "Ching", wholeWord = false)))
        assertEquals("Chingyun", part.text)
        assertEquals(4, part.original(5)) // 'y' after "Ching"
    }

    @Test
    fun caseSensitiveEntry() {
        val p = Pronunciation.apply("Mo mo", listOf(PronunciationEntry("Mo", "Moh", ignoreCase = false)))
        assertEquals("Moh mo", p.text)
    }
}
