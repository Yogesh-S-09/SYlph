package com.msy.sylph.feature.library

import android.content.Context
import android.content.SharedPreferences
import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Display options of the library and book details pages. */
data class LibraryPrefs(
    /** Which library is shown: novels, comics or anime (the Library tab's switcher). */
    val shelf: Shelf = Shelf.NOVELS,
    /** Libraries in use; the others leave the Library switcher (at least one stays). */
    val shelves: Set<Shelf> = Shelf.entries.toSet(),
    /** What swiping a chapter to the right (start to end) does, as TachiyomiSY's chapter swipe. */
    val swipeRight: ChapterSwipeAction = ChapterSwipeAction.BOOKMARK,
    /** What swiping a chapter to the left (end to start) does. */
    val swipeLeft: ChapterSwipeAction = ChapterSwipeAction.READ,
    /** The tab Sylph opens on, and Back returns to before leaving (Library, Updates, History, Browse, More). */
    val startTab: String = "LIBRARY",
    /** When the Updates tab was last opened: newer unread updates make its badge. */
    val updatesSeenAt: Long = 0L,
    /** Unread chapter count on each cover. */
    val showUnreadBadge: Boolean = true,
    /** Downloaded chapter count on web novels' covers. */
    val showDownloadBadge: Boolean = true,
    /** "Local" on EPUBs' covers. */
    val showLocalBadge: Boolean = false,
    /** The book's language on its cover. */
    val showLanguageBadge: Boolean = true,
    /** The logo of the source (extension) the book comes from, on its cover. */
    val showSourceBadge: Boolean = false,
    /** "Continue" button on each started book's cover. */
    val showContinueButton: Boolean = true,
    /** The "Continue reading" card above the grid. */
    val showContinueCard: Boolean = true,
    /** Library: filters, like TachiyomiSY's tri-state boxes. */
    val filterDownloaded: TriState = TriState.OFF,
    val filterUnread: TriState = TriState.OFF,
    val filterStarted: TriState = TriState.OFF,
    val filterBookmarked: TriState = TriState.OFF,
    val filterCompleted: TriState = TriState.OFF,
    /** Library order; "Last read", newest first, is how it always was. */
    val sort: LibrarySort = LibrarySort.LAST_READ,
    val sortAscending: Boolean = false,
    /** Seed of the "Random" order; choosing Random again shuffles anew. */
    val randomSeed: Long = 0L,
    val displayMode: DisplayMode = DisplayMode.COMPACT_GRID,
    /** Books per row in grids, by orientation; 0 = as many as fit. */
    val columnsPortrait: Int = 0,
    val columnsLandscape: Int = 0,
    val showCategoryTabs: Boolean = true,
    /** The number of books in each tab's name. */
    val showTabCounts: Boolean = true,
    val group: LibraryGroup = LibraryGroup.CATEGORY,
    /** Chapter numbers (S. no) in the chapter list. */
    val showChapterNumbers: Boolean = false,
    /** The book cover as a fading backdrop behind the book details header. */
    val coverBackdrop: Boolean = true,
    /** Chapter list filters, like Tachiyomi's tri-state boxes. */
    val chapterFilterUnread: TriState = TriState.OFF,
    val chapterFilterBookmarked: TriState = TriState.OFF,
    /** Web novels' chapters on the device. */
    val chapterFilterDownloaded: TriState = TriState.OFF,
    /** Chapter list order: book order, or reversed. */
    val chapterSortDescending: Boolean = false,
    /** What the chapter list is ordered by: the source's (book's) order, chapter number or upload date. */
    val chapterOrder: ChapterOrder = ChapterOrder.SOURCE,
    /** How many levels of foldable groups the chapter list has (seasons, parts, runs of 100); 0 = a flat list. */
    val chapterGroupDepth: Int = GROUPS_ALL,
)

/** Tachiyomi-style filter box: off → only matching → only not matching → off. */
enum class TriState {
    OFF, INCLUDE, EXCLUDE;

