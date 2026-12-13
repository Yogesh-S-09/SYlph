package com.msy.sylph.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterMatchTest {
    @Test
    fun readsChapterNumbers() {
        assertEquals(12f, ChapterMatch.numberOf("Chapter 12: The End"))
        assertEquals(12.5f, ChapterMatch.numberOf("Ch. 12.5 - Interlude"))
        assertEquals(3f, ChapterMatch.numberOf("3. Morning"))
        assertEquals(7f, ChapterMatch.numberOf("第7章 开始"))
        assertNull(ChapterMatch.numberOf("Prologue"))
    }

    @Test
    fun pairsByNumberThenTitle() {
        val old = listOf(ChapterRef("Prologue"), ChapterRef("Chapter 1"), ChapterRef("Chapter 2"))
        val new = listOf(ChapterRef("Ch. 1 - Start"), ChapterRef("Ch. 2 - Next"), ChapterRef("Ch. 3"), ChapterRef("prologue!"))
        assertEquals(mapOf(0 to 3, 1 to 0, 2 to 1), ChapterMatch.pairs(old, new))
    }

    @Test
    fun sameLengthListsWithNothingInCommonPairByPlace() {
        val old = listOf(ChapterRef("Alpha"), ChapterRef("Beta"))
        val new = listOf(ChapterRef("One"), ChapterRef("Two"))
        assertEquals(mapOf(0 to 0, 1 to 1), ChapterMatch.pairs(old, new))
        assertEquals(emptyMap<Int, Int>(), ChapterMatch.pairs(old, new + ChapterRef("Three")))
    }

    @Test
    fun marksReadUpToTheHighestNumberRead() {
        val old = listOf(ChapterRef("Chapter 1"), ChapterRef("Chapter 2"), ChapterRef("Side story"))
        val new = (1..4).map { ChapterRef("Chapter $it") } + ChapterRef("Side story")
        val pairs = ChapterMatch.pairs(old, new)
        // Chapter 2 read (and so 1 too, as Mihon does), and the side story.
        assertEquals(setOf(0, 1, 4), ChapterMatch.readInNew(old, new, setOf(1, 2), pairs))
    }
}

class ReleaseDatesTest {
    private val zone = ZoneOffset.UTC
    private val now = LocalDate.of(2024, 6, 1).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun readsCommonForms() {
        assertEquals(day(2024, 1, 15), ReleaseDates.parse("2024-01-15", now, zone))
        assertEquals(day(2024, 1, 15), ReleaseDates.parse("Jan 15, 2024", now, zone))
        assertEquals(day(2024, 1, 15), ReleaseDates.parse("January 15th, 2024", now, zone))
        assertEquals(now - 3 * 86_400_000L, ReleaseDates.parse("3 days ago", now, zone))
        assertEquals(day(2024, 1, 15), ReleaseDates.parse((day(2024, 1, 15) / 1000).toString(), now, zone))
    }

    @Test
    fun refusesNonsense() {
        assertNull(ReleaseDates.parse("soon", now, zone))
        assertNull(ReleaseDates.parse("", now, zone))
        assertNull(ReleaseDates.parse("2099-01-01", now, zone))
    }
}
