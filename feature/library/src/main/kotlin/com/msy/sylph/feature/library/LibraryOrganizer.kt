package com.msy.sylph.feature.library

import com.msy.sylph.core.data.Category
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.model.EntryStatus
import java.text.Collator
import kotlin.random.Random

/** How the library is ordered (TachiyomiSY's sort options). */
enum class LibrarySort(val label: String) {
    TITLE("Alphabetically"),
    TOTAL_CHAPTERS("Total chapters"),
    LAST_READ("Last read"),
    LAST_CHECKED("Last update check"),
    UNREAD("Unread count"),
    LATEST_CHAPTER("Latest chapter"),
    CHAPTER_FETCHED("Chapter fetch date"),
    DATE_ADDED("Date added"),
    RANDOM("Random"),
}

/** What the library's tabs are (TachiyomiSY's grouping). */
enum class LibraryGroup(val label: String) {
    CATEGORY("Categories"),
    SOURCE("Source"),
    STATUS("Status"),
    AUTHOR("Author"),
    NONE("Ungrouped"),
}

/** How books are shown. */
enum class DisplayMode(val label: String) {
    COMPACT_GRID("Compact grid"),
    COMFORTABLE_GRID("Comfortable grid"),
    COVER_ONLY_GRID("Cover-only grid"),
    LIST("List"),
}

/**
 * One library tab: a category (with [categoryId]; null for the default one), a source, a
 * status, an author, or everything.
 */
internal data class LibraryTab(val id: String, val name: String, val books: List<LibraryBook>, val categoryId: Long? = null)

/** On the device: an EPUB, or a web novel with downloaded chapters. */
internal val LibraryBook.isDownloaded: Boolean get() = isLocal || downloadedCount > 0

/** Opened, or some chapter marked read. */
internal val LibraryBook.hasStarted: Boolean get() = started || readCount > 0

internal fun statusLabel(status: EntryStatus): String = when (status) {
    EntryStatus.ONGOING -> "Ongoing"
    EntryStatus.COMPLETED -> "Completed"
    EntryStatus.HIATUS -> "On hiatus"
    EntryStatus.CANCELLED -> "Cancelled"
    EntryStatus.UNKNOWN -> "Unknown"
}

/** Whether any of the library's filters is set. */
internal fun LibraryPrefs.filtering(downloadedOnly: Boolean): Boolean =
    downloadedOnly || listOf(filterDownloaded, filterUnread, filterStarted, filterBookmarked, filterCompleted).any { it != TriState.OFF }

/** The books the filters let through; Downloaded only (More) keeps just the downloaded ones. */
internal fun List<LibraryBook>.filteredBy(prefs: LibraryPrefs, downloadedOnly: Boolean): List<LibraryBook> {
    val downloaded = if (downloadedOnly) TriState.INCLUDE else prefs.filterDownloaded
    return filter { b ->
        downloaded.accepts(b.isDownloaded) &&
            prefs.filterUnread.accepts(b.unreadCount > 0) &&
            prefs.filterStarted.accepts(b.hasStarted) &&
            prefs.filterBookmarked.accepts(b.bookmarkCount > 0) &&
            prefs.filterCompleted.accepts(b.status == EntryStatus.COMPLETED)
    }
}

/** Books whose title, author or source contains [query]. */
internal fun List<LibraryBook>.matching(query: String): List<LibraryBook> {
    val q = query.trim()
    if (q.isEmpty()) return this
    return filter { b ->
        b.title.contains(q, ignoreCase = true) ||
            b.authors.any { it.contains(q, ignoreCase = true) } ||
            b.sourceName?.contains(q, ignoreCase = true) == true
    }
}

/**
 * The books in the chosen order; equal ones by title. "Last read" counts books never opened
 * from when they were added, so a new book comes first, as it always did. "Unread count"
 * keeps books with nothing unread last either way, as Mihon does.
 */
