package com.msy.sylph.feature.library

import com.msy.sylph.core.data.Category
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.model.EntryStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryOrganizerTest {
    private fun book(
        key: String,
        chapters: Int = 10,
        read: Int = 0,
        lastRead: Long? = null,
        source: String? = null,
        status: EntryStatus = EntryStatus.UNKNOWN,
        bookmarks: Int = 0,
        downloaded: Int = 0,
        authors: List<String> = listOf("A"),
        categories: Set<Long> = emptySet(),
        added: Long = 0,
    ) = LibraryBook(
        key = key, title = key, authors = authors, coverPath = null, description = null, chapterCount = chapters,
        addedAt = added, lastReadAt = lastRead, progressChapter = if (lastRead != null) 0 else null, progressFraction = null,
        readCount = read, categoryIds = categories, sourceId = source, sourceName = source?.uppercase(), status = status,
        bookmarkCount = bookmarks, downloadedCount = downloaded,
    )

    private val books = listOf(
        book("epub", lastRead = 5),
        book("web-new", source = "rr"),
        book("web-done", read = 10, source = "rr", status = EntryStatus.COMPLETED, downloaded = 2, bookmarks = 1, lastRead = 9),
    )

    @Test
    fun filtersAreTriState() {
        fun keys(p: LibraryPrefs, only: Boolean = false) = books.filteredBy(p, only).map { it.key }
        assertEquals(listOf("epub", "web-done"), keys(LibraryPrefs(filterDownloaded = TriState.INCLUDE)))
        assertEquals(listOf("web-new"), keys(LibraryPrefs(filterDownloaded = TriState.EXCLUDE)))
        assertEquals(listOf("epub", "web-new"), keys(LibraryPrefs(filterUnread = TriState.INCLUDE)))
        assertEquals(listOf("web-new"), keys(LibraryPrefs(filterStarted = TriState.EXCLUDE)))
        assertEquals(listOf("web-done"), keys(LibraryPrefs(filterBookmarked = TriState.INCLUDE, filterCompleted = TriState.INCLUDE)))
        // Downloaded only wins over the user's own Downloaded filter.
        assertEquals(listOf("epub", "web-done"), keys(LibraryPrefs(filterDownloaded = TriState.EXCLUDE), only = true))
    }

    @Test
    fun unreadCountKeepsFinishedBooksLast() {
        val list = listOf(book("a", read = 10), book("b", read = 8), book("c", read = 1))
        assertEquals(listOf("c", "b", "a"), list.sortedFor(LibrarySort.UNREAD, ascending = false).map { it.key })
        assertEquals(listOf("b", "c", "a"), list.sortedFor(LibrarySort.UNREAD, ascending = true).map { it.key })
    }

    @Test
    fun randomOrderDependsOnTheSeedOnly() {
        val list = (1..20).map { book("b$it") }
        assertEquals(list.sortedFor(LibrarySort.RANDOM, true, 7).map { it.key }, list.reversed().sortedFor(LibrarySort.RANDOM, false, 7).map { it.key })
    }

    @Test
    fun groupsMakeTabs() {
        assertEquals(listOf("Local", "RR"), buildTabs(books, emptyList(), LibraryGroup.SOURCE).map { it.name })
        assertEquals(listOf("Completed", "Unknown"), buildTabs(books, emptyList(), LibraryGroup.STATUS).map { it.name })
        val two = listOf(book("x", authors = listOf("Ann", "bob")), book("y", authors = listOf("Bob")), book("z", authors = emptyList()))
        assertEquals(listOf("Ann" to 1, "bob" to 2, "Unknown author" to 1), buildTabs(two, emptyList(), LibraryGroup.AUTHOR).map { it.name to it.books.size })
        val cats = listOf(Category(1, "Fav", 0))
        val tabs = buildTabs(listOf(book("in", categories = setOf(1)), book("out")), cats, LibraryGroup.CATEGORY)
        assertEquals(listOf("Default" to listOf("out"), "Fav" to listOf("in")), tabs.map { t -> t.name to t.books.map { it.key } })
        // A category with none of this library's books (it holds books of another library) isn't a tab.
        val other = listOf(Category(1, "Fav", 0), Category(2, "Novels only", 1))
        assertEquals(listOf("Default", "Fav"), buildTabs(listOf(book("in", categories = setOf(1)), book("out")), other, LibraryGroup.CATEGORY).map { it.name })
    }
}
