package com.msy.sylph.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLibraryTest {

    @Test
    fun keysOfOnlineNovels() {
        val key = WebKey.of("royalroad", "fiction/21220/mother-of-learning")
        assertEquals("web:royalroad:fiction/21220/mother-of-learning", key)
        assertTrue(WebKey.isWeb(key))
        assertEquals("royalroad" to "fiction/21220/mother-of-learning", WebKey.parse(key))
        // Paths may hold colons (full addresses).
        assertEquals("src" to "https://site.example/novel/1", WebKey.parse(WebKey.of("src", "https://site.example/novel/1")))
        assertFalse(WebKey.isWeb("/data/user/0/com.msy.sylph/files/books/abc.epub"))
        assertNull(WebKey.parse("/data/user/0/com.msy.sylph/files/books/abc.epub"))
        assertNull(WebKey.parse("web::nothing"))
    }

    @Test
    fun knownChaptersKeepTheirPlace() {
        fun ch(path: String, title: String = path) = OnlineChapter(path, title)
        val old = listOf(ch("c1"), ch("c2"), ch("c3"))

        // New chapters go after the known ones; renamed ones take the new title in place.
        val fresh = listOf(ch("c0"), ch("c1"), ch("c2", "Chapter 2 (revised)"), ch("c3"), ch("c4"))
        val merged = WebLibrary.merge(old, fresh)
        assertEquals(listOf("c1", "c2", "c3", "c0", "c4"), merged.map { it.path })
        assertEquals("Chapter 2 (revised)", merged[1].title)

        // A chapter the site took down stays, so later chapters keep their numbers.
        assertEquals(listOf("c1", "c2", "c3"), WebLibrary.merge(old, listOf(ch("c1"), ch("c3"))).map { it.path })

        // Nothing known yet: the source's order.
        assertEquals(fresh, WebLibrary.merge(emptyList(), fresh))
    }

    @Test
    fun episodesWhoseAddressChangesKeepTheirPlace() {
        // A source that puts a fresh token in every episode's address.
        fun ep(n: Int, token: String, title: String = "Episode $n", section: String? = null) =
            OnlineChapter("t=$token&ep=$n", title, number = n.toFloat(), section = section)
        val old = listOf(ep(1, "a"), ep(2, "a"), ep(3, "a"))
        val fresh = listOf(ep(1, "b"), ep(2, "b"), ep(3, "b"), ep(4, "b"))
        assertEquals(mapOf(0 to 0, 1 to 1, 2 to 2), WebLibrary.match(old, fresh))
        // An update replaces them in place (new addresses) and adds only the new episode.
        assertEquals(listOf("t=b&ep=1", "t=b&ep=2", "t=b&ep=3", "t=b&ep=4"), WebLibrary.merge(old, fresh).map { it.path })

        // The same number in two seasons: told apart by the season.
        val seasons = listOf(ep(1, "a", section = "Season 1"), ep(1, "a", section = "Season 2"))
        val seasonsNow = listOf(ep(1, "b", section = "Season 2"), ep(1, "b", section = "Season 1"))
        assertEquals(mapOf(0 to 1, 1 to 0), WebLibrary.match(seasons, seasonsNow))

        // No numbers: by title; a title two episodes share is not trusted.
        fun t(path: String, title: String) = OnlineChapter(path, title)
        assertEquals(
            mapOf(0 to 1),
            WebLibrary.match(listOf(t("x1", "Pilot"), t("x2", "Special"), t("x3", "Special")), listOf(t("y0", "Special"), t("y1", "Pilot"), t("y2", "Special"))),
        )
    }
}
