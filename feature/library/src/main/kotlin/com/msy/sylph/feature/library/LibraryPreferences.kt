package com.msy.sylph.feature.library

import android.content.Context
import android.content.SharedPreferences
import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Display options of the library and book details pages. */
data class LibraryPrefs(
    /** Which library is shown: novels, comics or anime (the Library tab's switcher). */
    val shelf: Shelf = Shelf.NOVELS,
    /** Unread chapter count on each cover. */
    val showUnreadBadge: Boolean = true,
    /** Downloaded chapter count on web novels' covers. */
    val showDownloadBadge: Boolean = false,
    /** "Local" on EPUBs' covers. */
    val showLocalBadge: Boolean = false,
    /** The book's language on its cover. */
    val showLanguageBadge: Boolean = false,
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
    val displayMode: DisplayMode = DisplayMode.COMFORTABLE_GRID,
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

    fun update(transform: (LibraryPrefs) -> LibraryPrefs) {
        val next = transform(_prefs.value)
        _prefs.value = next
        prefs.edit()
            .putString("shelf", next.shelf.name)
            .putBoolean("showUnreadBadge", next.showUnreadBadge)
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
            .putBoolean("coverBackdrop", next.coverBackdrop)
            .putString("chapterFilterUnread", next.chapterFilterUnread.name)
            .putString("chapterFilterBookmarked", next.chapterFilterBookmarked.name)
            .putString("chapterFilterDownloaded", next.chapterFilterDownloaded.name)
            .putBoolean("chapterSortDescending", next.chapterSortDescending)
            .apply()
    }

    private fun read(): LibraryPrefs {
        val d = LibraryPrefs()
        return LibraryPrefs(
            shelf = prefs.enum("shelf", d.shelf),
            showUnreadBadge = prefs.getBoolean("showUnreadBadge", d.showUnreadBadge),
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
            coverBackdrop = prefs.getBoolean("coverBackdrop", d.coverBackdrop),
            chapterFilterUnread = prefs.enum("chapterFilterUnread", d.chapterFilterUnread),
            chapterFilterBookmarked = prefs.enum("chapterFilterBookmarked", d.chapterFilterBookmarked),
            chapterFilterDownloaded = prefs.enum("chapterFilterDownloaded", d.chapterFilterDownloaded),
            chapterSortDescending = prefs.getBoolean("chapterSortDescending", d.chapterSortDescending),
        )
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}
