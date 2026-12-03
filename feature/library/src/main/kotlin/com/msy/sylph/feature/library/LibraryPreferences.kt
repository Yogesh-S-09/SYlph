package com.msy.sylph.feature.library

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Display options of the library and book details pages. */
data class LibraryPrefs(
    /** Unread chapter count on each cover. */
    val showUnreadBadge: Boolean = true,
    /** "Continue" button on each started book's cover. */
    val showContinueButton: Boolean = true,
    /** The "Continue reading" card above the grid. */
    val showContinueCard: Boolean = true,
    /** Chapter numbers (S. no) in the chapter list. */
    val showChapterNumbers: Boolean = false,
    /** The book cover as a fading backdrop behind the book details header. */
    val coverBackdrop: Boolean = true,
    /** Chapter list filters, like Tachiyomi's tri-state boxes. */
    val chapterFilterUnread: TriState = TriState.OFF,
    val chapterFilterBookmarked: TriState = TriState.OFF,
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
            .putBoolean("showUnreadBadge", next.showUnreadBadge)
            .putBoolean("showContinueButton", next.showContinueButton)
            .putBoolean("showContinueCard", next.showContinueCard)
            .putBoolean("showChapterNumbers", next.showChapterNumbers)
            .putBoolean("coverBackdrop", next.coverBackdrop)
            .putString("chapterFilterUnread", next.chapterFilterUnread.name)
            .putString("chapterFilterBookmarked", next.chapterFilterBookmarked.name)
            .putBoolean("chapterSortDescending", next.chapterSortDescending)
            .apply()
    }

    private fun read(): LibraryPrefs {
        val d = LibraryPrefs()
        return LibraryPrefs(
            showUnreadBadge = prefs.getBoolean("showUnreadBadge", d.showUnreadBadge),
            showContinueButton = prefs.getBoolean("showContinueButton", d.showContinueButton),
            showContinueCard = prefs.getBoolean("showContinueCard", d.showContinueCard),
            showChapterNumbers = prefs.getBoolean("showChapterNumbers", d.showChapterNumbers),
            coverBackdrop = prefs.getBoolean("coverBackdrop", d.coverBackdrop),
            chapterFilterUnread = tri("chapterFilterUnread"),
            chapterFilterBookmarked = tri("chapterFilterBookmarked"),
            chapterSortDescending = prefs.getBoolean("chapterSortDescending", d.chapterSortDescending),
        )
    }

    private fun tri(key: String): TriState =
        prefs.getString(key, null)?.let { name -> TriState.entries.firstOrNull { it.name == name } } ?: TriState.OFF
}