internal fun List<LibraryBook>.sortedFor(sort: LibrarySort, ascending: Boolean, seed: Long = 0L): List<LibraryBook> {
    val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
    val byTitle = Comparator<LibraryBook> { a, b -> collator.compare(a.title, b.title) }
    if (sort == LibrarySort.RANDOM) return sortedBy { it.key }.shuffled(Random(seed))
    val order: Comparator<LibraryBook> = when (sort) {
        LibrarySort.TITLE -> byTitle
        LibrarySort.TOTAL_CHAPTERS -> compareBy { it.chapterCount }
        LibrarySort.LAST_READ -> compareBy { it.lastReadAt ?: it.addedAt }
        LibrarySort.LAST_CHECKED -> compareBy { it.lastCheckedAt ?: it.addedAt }
        LibrarySort.UNREAD -> Comparator { a, b ->
            when {
                a.unreadCount == b.unreadCount -> 0
                a.unreadCount == 0 -> if (ascending) 1 else -1
                b.unreadCount == 0 -> if (ascending) -1 else 1
                else -> a.unreadCount.compareTo(b.unreadCount)
            }
        }
        LibrarySort.LATEST_CHAPTER -> compareBy { it.latestChapterAt ?: it.chaptersFetchedAt ?: it.addedAt }
        LibrarySort.CHAPTER_FETCHED -> compareBy { it.chaptersFetchedAt ?: it.addedAt }
        LibrarySort.DATE_ADDED -> compareBy { it.addedAt }
        LibrarySort.RANDOM -> error("handled above")
    }
    return sortedWith((if (ascending) order else order.reversed()).then(byTitle))
}

/**
 * The tabs for [group], with [books] (filtered and in order) in them. Which tabs there are
 * comes from [all], the whole library, so filtering or searching doesn't move the tabs.
 * Categories: one per category, and "Default" for books in none (when there are such books,
 * or no categories). Other groups: a tab for each source, status or author with books.
 */
internal fun buildTabs(
    books: List<LibraryBook>,
    categories: List<Category>,
    group: LibraryGroup,
    all: List<LibraryBook> = books,
): List<LibraryTab> {
    val categoryIds = categories.map { it.id }.toSet()
    val tabs: List<LibraryTab> = when (group) {
        LibraryGroup.CATEGORY -> buildList {
            if (categories.isEmpty() || all.any { b -> b.categoryIds.none { it in categoryIds } }) add(LibraryTab(DEFAULT, "Default", emptyList()))
            // Categories are shared by the novels, comics and anime libraries: a library shows
            // those holding some of its books (all of them while it is empty).
            categories.filter { c -> all.isEmpty() || all.any { c.id in it.categoryIds } }
                .forEach { c -> add(LibraryTab("category:${c.id}", c.name, emptyList(), c.id)) }
        }
        LibraryGroup.SOURCE -> all.distinctBy { it.sourceId }
            .map { b -> LibraryTab(sourceTab(b), if (b.sourceId == null) "Local" else b.sourceName ?: b.sourceId!!, emptyList()) }
            .sortedWith(compareBy<LibraryTab> { it.id != sourceTab(null) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        LibraryGroup.STATUS -> STATUS_ORDER.filter { s -> all.any { it.status == s } }
            .map { LibraryTab("status:${it.name}", statusLabel(it), emptyList()) }
        LibraryGroup.AUTHOR -> {
            // Names differing only in case are one author; the first spelling seen is shown.
            val names = LinkedHashMap<String, String>()
            for (b in all) for (a in authorsOf(b)) names.putIfAbsent(a.lowercase(), a)
            names.map { (key, name) -> LibraryTab("author:$key", name.ifEmpty { "Unknown author" }, emptyList()) }
                .sortedWith(compareBy<LibraryTab> { it.id == "author:" }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        LibraryGroup.NONE -> listOf(LibraryTab("all", "All", emptyList()))
    }
    val inTab = HashMap<String, MutableList<LibraryBook>>()
    for (b in books) {
        val ids = when (group) {
            LibraryGroup.CATEGORY -> b.categoryIds.filter { it in categoryIds }.map { "category:$it" }.ifEmpty { listOf(DEFAULT) }
            LibraryGroup.SOURCE -> listOf(sourceTab(b))
            LibraryGroup.STATUS -> listOf("status:${b.status.name}")
            LibraryGroup.AUTHOR -> authorsOf(b).map { "author:${it.lowercase()}" }
            LibraryGroup.NONE -> listOf("all")
        }
        for (id in ids) inTab.getOrPut(id) { mutableListOf() } += b
    }
    return tabs.map { it.copy(books = inTab[it.id].orEmpty()) }
}

private fun sourceTab(b: LibraryBook?) = "source:" + (b?.sourceId ?: LOCAL)

/** A book's authors; "" for a book without any (the "Unknown author" tab). */
private fun authorsOf(b: LibraryBook): List<String> = b.authors.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.ifEmpty { listOf("") }

private const val DEFAULT = "default"
private const val LOCAL = "local"

private val STATUS_ORDER = listOf(EntryStatus.ONGOING, EntryStatus.COMPLETED, EntryStatus.HIATUS, EntryStatus.CANCELLED, EntryStatus.UNKNOWN)
