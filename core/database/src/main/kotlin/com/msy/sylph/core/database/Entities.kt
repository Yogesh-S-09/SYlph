package com.msy.sylph.core.database

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** A book in the library. [key] is the stored file's absolute path (= `Entry.key`). */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val key: String,
    val title: String,
    /** Authors joined with ", ". */
    val authors: String,
    val coverPath: String?,
    val description: String?,
    val language: String?,
    val chapterCount: Int,
    val addedAt: Long,
    val lastReadAt: Long?,
    /** Cover picked by the user; shown instead of [coverPath] when set. */
    val customCoverPath: String? = null,
    /**
     * Publication status (an `EntryStatus` name): from the source for online novels, as the
     * user set it for EPUBs; null when unknown.
     */
    val status: String? = null,
    /** Online novels: when the source was last asked for new chapters. */
    val lastCheckedAt: Long? = null,
    /** When chapters last came in: the book added, or new chapters found at its source. */
    val chaptersFetchedAt: Long? = null,
    /** Release date of the newest chapter, when the source dates its chapters. */
    val latestChapterAt: Long? = null,
    /** A `MediaKind` name: which library shows the book and what opens it. */
    @ColumnInfo(defaultValue = "NOVEL") val kind: String = "NOVEL",
    /**
     * In the library (Mihon's "favorite"). A series opened from Browse is kept with this false,
     * so it can be read (progress, history) without being added.
     */
    @ColumnInfo(defaultValue = "1") val inLibrary: Boolean = true,
)

/** Where to resume a book: chapter, paragraph and character within it. */
@Entity(
    tableName = "progress",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["key"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ProgressEntity(
    @PrimaryKey val bookKey: String,
    val chapterIndex: Int,
    val blockIndex: Int,
    val charOffset: Int,
    /** 0..1 position within the chapter, for display only. */
    val chapterFraction: Float,
    val updatedAt: Long,
)

/** One row per (book, chapter) visited; [visitedAt] is refreshed on every visit. */
@Entity(
    tableName = "history",
    primaryKeys = ["bookKey", "chapterIndex"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["key"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookKey"), Index("visitedAt")],
)
data class HistoryEntity(
    val bookKey: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    /** "READ" or "LISTEN". */
    val mode: String,
    val visitedAt: Long,
)

/**
 * Per-chapter reading state: where the chapter was left (to resume it), how far into it
 * the reader ever got, and whether it is finished.
 */
@Entity(
    tableName = "chapter_progress",
    primaryKeys = ["bookKey", "chapterIndex"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["key"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookKey")],
)
data class ChapterProgressEntity(
    val bookKey: String,
    val chapterIndex: Int,
    val blockIndex: Int,
    val charOffset: Int,
    /** Furthest point reached, 0..1. */
    val furthest: Float,
    val read: Boolean,
    val updatedAt: Long,
)

data class BookWithProgress(
    @Embedded val book: BookEntity,
    val progressChapter: Int?,
    val progressFraction: Float?,
    /** Chapters marked read (finished). */
    val readCount: Int = 0,
    /** First chapter not marked read (where "Continue" goes). */
    val nextUnread: Int = 0,
    val bookmarkCount: Int = 0,
)

/** A saved place in a chapter, with the text there and an optional note. */
@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(entity = BookEntity::class, parentColumns = ["key"], childColumns = ["bookKey"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("bookKey")],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookKey: String,
    val chapterIndex: Int,
    val blockIndex: Int,
    val charOffset: Int,
    /** The text at the bookmark, for the list. */
    val snippet: String,
    val note: String,
    val createdAt: Long,
)

/** A user-made library category (like Mihon's). [sort] orders the tabs. */
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sort: Int,
)

/** Book ↔ category membership; a book without rows is in the default category. */
@Entity(
    tableName = "book_categories",
    primaryKeys = ["bookKey", "categoryId"],
    foreignKeys = [
        ForeignKey(entity = BookEntity::class, parentColumns = ["key"], childColumns = ["bookKey"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("categoryId")],
)
data class BookCategoryEntity(
    val bookKey: String,
    val categoryId: Long,
)

/** Total time spent with a book, per mode ("READ" / "LISTEN"), for statistics. */
@Entity(
    tableName = "time_spent",
    primaryKeys = ["bookKey", "mode"],
    foreignKeys = [
        ForeignKey(entity = BookEntity::class, parentColumns = ["key"], childColumns = ["bookKey"], onDelete = ForeignKey.CASCADE),
    ],
)
data class TimeSpentEntity(
    val bookKey: String,
    val mode: String,
    val millis: Long,
)

data class BookTime(
    val bookKey: String,
    val title: String,
    val coverPath: String?,
    val millis: Long,
)

data class HistoryWithBook(
    @Embedded val history: HistoryEntity,
    val bookTitle: String,
    val coverPath: String?,
    val chapterCount: Int,
    val kind: String = "NOVEL",
)

/** A chapter a check for new chapters found (the Updates tab). */
@Entity(
    tableName = "updates",
    primaryKeys = ["bookKey", "chapterIndex"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["key"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookKey"), Index("foundAt")],
)
data class UpdateEntity(
    val bookKey: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val foundAt: Long,
)

data class UpdateWithBook(
    @Embedded val update: UpdateEntity,
    val bookTitle: String,
    val coverPath: String?,
    val kind: String,
    /** The chapter was marked read (or finished). */
    val read: Boolean,
)
