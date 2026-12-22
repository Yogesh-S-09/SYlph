package com.msy.sylph.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query(
        """
        SELECT b.*, p.chapterIndex AS progressChapter, p.chapterFraction AS progressFraction,
            (SELECT COUNT(*) FROM chapter_progress c WHERE c.bookKey = b.`key` AND c.read = 1) AS readCount,
            (SELECT COUNT(*) FROM bookmarks bm WHERE bm.bookKey = b.`key`) AS bookmarkCount,
            CASE WHEN EXISTS (SELECT 1 FROM chapter_progress z WHERE z.bookKey = b.`key` AND z.read = 1 AND z.chapterIndex = 0)
                THEN (SELECT MIN(c.chapterIndex + 1) FROM chapter_progress c WHERE c.bookKey = b.`key` AND c.read = 1
                    AND NOT EXISTS (SELECT 1 FROM chapter_progress d WHERE d.bookKey = b.`key` AND d.read = 1 AND d.chapterIndex = c.chapterIndex + 1))
                ELSE 0 END AS nextUnread
        FROM books b LEFT JOIN progress p ON p.bookKey = b.`key`
        WHERE b.inLibrary = 1
        ORDER BY COALESCE(b.lastReadAt, b.addedAt) DESC
        """,
    )
    fun observeLibrary(): Flow<List<BookWithProgress>>

    @Query(
        """
        SELECT b.*, p.chapterIndex AS progressChapter, p.chapterFraction AS progressFraction,
            (SELECT COUNT(*) FROM chapter_progress c WHERE c.bookKey = b.`key` AND c.read = 1) AS readCount,
            (SELECT COUNT(*) FROM bookmarks bm WHERE bm.bookKey = b.`key`) AS bookmarkCount,
            CASE WHEN EXISTS (SELECT 1 FROM chapter_progress z WHERE z.bookKey = b.`key` AND z.read = 1 AND z.chapterIndex = 0)
                THEN (SELECT MIN(c.chapterIndex + 1) FROM chapter_progress c WHERE c.bookKey = b.`key` AND c.read = 1
                    AND NOT EXISTS (SELECT 1 FROM chapter_progress d WHERE d.bookKey = b.`key` AND d.read = 1 AND d.chapterIndex = c.chapterIndex + 1))
                ELSE 0 END AS nextUnread
        FROM books b LEFT JOIN progress p ON p.bookKey = b.`key`
        WHERE b.`key` = :key
        """,
    )
    fun observeBook(key: String): Flow<BookWithProgress?>

    @Query("SELECT * FROM books WHERE `key` = :key")
    suspend fun get(key: String): BookEntity?

    @Query("SELECT `key` FROM books")
    suspend fun keys(): List<String>

    @Query("SELECT * FROM books WHERE lastReadAt IS NOT NULL AND inLibrary = 1 ORDER BY lastReadAt DESC LIMIT 1")
    suspend fun lastRead(): BookEntity?

    @Upsert
    suspend fun upsert(book: BookEntity)

    @Query("UPDATE books SET lastReadAt = :at WHERE `key` = :key")
    suspend fun touch(key: String, at: Long)

    @Query("DELETE FROM books WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("UPDATE books SET title = :title, authors = :authors, description = :description WHERE `key` = :key")
    suspend fun updateInfo(key: String, title: String, authors: String, description: String?)

    @Query("UPDATE books SET customCoverPath = :path WHERE `key` = :key")
    suspend fun setCustomCover(key: String, path: String?)

    @Query("UPDATE books SET kind = :kind WHERE `key` IN (:keys)")
    suspend fun setKind(keys: List<String>, kind: String)

    @Query("UPDATE books SET status = :status WHERE `key` = :key")
    suspend fun setStatus(key: String, status: String?)

    @Query("UPDATE books SET addedAt = :addedAt, lastReadAt = :lastReadAt WHERE `key` = :key")
    suspend fun setDates(key: String, addedAt: Long, lastReadAt: Long?)

    @Query("SELECT COUNT(*) FROM books WHERE inLibrary = 1")
    fun observeCount(): Flow<Int>

    @Query("UPDATE books SET inLibrary = :inLibrary, addedAt = CASE WHEN :inLibrary THEN :now ELSE addedAt END WHERE `key` = :key")
    suspend fun setInLibrary(key: String, inLibrary: Boolean, now: Long)

    /** Series opened from Browse but never added or read, older than [before]: forgotten. */
    @Query(
        """
        SELECT `key` FROM books b WHERE b.inLibrary = 0 AND b.addedAt < :before
            AND NOT EXISTS (SELECT 1 FROM history h WHERE h.bookKey = b.`key`)
        """,
    )
    suspend fun staleBrowsed(before: Long): List<String>

    /** Books whose every chapter is marked read. */
    @Query(
        """
        SELECT COUNT(*) FROM books b WHERE b.chapterCount > 0 AND b.chapterCount <=
            (SELECT COUNT(*) FROM chapter_progress c WHERE c.bookKey = b.`key` AND c.read = 1)
        """,
    )
    fun observeCompletedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM progress")
    fun observeStartedCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(chapterCount), 0) FROM books")
    fun observeTotalChapters(): Flow<Int>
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
        SELECT h.*, b.title AS bookTitle, COALESCE(b.customCoverPath, b.coverPath) AS coverPath, b.chapterCount AS chapterCount, b.kind AS kind
        FROM history h JOIN books b ON b.`key` = h.bookKey
        ORDER BY h.visitedAt DESC LIMIT :limit
        """,
    )
    fun observeRecent(limit: Int = 300): Flow<List<HistoryWithBook>>

    /** The latest visit of each book, newest first (History shows one row per book). */
    @Query(
        """
        SELECT h.*, b.title AS bookTitle, COALESCE(b.customCoverPath, b.coverPath) AS coverPath, b.chapterCount AS chapterCount, b.kind AS kind
        FROM history h JOIN books b ON b.`key` = h.bookKey
        WHERE h.visitedAt = (SELECT MAX(h2.visitedAt) FROM history h2 WHERE h2.bookKey = h.bookKey)
        ORDER BY h.visitedAt DESC
        """,
    )
    fun observeLatestPerBook(): Flow<List<HistoryWithBook>>

    @Query("DELETE FROM history WHERE bookKey = :bookKey")
    suspend fun deleteBook(bookKey: String)

    @Query("SELECT COUNT(*) FROM history WHERE mode = :mode")
    fun observeCount(mode: String): Flow<Int>

    @Query("SELECT chapterIndex FROM history WHERE bookKey = :bookKey")
    fun observeVisitedChapters(bookKey: String): Flow<List<Int>>

    @Query("SELECT * FROM history WHERE bookKey = :bookKey")
    suspend fun all(bookKey: String): List<HistoryEntity>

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

    @Query("DELETE FROM chapter_progress WHERE bookKey = :bookKey")
    suspend fun deleteBook(bookKey: String)

    @Query("SELECT * FROM chapter_progress WHERE bookKey = :bookKey AND chapterIndex = :chapterIndex")
    suspend fun get(bookKey: String, chapterIndex: Int): ChapterProgressEntity?

    @Query("SELECT * FROM chapter_progress WHERE bookKey = :bookKey")
    suspend fun all(bookKey: String): List<ChapterProgressEntity>

    @Upsert
    suspend fun upsert(progress: ChapterProgressEntity)

    @Query("SELECT COUNT(*) FROM chapter_progress WHERE read = 1")
    fun observeReadCount(): Flow<Int>
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sort, id")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT COUNT(*) FROM book_categories WHERE categoryId = :id")
    suspend fun memberCount(id: Long): Int

    @Query("SELECT * FROM categories ORDER BY sort, id")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT * FROM book_categories")
    fun observeMemberships(): Flow<List<BookCategoryEntity>>

    @Query("SELECT categoryId FROM book_categories WHERE bookKey = :bookKey")
    suspend fun categoriesOf(bookKey: String): List<Long>

    @Insert
    suspend fun insert(category: CategoryEntity): Long

    @Update
    suspend fun update(categories: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM book_categories WHERE bookKey IN (:bookKeys)")
    suspend fun clearMemberships(bookKeys: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMemberships(rows: List<BookCategoryEntity>)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookKey = :bookKey ORDER BY chapterIndex, blockIndex, charOffset")
    fun observe(bookKey: String): Flow<List<BookmarkEntity>>

    @Query("DELETE FROM bookmarks WHERE bookKey = :bookKey")
    suspend fun deleteBook(bookKey: String)

    @Query("SELECT * FROM bookmarks WHERE bookKey = :bookKey ORDER BY chapterIndex, blockIndex, charOffset")
    suspend fun all(bookKey: String): List<BookmarkEntity>

    @Insert
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("UPDATE bookmarks SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TimeSpentDao {
    @Query("SELECT * FROM time_spent WHERE bookKey = :bookKey AND mode = :mode")
    suspend fun get(bookKey: String, mode: String): TimeSpentEntity?

    @Query("SELECT * FROM time_spent WHERE bookKey = :bookKey")
    suspend fun all(bookKey: String): List<TimeSpentEntity>

    @Upsert
    suspend fun upsert(row: TimeSpentEntity)

    @Query("SELECT COALESCE(SUM(millis), 0) FROM time_spent WHERE mode = :mode")
    fun observeTotal(mode: String): Flow<Long>

    @Query(
        """
        SELECT t.bookKey AS bookKey, b.title AS title, COALESCE(b.customCoverPath, b.coverPath) AS coverPath,
            SUM(t.millis) AS millis
        FROM time_spent t JOIN books b ON b.`key` = t.bookKey
        GROUP BY t.bookKey ORDER BY millis DESC LIMIT :limit
        """,
    )
    fun observeTopBooks(limit: Int = 5): Flow<List<BookTime>>
}

@Dao
interface UpdateDao {
    @Query(
        """
        SELECT u.*, b.title AS bookTitle, COALESCE(b.customCoverPath, b.coverPath) AS coverPath, b.kind AS kind,
            COALESCE((SELECT cp.read FROM chapter_progress cp WHERE cp.bookKey = u.bookKey AND cp.chapterIndex = u.chapterIndex), 0) AS read
        FROM updates u JOIN books b ON b.`key` = u.bookKey
        WHERE b.inLibrary = 1
        ORDER BY u.foundAt DESC, u.chapterIndex DESC
        LIMIT 1000
        """,
    )
    fun observe(): Flow<List<UpdateWithBook>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(updates: List<UpdateEntity>)

    @Query("SELECT * FROM updates WHERE bookKey = :bookKey")
    suspend fun forBook(bookKey: String): List<UpdateEntity>

    @Query("DELETE FROM updates WHERE bookKey = :bookKey")
    suspend fun deleteBook(bookKey: String)

    @Query("DELETE FROM updates WHERE bookKey = :bookKey AND chapterIndex = :chapterIndex")
    suspend fun delete(bookKey: String, chapterIndex: Int)

    /** When the library was last checked: the latest check of any online book. */
    @Query("SELECT MAX(lastCheckedAt) FROM books")
    fun observeLastChecked(): Flow<Long?>
}
