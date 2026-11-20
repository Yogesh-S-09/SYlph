package com.msy.sylph.core.data

import android.net.Uri
import com.msy.sylph.core.database.BookEntity
import com.msy.sylph.core.database.BookWithProgress
import com.msy.sylph.core.database.ChapterProgressEntity
import com.msy.sylph.core.database.HistoryEntity
import com.msy.sylph.core.database.ProgressEntity
import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.reader.epub.EpubBook
import com.msy.sylph.reader.epub.EpubLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The local library: imported EPUBs, where each one was left (progress) and which
 * chapters were read or listened to (history). Opened books and parsed chapters are
 * cached so the details page, reader and listening session share them.
 */
class LibraryRepository(
    private val db: SylphDatabase,
    private val epubs: EpubLibrary,
) {
    private val lock = Mutex()
    private val openBooks = object : LinkedHashMap<String, EpubBook>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EpubBook>): Boolean =
            (size > MAX_OPEN_BOOKS).also { if (it) eldest.value.close() }
    }
    private val chapters = object : LinkedHashMap<String, Chapter>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Chapter>) = size > MAX_CHAPTERS
    }

    val library: Flow<List<LibraryBook>> = db.books().observeLibrary().map { rows -> rows.map { it.toModel() } }

    val history: Flow<List<HistoryItem>> = db.history().observeRecent().map { rows ->
        rows.map {
            HistoryItem(
                bookKey = it.history.bookKey,
                bookTitle = it.bookTitle,
                coverPath = it.coverPath,
                chapterIndex = it.history.chapterIndex,
                chapterTitle = it.history.chapterTitle,
                chapterCount = it.chapterCount,
                mode = runCatching { VisitMode.valueOf(it.history.mode) }.getOrDefault(VisitMode.READ),
                visitedAt = it.history.visitedAt,
            )
        }
    }

    /** Key and title of the most recently read or listened book, if any. */
    suspend fun lastRead(): Pair<String, String>? = db.books().lastRead()?.let { it.key to it.title }

    suspend fun title(key: String): String? = db.books().get(key)?.title

    suspend fun coverPath(key: String): String? = db.books().get(key)?.coverPath

    fun book(key: String): Flow<LibraryBook?> = db.books().observeBook(key).map { it?.toModel() }

    fun visitedChapters(key: String): Flow<Set<Int>> =
        db.history().observeVisitedChapters(key).map { it.toSet() }.distinctUntilChanged()

    suspend fun progress(key: String): BookProgress? = db.progress().get(key)?.let {
        BookProgress(it.chapterIndex, it.blockIndex, it.charOffset, it.chapterFraction)
    }

    /** Imports every picked file; one bad file does not stop the rest. */
    suspend fun import(uris: List<Uri>): ImportSummary {
        var imported = 0
        val failures = mutableListOf<String>()
        for (uri in uris) {
            epubs.import(uri)
                .onSuccess { book ->
                    register(book)
                    lock.withLock { if (book.entry.key !in openBooks) openBooks[book.entry.key] = book else book.close() }
                    imported++
                }
                .onFailure { failures += (uri.lastPathSegment ?: uri.toString()) + ": " + (it.message ?: "failed") }
        }
        return ImportSummary(imported, failures)
    }

    /** Adds books that are on disk but not in the database (e.g. imported by Phase 0). */
    suspend fun syncImportedFiles() {
        val known = db.books().keys().toSet()
        for (file in epubs.importedFiles()) {
            if (file.absolutePath in known) continue
            epubs.open(file).onSuccess { book ->
                register(book)
                book.close()
            }
        }
    }

    suspend fun open(key: String): Result<EpubBook> = lock.withLock {
        openBooks[key]?.let { return@withLock Result.success(it) }
        epubs.open(File(key)).onSuccess { openBooks[key] = it }
    }

    suspend fun chapter(key: String, index: Int): Result<Chapter> = runCatching {
        val cacheKey = "$key#$index"
        lock.withLock { chapters[cacheKey] }?.let { return@runCatching it }
        val book = open(key).getOrThrow()
        val installment = book.installments.getOrNull(index)
            ?: throw IndexOutOfBoundsException("Chapter ${index + 1} does not exist")
        val content = book.content(installment).getOrThrow()
        Chapter(index, installment, content).also { lock.withLock { chapters[cacheKey] = it } }
    }

    /**
     * Saves where the book is (resume point) and updates that chapter's own progress.
     * [chapterFraction] is how far into the chapter the position is; 1 means its end.
     */
    suspend fun saveProgress(key: String, chapterIndex: Int, blockIndex: Int, charOffset: Int, chapterFraction: Float) {
        val now = System.currentTimeMillis()
        val fraction = chapterFraction.coerceIn(0f, 1f)
        db.progress().upsert(ProgressEntity(key, chapterIndex, blockIndex, charOffset, fraction, now))
        db.books().touch(key, now)
        val old = db.chapterProgress().get(key, chapterIndex)
        db.chapterProgress().upsert(
            ChapterProgressEntity(
                bookKey = key,
                chapterIndex = chapterIndex,
                blockIndex = blockIndex,
                charOffset = charOffset,
                furthest = maxOf(old?.furthest ?: 0f, fraction),
                read = (old?.read ?: false) || fraction >= READ_THRESHOLD,
                updatedAt = now,
            ),
        )
    }

    /** Per-chapter progress of a book, by chapter index. */
    fun chapterProgress(key: String): Flow<Map<Int, ChapterProgress>> =
        db.chapterProgress().observe(key).map { rows -> rows.associate { it.chapterIndex to it.toModel() } }

    suspend fun chapterProgress(key: String, chapterIndex: Int): ChapterProgress? =
        db.chapterProgress().get(key, chapterIndex)?.toModel()

    /** Marks a chapter read (finished) or unread (its progress starts over). */
    suspend fun setChapterRead(key: String, chapterIndex: Int, read: Boolean) {
        val old = db.chapterProgress().get(key, chapterIndex)
        db.chapterProgress().upsert(
            ChapterProgressEntity(
                bookKey = key,
                chapterIndex = chapterIndex,
                blockIndex = if (read) old?.blockIndex ?: 0 else 0,
                charOffset = if (read) old?.charOffset ?: 0 else 0,
                furthest = if (read) 1f else 0f,
                read = read,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun ChapterProgressEntity.toModel() = ChapterProgress(chapterIndex, blockIndex, charOffset, furthest, read)

    suspend fun recordVisit(key: String, chapterIndex: Int, chapterTitle: String, mode: VisitMode) {
        db.history().upsert(HistoryEntity(key, chapterIndex, chapterTitle, mode.name, System.currentTimeMillis()))
    }

    suspend fun removeHistory(key: String, chapterIndex: Int) = db.history().delete(key, chapterIndex)

    suspend fun clearHistory() = db.history().clear()

    /** Removes the book, its progress and history, and its files. */
    suspend fun delete(key: String) {
        lock.withLock {
            openBooks.remove(key)?.close()
            chapters.keys.removeAll { it.startsWith("$key#") }
        }
        db.books().delete(key)
        withContext(Dispatchers.IO) {
            val file = File(key)
            File(file.parentFile, file.nameWithoutExtension + ".png").delete()
            file.delete()
        }
    }

    private suspend fun register(book: EpubBook) {
        val entry = book.entry
        val existing = db.books().get(entry.key)
        db.books().upsert(
            BookEntity(
                key = entry.key,
                title = entry.title,
                authors = entry.authors.joinToString(", "),
                coverPath = entry.coverUrl?.let { Uri.parse(it).path },
                description = entry.description,
                language = entry.language,
                chapterCount = book.installments.size,
                addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                lastReadAt = existing?.lastReadAt,
            ),
        )
    }

    private fun BookWithProgress.toModel() = LibraryBook(
        key = book.key,
        title = book.title,
        authors = book.authors.split(", ").filter { it.isNotBlank() },
        coverPath = book.coverPath,
        description = book.description,
        chapterCount = book.chapterCount,
        addedAt = book.addedAt,
        lastReadAt = book.lastReadAt,
        progressChapter = progressChapter,
        progressFraction = progressFraction,
    )

    private companion object {
        const val MAX_OPEN_BOOKS = 3
        const val MAX_CHAPTERS = 8

        /** Reaching this far into a chapter (its last page) counts as having read it. */
        const val READ_THRESHOLD = 0.999f
    }
}
