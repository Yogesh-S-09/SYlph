package com.msy.sylph.source.opds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpdsParserTest {

    private fun feed(name: String, url: String): OpdsFeed =
        javaClass.getResourceAsStream("/opds/$name")!!.use { OpdsParser.parseFeed(it, url) }

    @Test
    fun gutenbergRootIsNavigation() {
        val f = feed("gutenberg-root.xml", "https://www.gutenberg.org/ebooks.opds/")
        assertEquals("Project Gutenberg", f.title)
        assertEquals("Free eBooks since 1971.", f.subtitle)
        assertEquals("https://www.gutenberg.org/catalog/osd-books.xml", f.searchDescriptionUrl)
        assertNull(f.searchTemplate)
        assertTrue(f.canSearch)
        assertEquals("https://www.gutenberg.org/ebooks.opds/", f.startUrl)
        assertEquals(3, f.entries.size)
        val popular = f.entries[0]
        assertEquals("Popular", popular.title)
        assertFalse(popular.isPublication)
        assertEquals("https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads", popular.navigationUrl)
        assertEquals("Our most popular books.", popular.summary)
        assertTrue(popular.thumbnailUrl!!.startsWith("data:image/png;base64,"))
        assertFalse(f.isSingleBook)
    }

    @Test
    fun gutenbergListHasNextPageAndAuthorsAsText() {
        val f = feed("gutenberg-popular.xml", "https://www.gutenberg.org/ebooks/search.opds/")
        assertEquals("https://www.gutenberg.org/ebooks/search.opds/?start_index=26", f.nextUrl)
        val first = f.entries.first()
        assertEquals("Pride and Prejudice", first.title)
        assertEquals("https://www.gutenberg.org/ebooks/1342.opds", first.navigationUrl)
        assertEquals("Jane Austen", first.byline)
    }

    @Test
    fun gutenbergBookPageIsOneBookInTwoEditions() {
        val f = feed("gutenberg-book.xml", "https://www.gutenberg.org/ebooks/1342.opds")
        assertTrue(f.isSingleBook)
        assertEquals(2, f.entries.size)
        val noImages = f.entries[0]
        assertEquals("urn:gutenberg:1342:2", noImages.id)
        assertEquals(listOf("Austen, Jane"), noImages.authors)
        assertEquals("en", noImages.language)
        assertEquals("1998-06-01T00:00:00+00:00", noImages.issued)
        assertTrue("Love stories" in noImages.categories)
        assertEquals("https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg", noImages.coverUrl)
        assertEquals("https://www.gutenberg.org/cache/epub/1342/pg1342.cover.small.jpg", noImages.thumbnailUrl)

        val epub = noImages.epubs.single()
        assertEquals("https://www.gutenberg.org/ebooks/1342.epub.noimages", epub.url)
        assertEquals(609138L, epub.length)
        assertEquals("EPUB (older e-readers, no images)", epub.title)
        assertTrue(epub.isFree)
        assertEquals(2, noImages.acquisitions.size) // EPUB and Kindle

        // XHTML content becomes paragraphs of plain text.
        val text = noImages.summary!!
        assertTrue(text.startsWith("This edition had all images removed.\n\nTitle: Pride and Prejudice"))
        assertFalse("<p>" in text)
        assertTrue("Reading ease score: 69.2 (8th & 9th grade)." in text)

        assertTrue(noImages.related.any { it.title == "By Austen, Jane…" && it.url == "https://www.gutenberg.org/ebooks/author/68.opds" })
        assertNull(noImages.navigationUrl)

        // The illustrated edition: two EPUBs, smallest first.
        val images = f.entries[1].epubs
        assertEquals(listOf(24864457L, 24876678L), images.map { it.length })
    }

    @Test
    fun calibreStyleFeed() {
        val f = feed("calibre-books.xml", "http://192.168.1.20:8080/opds/navcatalog/4f6e6577657374")
        assertEquals("http://192.168.1.20:8080/opds/search/{searchTerms}", f.searchTemplate)
        assertEquals("http://192.168.1.20:8080/opds/navcatalog/4f6e6577657374?offset=25", f.nextUrl)
        assertEquals("http://192.168.1.20:8080/favicon.png", f.iconUrl)

        val hobbit = f.entries[0]
        assertTrue(hobbit.isPublication)
        assertEquals(listOf("J. R. R. Tolkien"), hobbit.authors)
        assertEquals("eng", hobbit.language)
        assertEquals("Allen & Unwin", hobbit.publisher)
        assertEquals("1937", hobbit.issued)
        assertEquals(listOf("Fantasy"), hobbit.categories)
        assertEquals("In a hole in the ground there lived a hobbit.\n\nSecond paragraph.\nNext line.", hobbit.summary)
        // Spaces in paths are escaped; the cover beats the thumbnail and vice versa.
        assertEquals("http://192.168.1.20:8080/get/epub/12/Calibre%20Library", hobbit.epubs.single().url)
        assertEquals("http://192.168.1.20:8080/get/cover/12/Calibre%20Library", hobbit.coverUrl)
        assertEquals("http://192.168.1.20:8080/get/thumb/12/Calibre%20Library", hobbit.thumbnailUrl)
        // The "type=entry" alternate is the same book, not a place to navigate to.
        assertNull(hobbit.navigationUrl)
        assertEquals("J. R. R. Tolkien", hobbit.byline)

        val category = f.entries[1]
        assertFalse(category.isPublication)
        assertEquals("http://192.168.1.20:8080/opds/category/fantasy", category.navigationUrl)
        assertEquals("42 books", category.summary)
        assertFalse(f.isSingleBook)
    }

    @Test
    fun entryDocumentBecomesAOneEntryFeed() {
        val f = feed("entry.xml", "https://example.org/opds/books/1/")
        assertEquals(1, f.entries.size)
        val epub = f.entries.single().epubs.single()
        assertEquals("https://example.org/opds/books/1/book.epub", epub.url)
        assertTrue(epub.isEpub)
        assertTrue(epub.isFree)
    }

    @Test
    fun webPageIsRejectedWithAReadableMessage() {
        try {
            feed("webpage.html", "https://example.org/")
            fail("a web page parsed as a catalogue")
        } catch (e: OpdsException) {
            assertNotNull(e.message)
            assertTrue(e.message!!.contains("catalogue"))
        }
    }

    @Test
    fun openSearchDescriptionGivesTheAtomTemplate() {
        val template = javaClass.getResourceAsStream("/opds/osd.xml")!!.use {
            OpdsParser.parseSearchTemplate(it, "https://books.example.org/catalog/osd.xml")
        }
        assertEquals("https://books.example.org/opds/search?q={searchTerms}&page={startPage?}", template)
        assertEquals(
            "https://books.example.org/opds/search?q=pride%20%26%20prejudice&page=",
            OpenSearch.fill(template!!, " pride & prejudice "),
        )
    }

    @Test
    fun openSearchFillsRequiredAndOptionalParameters() {
        assertEquals(
            "https://x.org/s/caf%C3%A9?start=1&count=&lang=*",
            OpenSearch.fill("https://x.org/s/{searchTerms}?start={startIndex}&count={count?}&lang={language}", "café"),
        )
    }
}
