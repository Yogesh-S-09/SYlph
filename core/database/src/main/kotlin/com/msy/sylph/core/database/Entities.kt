package com.msy.sylph.core.database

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
)

data class HistoryWithBook(
    @Embedded val history: HistoryEntity,
    val bookTitle: String,
    val coverPath: String?,
    val chapterCount: Int,
)
