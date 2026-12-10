package com.msy.sylph.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.withTransaction
import com.msy.sylph.core.database.BookCategoryEntity
import com.msy.sylph.core.database.BookTime
import com.msy.sylph.core.database.BookmarkEntity
import com.msy.sylph.core.database.CategoryEntity
import com.msy.sylph.core.database.TimeSpentEntity
import com.msy.sylph.core.database.BookEntity
import com.msy.sylph.core.database.BookWithProgress
import com.msy.sylph.core.database.ChapterProgressEntity
import com.msy.sylph.core.database.HistoryEntity
import com.msy.sylph.core.database.ProgressEntity
import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.core.model.TextBlock
import com.msy.sylph.reader.epub.EpubBook
import com.msy.sylph.reader.epub.EpubLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * The local library: imported EPUBs, where each one was left (progress) and which
 * chapters were read or listened to (history). Opened books and parsed chapters are
 * cached so the details page, reader and listening session share them.
 */
class LibraryRepository(
    private val db: SylphDatabase,
    private val epubs: EpubLibrary,
    /** Where custom covers picked by the user are stored. */
    private val coversDir: File,
) {
    private val lock = Mutex()
    private val openBooks = object : LinkedHashMap<String, EpubBook>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EpubBook>): Boolean =
            (size > MAX_OPEN_BOOKS).also { if (it) eldest.value.close() }
    }
    private val chapters = object : LinkedHashMap<String, Chapter>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Chapter>) = size > MAX_CHAPTERS
    }

    val library: Flow<List<LibraryBook>> =
        combine(db.books().observeLibrary(), db.categories().observeMemberships()) { rows, memberships ->
            val byBook = memberships.groupBy({ it.bookKey }, { it.categoryId })
            rows.map { it.toModel(byBook[it.book.key].orEmpty().toSet()) }
        }

    val categories: Flow<List<Category>> =
        db.categories().observeAll().map { rows -> rows.map { Category(it.id, it.name, it.sort) } }

    /** One row per book: its latest visit. Removing it reveals the book's previous one. */
    val history: Flow<List<HistoryItem>> = db.history().observeLatestPerBook().map { rows ->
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

    suspend fun coverPath(key: String): String? = db.books().get(key)?.let { it.customCoverPath ?: it.coverPath }

    fun book(key: String): Flow<LibraryBook?> = db.books().observeBook(key).map { it?.toModel() }

    fun visitedChapters(key: String): Flow<Set<Int>> =
        db.history().observeVisitedChapters(key).map { it.toSet() }.distinctUntilChanged()

    suspend fun progress(key: String): BookProgress? = db.progress().get(key)?.let {
        BookProgress(it.chapterIndex, it.blockIndex, it.charOffset, it.chapterFraction)
    }

    /** Called after each import with the book's key (its file) and title, e.g. to copy it elsewhere. */
    var onImported: (suspend (key: String, title: String) -> Unit)? = null

    /** Imports every picked file; one bad file does not stop the rest. */
    suspend fun import(uris: List<Uri>): ImportSummary {
        var imported = 0
        val failures = mutableListOf<String>()
        for (uri in uris) {
            importOne(uri)
                .onSuccess { imported++ }
                .onFailure { failures += (uri.lastPathSegment ?: uri.toString()) + ": " + (it.message ?: "failed") }
        }
        return ImportSummary(imported, failures)
    }

    /**
     * Imports one EPUB (a picked file, or a download) and returns the book's key. The same
     * book imported again keeps its key, progress and history.
     */
    suspend fun importOne(uri: Uri): Result<String> = epubs.import(uri).map { book ->
        register(book)
        lock.withLock { if (book.entry.key !in openBooks) openBooks[book.entry.key] = book else book.close() }
        runCatching { onImported?.invoke(book.entry.key, book.entry.title) }
        book.entry.key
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
     * Finds [query] (ignoring case) in every chapter, in reading order. Emits the results so
     * far after each chapter; stops after [limit] results.
     */
    fun search(key: String, query: String, limit: Int = SEARCH_LIMIT): Flow<SearchProgress> = flow {
        val book = open(key).getOrThrow()
        val total = book.installments.size
        if (total == 0) {
            emit(SearchProgress(emptyList(), 0, 0, done = true, limited = false))
            return@flow
        }
        val hits = ArrayList<SearchHit>()
        for ((index, installment) in book.installments.withIndex()) {
            // A chapter already open is not parsed again; others are not kept (a whole book).
            val content = lock.withLock { chapters["$key#$index"] }?.content
                ?: book.content(installment).getOrNull()
            val title = installment.title.ifBlank { "Chapter ${index + 1}" }
            content?.blocks?.forEach { block ->
                var from = 0
                while (hits.size < limit) {
                    val at = block.text.indexOf(query, from, ignoreCase = true)
                    if (at < 0) break
                    hits += searchHit(index, title, block, at, query.length)
                    from = at + query.length
                }
            }
            val limited = hits.size >= limit
            emit(SearchProgress(hits.toList(), index + 1, total, done = limited || index == total - 1, limited = limited))
            if (limited) return@flow
        }
    }.flowOn(Dispatchers.IO)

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

    /** Marks several chapters read or unread at once. */
    suspend fun setChaptersRead(key: String, chapterIndices: Collection<Int>, read: Boolean) {
        db.withTransaction { for (i in chapterIndices) setChapterRead(key, i, read) }
    }

    /** Marks every chapter up to and including [chapterIndex] read. */
    suspend fun markReadUntil(key: String, chapterIndex: Int) {
        val done = db.chapterProgress().observe(key).first().filter { it.read }.map { it.chapterIndex }.toSet()
        setChaptersRead(key, (0..chapterIndex).filter { it !in done }, read = true)
    }

    private fun ChapterProgressEntity.toModel() = ChapterProgress(chapterIndex, blockIndex, charOffset, furthest, read)

    suspend fun recordVisit(key: String, chapterIndex: Int, chapterTitle: String, mode: VisitMode) {
        db.history().upsert(HistoryEntity(key, chapterIndex, chapterTitle, mode.name, System.currentTimeMillis()))
    }

    suspend fun removeHistory(key: String, chapterIndex: Int) = db.history().delete(key, chapterIndex)

    suspend fun clearHistory() = db.history().clear()

    // --- Bookmarks ----------------------------------------------------------------------

    fun bookmarks(key: String): Flow<List<Bookmark>> = db.bookmarks().observe(key).map { rows ->
        rows.map { Bookmark(it.id, it.chapterIndex, it.blockIndex, it.charOffset, it.snippet, it.note, it.createdAt) }
    }

    suspend fun addBookmark(key: String, chapterIndex: Int, blockIndex: Int, charOffset: Int, snippet: String, note: String) {
        db.bookmarks().insert(
            BookmarkEntity(
                bookKey = key,
                chapterIndex = chapterIndex,
                blockIndex = blockIndex,
                charOffset = charOffset,
                snippet = snippet.take(300),
                note = note.trim(),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun setBookmarkNote(id: Long, note: String) = db.bookmarks().setNote(id, note.trim())

    suspend fun deleteBookmark(id: Long) = db.bookmarks().delete(id)

    /** The chapter "Continue" opens: the first one not marked read (or the last chapter). */
    suspend fun continueChapter(key: String): Int? = book(key).first()?.continueChapter

    /** Changes the title, authors (comma-separated) and description shown for a book. */
    suspend fun updateInfo(key: String, title: String, authors: List<String>, description: String?) {
        db.books().updateInfo(key, title.trim(), authors.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "), description?.trim()?.ifEmpty { null })
    }

    /** Removes every history row of a book (reading progress and read marks are kept). */
    suspend fun removeBookHistory(key: String) = db.history().deleteBook(key)

    // --- Categories ---------------------------------------------------------------------

    suspend fun createCategory(name: String) {
        val sort = (db.categories().all().maxOfOrNull { it.sort } ?: -1) + 1
        db.categories().insert(CategoryEntity(name = name.trim(), sort = sort))
    }

    suspend fun renameCategory(id: Long, name: String) {
        val all = db.categories().all()
        db.categories().update(all.filter { it.id == id }.map { it.copy(name = name.trim()) })
    }

    suspend fun deleteCategory(id: Long) = db.categories().delete(id)

    /** Moves a category one place up (by = -1) or down (by = +1). */
    suspend fun moveCategory(id: Long, by: Int) {
        val all = db.categories().all().toMutableList()
        val from = all.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in all.indices) return
        all.add(to, all.removeAt(from))
        db.categories().update(all.mapIndexed { i, c -> c.copy(sort = i) })
    }

    /** Puts [bookKeys] in exactly [categoryIds] (empty = the default category). */
    suspend fun setBookCategories(bookKeys: Collection<String>, categoryIds: Collection<Long>) {
        db.withTransaction {
            db.categories().clearMemberships(bookKeys.toList())
            db.categories().insertMemberships(bookKeys.flatMap { k -> categoryIds.map { BookCategoryEntity(k, it) } })
        }
    }

    suspend fun categoriesOf(bookKey: String): Set<Long> = db.categories().categoriesOf(bookKey).toSet()

    // --- Covers -------------------------------------------------------------------------

    /**
     * Replaces the book's cover with the image from [open] (downscaled, stored as JPEG).
     * The book's own cover is kept so [resetCover] can go back to it.
     */
    suspend fun setCustomCover(key: String, open: () -> InputStream?): Result<Unit> = runCatching {
        val old = db.books().get(key)?.customCoverPath
        val file = withContext(Dispatchers.IO) {
            val bitmap = open()?.use { BitmapFactory.decodeStream(it) } ?: error("Not an image")
            val scale = minOf(1f, MAX_COVER_HEIGHT.toFloat() / bitmap.height)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), MAX_COVER_HEIGHT, true)
            } else {
                bitmap
            }
            coversDir.mkdirs()
            File(coversDir, key.hashCode().toUInt().toString() + "-" + System.currentTimeMillis() + ".jpg").also { out ->
                out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
        }
        db.books().setCustomCover(key, file.absolutePath)
        old?.let { withContext(Dispatchers.IO) { File(it).delete() } }
    }

    /** Goes back to the cover that came with the book. */
    suspend fun resetCover(key: String) {
        val old = db.books().get(key)?.customCoverPath ?: return
        db.books().setCustomCover(key, null)
        withContext(Dispatchers.IO) { File(old).delete() }
    }

    // --- Time and statistics ------------------------------------------------------------

    /** Adds time spent reading or listening to [key]. */
    suspend fun addTime(key: String, mode: VisitMode, millis: Long) {
        if (millis <= 0) return
        db.withTransaction {
            if (db.books().get(key) == null) return@withTransaction
            val old = db.timeSpent().get(key, mode.name)?.millis ?: 0L
            db.timeSpent().upsert(TimeSpentEntity(key, mode.name, old + millis))
        }
    }

    val stats: Flow<LibraryStats> = combine(
        listOf(
            db.books().observeCount(),
            db.books().observeStartedCount(),
            db.books().observeCompletedCount(),
            db.books().observeTotalChapters(),
            db.chapterProgress().observeReadCount(),
            db.history().observeCount(VisitMode.READ.name),
            db.history().observeCount(VisitMode.LISTEN.name),
            db.timeSpent().observeTotal(VisitMode.READ.name),
            db.timeSpent().observeTotal(VisitMode.LISTEN.name),
            db.categories().observeAll(),
            db.timeSpent().observeTopBooks(),
        ),
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        LibraryStats(
            books = v[0] as Int,
            started = v[1] as Int,
            completed = v[2] as Int,
            totalChapters = v[3] as Int,
            chaptersRead = v[4] as Int,
            chaptersVisitedReading = v[5] as Int,
            chaptersVisitedListening = v[6] as Int,
            readingMillis = v[7] as Long,
            listeningMillis = v[8] as Long,
            categories = (v[9] as List<*>).size,
            topBooks = (v[10] as List<BookTime>).map { BookTimeSpent(it.bookKey, it.title, it.coverPath, it.millis) },
        )
    }

    /** Removes the book, its progress and history, and its files. */
    suspend fun delete(key: String) {
        lock.withLock {
            openBooks.remove(key)?.close()
            chapters.keys.removeAll { it.startsWith("$key#") }
        }
        val custom = db.books().get(key)?.customCoverPath
        db.books().delete(key)
        withContext(Dispatchers.IO) {
            custom?.let { File(it).delete() }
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
                customCoverPath = existing?.customCoverPath,
            ),
        )
    }

    private fun BookWithProgress.toModel(categoryIds: Set<Long> = emptySet()) = LibraryBook(
        key = book.key,
        title = book.title,
        authors = book.authors.split(", ").filter { it.isNotBlank() },
        coverPath = book.customCoverPath ?: book.coverPath,
        originalCoverPath = book.coverPath,
        hasCustomCover = book.customCoverPath != null,
        description = book.description,
        chapterCount = book.chapterCount,
        addedAt = book.addedAt,
        lastReadAt = book.lastReadAt,
        progressChapter = progressChapter,
        progressFraction = progressFraction,
        readCount = readCount,
        categoryIds = categoryIds,
        nextUnread = nextUnread,
    )

    private companion object {
        const val MAX_OPEN_BOOKS = 3
        const val MAX_CHAPTERS = 8

        /** A search stops after this many results. */
        const val SEARCH_LIMIT = 500

        /** Reaching this far into a chapter (its last page) counts as having read it. */
        const val READ_THRESHOLD = 0.999f

        const val MAX_COVER_HEIGHT = 1200
    }
}

/** A search result: the match with some text around it, cut at spaces. */
private fun searchHit(chapter: Int, title: String, block: TextBlock, at: Int, length: Int): SearchHit {
    val text = block.text
    var start = (at - SNIPPET_BEFORE).coerceAtLeast(0)
    var end = (at + length + SNIPPET_AFTER).coerceAtMost(text.length)
    if (start > 0) {
        val space = text.indexOf(' ', start)
        if (space in start until at) start = space + 1
    }
    if (end < text.length) {
        val space = text.lastIndexOf(' ', end)
        if (space >= at + length) end = space
    }
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    val matchStart = prefix.length + at - start
    val snippet = prefix + text.substring(start, end).replace('\n', ' ') + suffix
    return SearchHit(chapter, title, block.index, at, snippet, matchStart, matchStart + length)
}

private const val SNIPPET_BEFORE = 40
private const val SNIPPET_AFTER = 80