    fun next(): TriState = entries[(ordinal + 1) % entries.size]

    /** Whether an item with [value] passes this filter. */
    fun accepts(value: Boolean): Boolean = when (this) {
        OFF -> true
        INCLUDE -> value
        EXCLUDE -> !value
    }
}

/** [LibraryPrefs] persisted in SharedPreferences. */
class LibraryPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(read())
    val values: StateFlow<LibraryPrefs> = _prefs.asStateFlow()

    private val _scanlators = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** A series' hidden scanlators (TachiyomiSY's scanlator filter), as it changes. */
    fun excludedScanlators(key: String): kotlinx.coroutines.flow.Flow<Set<String>> {
        if (key !in _scanlators.value) {
            _scanlators.value += key to prefs.getStringSet("scanlators:$key", null).orEmpty()
        }
        return _scanlators.map { it[key].orEmpty() }
    }

    fun setExcludedScanlators(key: String, excluded: Set<String>) {
        _scanlators.value += key to excluded
        prefs.edit().apply { if (excluded.isEmpty()) remove("scanlators:$key") else putStringSet("scanlators:$key", excluded) }.apply()
    }

    fun update(transform: (LibraryPrefs) -> LibraryPrefs) {
        val next = transform(_prefs.value)
        _prefs.value = next
        prefs.edit()
            .putString("shelf", next.shelf.name)
            .putStringSet("shelves", next.shelves.map { it.name }.toSet())
            .putLong("updatesSeenAt", next.updatesSeenAt)
            .putString("startTab", next.startTab)
            .putString("swipeRight", next.swipeRight.name)
            .putString("swipeLeft", next.swipeLeft.name)
            .putBoolean("showUnreadBadge", next.showUnreadBadge)
            .putBoolean("showSourceBadge", next.showSourceBadge)
            .putBoolean("showDownloadBadge", next.showDownloadBadge)
            .putBoolean("showLocalBadge", next.showLocalBadge)
            .putBoolean("showLanguageBadge", next.showLanguageBadge)
            .putBoolean("showContinueButton", next.showContinueButton)
            .putBoolean("showContinueCard", next.showContinueCard)
            .putString("filterDownloaded", next.filterDownloaded.name)
            .putString("filterUnread", next.filterUnread.name)
            .putString("filterStarted", next.filterStarted.name)
            .putString("filterBookmarked", next.filterBookmarked.name)
            .putString("filterCompleted", next.filterCompleted.name)
            .putString("sort", next.sort.name)
            .putBoolean("sortAscending", next.sortAscending)
            .putLong("randomSeed", next.randomSeed)
            .putString("displayMode", next.displayMode.name)
            .putInt("columnsPortrait", next.columnsPortrait)
            .putInt("columnsLandscape", next.columnsLandscape)
            .putBoolean("showCategoryTabs", next.showCategoryTabs)
            .putBoolean("showTabCounts", next.showTabCounts)
            .putString("group", next.group.name)
            .putBoolean("showChapterNumbers", next.showChapterNumbers)
            .putInt("chapterGroupDepth", next.chapterGroupDepth)
            .putBoolean("coverBackdrop", next.coverBackdrop)
            .putString("chapterFilterUnread", next.chapterFilterUnread.name)
            .putString("chapterFilterBookmarked", next.chapterFilterBookmarked.name)
            .putString("chapterFilterDownloaded", next.chapterFilterDownloaded.name)
            .putBoolean("chapterSortDescending", next.chapterSortDescending)
            .putString("chapterOrder", next.chapterOrder.name)
            .apply()
    }

    private fun read(): LibraryPrefs {
        val d = LibraryPrefs()
        return LibraryPrefs(
            shelf = prefs.enum("shelf", d.shelf),
            shelves = prefs.getStringSet("shelves", null)?.mapNotNull { n -> Shelf.entries.firstOrNull { it.name == n } }?.toSet()
                ?.ifEmpty { null } ?: d.shelves,
            updatesSeenAt = prefs.getLong("updatesSeenAt", d.updatesSeenAt),
            startTab = prefs.getString("startTab", null) ?: d.startTab,
            swipeRight = prefs.enum("swipeRight", d.swipeRight),
            swipeLeft = prefs.enum("swipeLeft", d.swipeLeft),
            showUnreadBadge = prefs.getBoolean("showUnreadBadge", d.showUnreadBadge),
            showSourceBadge = prefs.getBoolean("showSourceBadge", d.showSourceBadge),
            showDownloadBadge = prefs.getBoolean("showDownloadBadge", d.showDownloadBadge),
            showLocalBadge = prefs.getBoolean("showLocalBadge", d.showLocalBadge),
            showLanguageBadge = prefs.getBoolean("showLanguageBadge", d.showLanguageBadge),
            showContinueButton = prefs.getBoolean("showContinueButton", d.showContinueButton),
            showContinueCard = prefs.getBoolean("showContinueCard", d.showContinueCard),
            filterDownloaded = prefs.enum("filterDownloaded", d.filterDownloaded),
            filterUnread = prefs.enum("filterUnread", d.filterUnread),
            filterStarted = prefs.enum("filterStarted", d.filterStarted),
            filterBookmarked = prefs.enum("filterBookmarked", d.filterBookmarked),
            filterCompleted = prefs.enum("filterCompleted", d.filterCompleted),
            sort = prefs.enum("sort", d.sort),
            sortAscending = prefs.getBoolean("sortAscending", d.sortAscending),
            randomSeed = prefs.getLong("randomSeed", d.randomSeed),
            displayMode = prefs.enum("displayMode", d.displayMode),
            columnsPortrait = prefs.getInt("columnsPortrait", d.columnsPortrait),
            columnsLandscape = prefs.getInt("columnsLandscape", d.columnsLandscape),
            showCategoryTabs = prefs.getBoolean("showCategoryTabs", d.showCategoryTabs),
            showTabCounts = prefs.getBoolean("showTabCounts", d.showTabCounts),
            group = prefs.enum("group", d.group),
            showChapterNumbers = prefs.getBoolean("showChapterNumbers", d.showChapterNumbers),
            chapterGroupDepth = prefs.getInt("chapterGroupDepth", d.chapterGroupDepth).coerceIn(GROUPS_OFF, GROUPS_ALL),
            coverBackdrop = prefs.getBoolean("coverBackdrop", d.coverBackdrop),
            chapterFilterUnread = prefs.enum("chapterFilterUnread", d.chapterFilterUnread),
            chapterFilterBookmarked = prefs.enum("chapterFilterBookmarked", d.chapterFilterBookmarked),
            chapterFilterDownloaded = prefs.enum("chapterFilterDownloaded", d.chapterFilterDownloaded),
            chapterSortDescending = prefs.getBoolean("chapterSortDescending", d.chapterSortDescending),
            chapterOrder = prefs.getString("chapterOrder", null)?.let { n -> ChapterOrder.entries.firstOrNull { it.name == n } } ?: d.chapterOrder,
        )
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}

/** What a chapter swipe does (chapter lists and Updates), as in TachiyomiSY. */
enum class ChapterSwipeAction(val label: String) {
    DISABLED("Nothing"),
    READ("Mark read / unread"),
    BOOKMARK("Bookmark / remove bookmark"),
    DOWNLOAD("Download"),
}

/** What a book's chapter (episode) list is ordered by, as in Mihon's Sort tab. */
enum class ChapterOrder(val label: String) {
    SOURCE("Source order"),
    NUMBER("By number"),
    DATE("By upload date"),
    ;

    /** Which way it runs, in words: tapping the chosen order turns it around. */
    fun direction(descending: Boolean): String = when (this) {
        SOURCE -> if (descending) "↓ last to first" else "↑ first to last"
        NUMBER -> if (descending) "↓ highest first" else "↑ lowest first"
        DATE -> if (descending) "↓ newest first" else "↑ oldest first"
    }
}
