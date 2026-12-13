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
}
