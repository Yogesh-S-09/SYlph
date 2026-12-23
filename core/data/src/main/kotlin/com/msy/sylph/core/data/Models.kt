package com.msy.sylph.core.data

import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Shelf

data class LibraryBook(
    val key: String,
    val title: String,
    val authors: List<String>,
    /** Cover to show: the user's custom cover if set, else the book's own. */
    val coverPath: String?,
    /** The cover that came with the book. */
    val originalCoverPath: String? = coverPath,
    val hasCustomCover: Boolean = false,
    val description: String?,
    val chapterCount: Int,
    val addedAt: Long,
    val lastReadAt: Long?,
    /** Chapter to resume, null if never opened. */
    val progressChapter: Int?,
    val progressFraction: Float?,
    /** Chapters marked read. */
    val readCount: Int = 0,
    /** Categories the book is in; empty = the default category. */
    val categoryIds: Set<Long> = emptySet(),
    /** First chapter not marked read; "Continue" opens it (the last chapter if all are read). */
    val nextUnread: Int = 0,
    /** The online source the novel comes from (a plugin id); null for an EPUB file. */
    val sourceId: String? = null,
    /** That source's name (its id when it isn't installed); null for an EPUB file. */
    val sourceName: String? = null,
    /** That source's logo, when it is installed and has one. */
    val sourceIcon: String? = null,
    val status: EntryStatus = EntryStatus.UNKNOWN,
    /** Language code, e.g. "en", when known. */
    val language: String? = null,
    val bookmarkCount: Int = 0,
    /** Chapters on the device: every chapter of an EPUB, the downloaded ones of an online novel. */
    val downloadedCount: Int = 0,
    /** Online novels: when the source was last asked for new chapters. */
    val lastCheckedAt: Long? = null,
    /** When chapters last came in: the book added, or new chapters found. */
    val chaptersFetchedAt: Long? = null,
    /** Release date of the newest chapter, when the source dates its chapters. */
    val latestChapterAt: Long? = null,
    /** What the book is: which library shows it and what opens it. */
    val kind: MediaKind = MediaKind.NOVEL,
    /** In the library; false for a series opened from Browse and read without adding it. */
    val inLibrary: Boolean = true,
) {
    val shelf: Shelf get() = Shelf.of(kind)

    /** An EPUB file (not a novel from an online source). */
    val isLocal: Boolean get() = sourceId == null

    /** Chapter "Continue" opens: the first unread one, or the last chapter when all are read. */
    val continueChapter: Int get() = nextUnread.coerceIn(0, (chapterCount - 1).coerceAtLeast(0))

    val started: Boolean get() = progressChapter != null

    val unreadCount: Int get() = (chapterCount - readCount).coerceAtLeast(0)

    /** Rough position in the whole book, 0..1 (chapters weighted equally). */
    val bookFraction: Float
        get() = if (chapterCount == 0 || progressChapter == null) {
            0f
        } else {
            ((progressChapter + (progressFraction ?: 0f)) / chapterCount).coerceIn(0f, 1f)
        }
}

data class BookProgress(
    val chapterIndex: Int,
    val blockIndex: Int,
    val charOffset: Int,
    val chapterFraction: Float,
)

/** Reading state of one chapter. */
data class ChapterProgress(
    val chapterIndex: Int,
    /** Where the chapter was left; opening the chapter resumes here. */
    val blockIndex: Int,
    val charOffset: Int,
    /** Furthest point reached, 0..1. */
    val furthest: Float,
    val read: Boolean,
)

enum class VisitMode { READ, LISTEN, WATCH }

data class HistoryItem(
    val bookKey: String,
    val bookTitle: String,
    val coverPath: String?,
    val chapterIndex: Int,
    val chapterTitle: String,
    val chapterCount: Int,
    val mode: VisitMode,
    val visitedAt: Long,
    val kind: MediaKind = MediaKind.NOVEL,
)

/** A chapter a check for new chapters found (the Updates tab). */
data class UpdateItem(
    val bookKey: String,
    val bookTitle: String,
    val coverPath: String?,
    val chapterIndex: Int,
    val chapterTitle: String,
    val foundAt: Long,
    val read: Boolean,
    val kind: MediaKind = MediaKind.NOVEL,
)

/** A loaded chapter: its place in the book plus its text blocks. */
data class Chapter(
    val index: Int,
    val installment: Installment,
    val content: InstallmentContent.Text,
)

data class ImportSummary(val imported: Int, val failures: List<String>)

/** A saved place in a chapter. */
data class Bookmark(
    val id: Long,
    val chapterIndex: Int,
    val blockIndex: Int,
    val charOffset: Int,
    val snippet: String,
    val note: String,
    val createdAt: Long,
)

/** A library category; books in none of them are in the default category. */
data class Category(val id: Long, val name: String, val sort: Int)

data class BookTimeSpent(val bookKey: String, val title: String, val coverPath: String?, val millis: Long)

data class LibraryStats(
    val books: Int = 0,
    val started: Int = 0,
    val completed: Int = 0,
    val totalChapters: Int = 0,
    val chaptersRead: Int = 0,
    val chaptersVisitedReading: Int = 0,
    val chaptersVisitedListening: Int = 0,
    val readingMillis: Long = 0,
    val listeningMillis: Long = 0,
    val categories: Int = 0,
    val topBooks: List<BookTimeSpent> = emptyList(),
)

/** A place where a search in a book found its text. */
data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndex: Int,
    val charOffset: Int,
    /** Text around the match; the match is [matchStart] until [matchEnd] in it. */
    val snippet: String,
    val matchStart: Int,
    val matchEnd: Int,
)

/** A search under way: [hits] so far, after [searched] of [total] chapters. */
data class SearchProgress(
    val hits: List<SearchHit>,
    val searched: Int,
    val total: Int,
    val done: Boolean,
    /** Stopped at the most results. */
    val limited: Boolean,
)
