package com.msy.sylph.core.data

import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent

data class LibraryBook(
    val key: String,
    val title: String,
    val authors: List<String>,
    val coverPath: String?,
    val description: String?,
    val chapterCount: Int,
    val addedAt: Long,
    val lastReadAt: Long?,
    /** Chapter to resume, null if never opened. */
    val progressChapter: Int?,
    val progressFraction: Float?,
) {
    val started: Boolean get() = progressChapter != null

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

enum class VisitMode { READ, LISTEN }

data class HistoryItem(
    val bookKey: String,
    val bookTitle: String,
    val coverPath: String?,
    val chapterIndex: Int,
    val chapterTitle: String,
    val chapterCount: Int,
    val mode: VisitMode,
    val visitedAt: Long,
)

/** A loaded chapter: its place in the book plus its text blocks. */
data class Chapter(
    val index: Int,
    val installment: Installment,
    val content: InstallmentContent.Text,
)

data class ImportSummary(val imported: Int, val failures: List<String>)
