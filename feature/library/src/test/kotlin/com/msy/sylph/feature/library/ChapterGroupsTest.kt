package com.msy.sylph.feature.library

import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterGroupsTest {
    private fun chapter(i: Int, vararg sections: String) =
        Installment(SourceId.Local, "book", "c$i", "Chapter $i", sections = sections.toList())

    private fun lines(list: List<Installment>, depth: Int, resume: Int? = null, toggled: Set<String> = emptySet()) =
        groupChapters(list, list.indices.toList(), depth, resume, toggled) { false }

    @Test
    fun seasonsFoldAndTheOneBeingWatchedIsOpen() {
        val list = (0 until 3).map { chapter(it, "Season 1") } + (3 until 5).map { chapter(it, "Season 2") }
        val out = lines(list, GROUPS_ALL, resume = 3)
        val groups = out.filterIsInstance<ChapterLine.Group>()
        assertEquals(listOf("Season 1", "Season 2"), groups.map { it.title })
        assertEquals(listOf(false, true), groups.map { it.open })
        assertEquals(listOf(3, 4), out.filterIsInstance<ChapterLine.Chapter>().map { it.index })
    }

    @Test
    fun offIsAFlatList() {
        val list = (0 until 3).map { chapter(it, "Season 1") }
        assertTrue(lines(list, GROUPS_OFF).all { it is ChapterLine.Chapter })
    }

    @Test
    fun longListsFoldByHundredsAndTogglingOpensOne() {
        val list = (0 until 250).map { chapter(it) }
        val closed = lines(list, 1)
        assertEquals(listOf("1 – 100", "101 – 200", "201 – 250"), closed.filterIsInstance<ChapterLine.Group>().map { it.title })
        // With nothing being read, the first opens.
        assertEquals(100, closed.count { it is ChapterLine.Chapter })
        val id = closed.filterIsInstance<ChapterLine.Group>()[2].id
        val opened = lines(list, 1, toggled = setOf(id))
        assertEquals(150, opened.count { it is ChapterLine.Chapter })
    }

    @Test
    fun bookPartsNestAsDeepAsAllowed() {
        val list = listOf(chapter(0, "Part 1", "Volume 1"), chapter(1, "Part 1", "Volume 2"), chapter(2, "Part 2"))
        val two = lines(list, 2, resume = 1)
        assertEquals(listOf("Part 1" to 0, "Volume 1" to 1, "Volume 2" to 1, "Part 2" to 0), two.filterIsInstance<ChapterLine.Group>().map { it.title to it.level })
        val one = lines(list, 1, resume = 1)
        assertEquals(listOf("Part 1", "Part 2"), one.filterIsInstance<ChapterLine.Group>().map { it.title })
    }
}

class ChapterOrderTest {
    private fun ep(n: Float?, at: Long?, season: String? = null) =
        com.msy.sylph.core.model.Installment(com.msy.sylph.core.model.SourceId.Local, "book", key = "k$n$at$season", title = "E$n", number = n, uploadedAtEpochMs = at, sections = listOfNotNull(season))

    @org.junit.Test
    fun byDateKeepsSeasonsTogetherAndUndatedLast() {
        val list = listOf(ep(6f, 600, "S1"), ep(9f, 900, "S1"), ep(1f, 100, "S1"), ep(2f, null, "S1"), ep(1f, 50, "S2"))
        org.junit.Assert.assertEquals(listOf(2, 0, 1, 3, 4), orderChapters(list, list.indices.toList(), ChapterOrder.DATE))
        org.junit.Assert.assertEquals(listOf(2, 3, 0, 1, 4), orderChapters(list, list.indices.toList(), ChapterOrder.NUMBER))
        org.junit.Assert.assertEquals(listOf(0, 1, 2, 3, 4), orderChapters(list, list.indices.toList(), ChapterOrder.SOURCE))
    }
}

class ChapterRunsTest {
    @org.junit.Test
    fun reversedRunsStillStartAtTheFirstChapter() {
        val list = (0 until 250).map { i -> com.msy.sylph.core.model.Installment(com.msy.sylph.core.model.SourceId.Local, "book", "c$i", "Chapter $i") }
        val lines = groupChapters(list, list.indices.reversed().toList(), GROUPS_ALL, resume = null, toggled = emptySet()) { false }
        val titles = lines.filterIsInstance<ChapterLine.Group>().map { it.title }
        org.junit.Assert.assertEquals(listOf("201 – 250", "101 – 200", "1 – 100"), titles)
    }
}
