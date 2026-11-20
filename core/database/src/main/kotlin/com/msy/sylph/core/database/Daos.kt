package com.msy.sylph.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query(
        """
        SELECT b.*, p.chapterIndex AS progressChapter, p.chapterFraction AS progressFraction
        FROM books b LEFT JOIN progress p ON p.bookKey = b.`key`
        ORDER BY COALESCE(b.lastReadAt, b.addedAt) DESC
        """,
    )
    fun observeLibrary(): Flow<List<BookWithProgress>>

    @Query(
        """
        SELECT b.*, p.chapterIndex AS progressChapter, p.chapterFraction AS progressFraction
        FROM books b LEFT JOIN progress p ON p.bookKey = b.`key`
        WHERE b.`key` = :key
        """,
    )
    fun observeBook(key: String): Flow<BookWithProgress?>

    @Query("SELECT * FROM books WHERE `key` = :key")
    suspend fun get(key: String): BookEntity?

    @Query("SELECT `key` FROM books")
    suspend fun keys(): List<String>

    @Query("SELECT * FROM books WHERE lastReadAt IS NOT NULL ORDER BY lastReadAt DESC LIMIT 1")
    suspend fun lastRead(): BookEntity?

    @Upsert
    suspend fun upsert(book: BookEntity)

    @Query("UPDATE books SET lastReadAt = :at WHERE `key` = :key")
    suspend fun touch(key: String, at: Long)

    @Query("DELETE FROM books WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM progress WHERE bookKey = :bookKey")
    suspend fun get(bookKey: String): ProgressEntity?

    @Query("SELECT * FROM progress WHERE bookKey = :bookKey")
    fun observe(bookKey: String): Flow<ProgressEntity?>

    @Upsert
    suspend fun upsert(progress: ProgressEntity)
}

@Dao
interface HistoryDao {
    @Query(
        """
        SELECT h.*, b.title AS bookTitle, b.coverPath AS coverPath, b.chapterCount AS chapterCount
        FROM history h JOIN books b ON b.`key` = h.bookKey
        ORDER BY h.visitedAt DESC LIMIT :limit
        """,
    )
    fun observeRecent(limit: Int = 300): Flow<List<HistoryWithBook>>

    @Query("SELECT chapterIndex FROM history WHERE bookKey = :bookKey")
    fun observeVisitedChapters(bookKey: String): Flow<List<Int>>

    @Upsert
    suspend fun upsert(entry: HistoryEntity)

    @Query("DELETE FROM history WHERE bookKey = :bookKey AND chapterIndex = :chapterIndex")
    suspend fun delete(bookKey: String, chapterIndex: Int)

    @Query("DELETE FROM history")
    suspend fun clear()
}

@Dao
interface ChapterProgressDao {
    @Query("SELECT * FROM chapter_progress WHERE bookKey = :bookKey")
    fun observe(bookKey: String): Flow<List<ChapterProgressEntity>>

    @Query("SELECT * FROM chapter_progress WHERE bookKey = :bookKey AND chapterIndex = :chapterIndex")
    suspend fun get(bookKey: String, chapterIndex: Int): ChapterProgressEntity?

    @Upsert
    suspend fun upsert(progress: ChapterProgressEntity)
}
