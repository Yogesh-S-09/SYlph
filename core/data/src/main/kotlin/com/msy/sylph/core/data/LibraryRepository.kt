package com.msy.sylph.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.withTransaction
import com.msy.sylph.core.database.BookCategoryEntity
import com.msy.sylph.core.database.BookEntity
import com.msy.sylph.core.database.BookTime
import com.msy.sylph.core.database.BookWithProgress
import com.msy.sylph.core.database.BookmarkEntity
import com.msy.sylph.core.database.CategoryEntity
import com.msy.sylph.core.database.ChapterProgressEntity
import com.msy.sylph.core.database.HistoryEntity
import com.msy.sylph.core.database.ProgressEntity
import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.core.database.TimeSpentEntity
import com.msy.sylph.core.model.Book
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.TextBlock
import com.msy.sylph.reader.epub.EpubBook
import com.msy.sylph.reader.epub.EpubLibrary
import com.msy.sylph.reader.local.LocalFormat
import com.msy.sylph.reader.local.LocalMedia
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.core.model.MediaKind
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    /** Novels from online sources (null: only EPUBs). */
    private val web: WebLibrary? = null,
    /** Incognito mode (More): nothing read or listened to is remembered. */
    private val incognito: () -> Boolean = { false },
    /** Comics, PDFs, audiobooks and videos from the phone (null: EPUBs only). */
    private val local: LocalMedia? = null,
) {
    private val lock = Mutex()
    private val openBooks = object : LinkedHashMap<String, Book>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Book>): Boolean =
            (size > MAX_OPEN_BOOKS).also { if (it) eldest.value.close() }
    }
    private val chapters = object : LinkedHashMap<String, Chapter>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Chapter>) = size > MAX_CHAPTERS
    }

    val library: Flow<List<LibraryBook>> =
        combine(
            db.books().observeLibrary(),
            db.categories().observeMemberships(),
            web?.downloadCounts ?: flowOf(emptyMap()),
        ) { rows, memberships, downloads ->
            val byBook = memberships.groupBy({ it.bookKey }, { it.categoryId })
            rows.map { it.toModel(byBook[it.book.key].orEmpty().toSet(), downloads) }
        }.onEach { books ->
            // Online novels not counted yet are, once; the library shows the counts then.
            web?.countDownloads(books.filterNot { it.isLocal }.map { it.key })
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
                kind = MediaKind.entries.firstOrNull { k -> k.name == it.kind } ?: MediaKind.NOVEL,
            )
        }
    }

    /** Key and title of the most recently read or listened book, if any. */
    suspend fun lastRead(): Pair<String, String>? = db.books().lastRead()?.let { it.key to it.title }

    suspend fun title(key: String): String? = db.books().get(key)?.title

    /**
     * [entry] (from the book's file) with the title, authors, description and cover the library
     * shows, which the user may have changed: for the reader, the notification and the mini player.
     */
    suspend fun withLibraryInfo(entry: Entry): Entry {
        val row = db.books().get(entry.key) ?: return entry
        return entry.copy(
            title = row.title,
            authors = row.authors.split(", ").filter { it.isNotBlank() },
            description = row.description ?: entry.description,
            coverUrl = (row.customCoverPath ?: row.coverPath)?.let { Uri.fromFile(File(it)).toString() } ?: entry.coverUrl,
        )
    }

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
     * Imports one EPUB, comic, PDF, audiobook or video (a picked file, or a download) and
     * returns the book's key. The same book imported again keeps its key, progress and history.
     */
    suspend fun importOne(uri: Uri): Result<String> = (if (local?.accepts(uri) == true) local.import(uri) else epubs.import(uri)).map { book ->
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
        for (file in local?.importedFiles().orEmpty()) {
            val key = if (file.parentFile?.name == "media") localKeyOfCopy(file) else file.absolutePath
            if (key == null || key in known) continue
            local?.open(key)?.onSuccess { book ->
                register(book)
                book.close()
            }
        }
    }

    /** A copied audio or video file's library key. */
    private fun localKeyOfCopy(file: File): String? = when (LocalFormat.of(file.name, null)?.kind) {
        MediaKind.AUDIOBOOK -> LocalMedia.MEDIA_AUDIO + file.absolutePath
        MediaKind.VIDEO -> LocalMedia.MEDIA_VIDEO + file.absolutePath
        else -> null
    }

    /** Reads a book file that was put back again (its cover image is made anew); keeps the user's edits. */
    suspend fun refreshFile(key: String) {
        (if (local?.kindOf(key) != null) local.open(key) else epubs.open(File(key))).onSuccess { book ->
            register(book)
            book.close()
        }
    }

    suspend fun open(key: String): Result<Book> = lock.withLock {
        openBooks[key]?.let { return@withLock Result.success(it) }
        val opened: Result<Book> = if (WebKey.isWeb(key)) {
            val online = web ?: return@withLock Result.failure(IllegalStateException("Online novels can't be opened here"))
            runCatching { online.open(key) }
        } else if (local?.kindOf(key) != null) {
            local.open(key)
        } else {
            epubs.open(File(key))
        }
        opened.onSuccess { openBooks[key] = it }
    }

    /** Whether [key] is a novel from an online source (not an EPUB). */
    fun isOnline(key: String) = WebKey.isWeb(key)

    /** The library key a novel from [source] at [path] has (or would have). */
    fun onlineKey(source: String, path: String) = WebKey.of(source, path)

    /**
     * Adds a novel from an online source to the library (or updates its chapter list if it is
     * there already, keeping what the user edited). Returns its key.
     */
    suspend fun addOnline(source: String, path: String, novel: OnlineNovel): String {
        val online = web ?: error("Online novels can't be added here")
        val key = WebKey.of(source, path)
        val (stored, added) = online.save(key, novel)
        upsertOnline(key, stored, added)
        forget(key)
        return key
    }

    /** Fetches an online novel's details and chapter list again; returns how many chapters are new. */
    suspend fun refreshOnline(key: String): Result<Int> = runCatching {
        val online = web ?: error("Online novels can't be updated here")
        val (stored, added) = online.refresh(key)
        upsertOnline(key, stored, added)
        forget(key)
        added
    }

    /** What checking the library's online novels for new chapters found. */
    data class OnlineUpdate(
        val checked: Int,
        /** Titles of novels with new chapters, and how many. */
        val updated: List<Pair<String, Int>>,
        /** Titles of novels that couldn't be checked, and why. */
        val failed: List<Pair<String, String>>,
    )

    /** Checks every online novel in the library for new chapters, one after another, gently. */
    suspend fun refreshAllOnline(onProgress: (done: Int, total: Int) -> Unit): OnlineUpdate {
        val novels = library.first().filter { isOnline(it.key) }
        val updated = ArrayList<Pair<String, Int>>()
        val failed = ArrayList<Pair<String, String>>()
        onProgress(0, novels.size)
        for ((i, book) in novels.withIndex()) {
            if (i > 0) delay(UPDATE_PAUSE_MS)
            refreshOnline(book.key)
                .onSuccess { added -> if (added > 0) updated += book.title to added }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    failed += book.title to (e.message ?: "the source failed")
                }
            onProgress(i + 1, novels.size)
        }
        return OnlineUpdate(novels.size, updated, failed)
    }

    /** What is kept of an online novel: where it comes from, and its chapter count. */
    suspend fun onlineInfo(key: String): WebLibrary.Stored? = web?.stored(key)

    /** Indexes of an online novel's chapters that are on the device. */
    suspend fun downloadedChapters(key: String): Set<Int> = web?.downloaded(key).orEmpty()

    /** The name of the source an online novel comes from, if it is installed. */
    fun onlineSourceName(key: String): String? = web?.sourceName(key)

    /** An online novel's page on its site. */
    suspend fun onlineWebUrl(key: String): Result<String> = runCatching {
        web?.webUrl(key) ?: error("This novel has no web page")
    }

    /** Chapter downloads of online novels in progress, by key. */
    val downloads: StateFlow<Map<String, WebLibrary.DownloadProgress>> = web?.downloads ?: MutableStateFlow(emptyMap())

    /** Downloads that ended (key, chapters fetched or why it stopped). */
    val downloadResults: Flow<Pair<String, Result<Int>>> = web?.downloadResults ?: emptyFlow()

    /** Fetches the online novel's chapters [indices] that aren't on the device yet, in the background. */
    fun downloadChapters(key: String, indices: Collection<Int>) {
        web?.download(key, indices)
    }

    fun cancelDownload(key: String) {
        web?.cancelDownload(key)
    }

    suspend fun deleteDownloads(key: String) {
        web?.deleteDownloads(key)
        lock.withLock { chapters.keys.removeAll { it.startsWith("$key#") } }
    }

    /** Keeps an online novel's row up to date after its source was read ([newChapters] found). */
    private suspend fun upsertOnline(key: String, stored: WebLibrary.Stored, newChapters: Int) {
        val existing = db.books().get(key)
        val now = System.currentTimeMillis()
        val latest = withContext(Dispatchers.Default) { ReleaseDates.latest(stored.novel.chapters, now) }
        db.books().upsert(
            BookEntity(
                key = key,
                // What the user edited stays.
                title = existing?.title ?: stored.novel.title,
                authors = existing?.authors ?: stored.novel.authors.joinToString(", "),
                coverPath = stored.cover?.absolutePath,
                description = existing?.description ?: stored.novel.description,
                language = existing?.language ?: web?.sourceLanguage(key),
                chapterCount = stored.novel.chapters.size,
                addedAt = existing?.addedAt ?: now,
                lastReadAt = existing?.lastReadAt,
                customCoverPath = existing?.customCoverPath,
                // The source says how the novel stands, each time it is read.
                status = stored.novel.status.takeIf { it != EntryStatus.UNKNOWN }?.name,
                lastCheckedAt = now,
                chaptersFetchedAt = if (existing == null || newChapters > 0) now else existing.chaptersFetchedAt ?: existing.addedAt,
                latestChapterAt = latest ?: existing?.latestChapterAt,
                kind = existing?.kind ?: (web?.kindOf(key) ?: MediaKind.NOVEL).name,
            ),
        )
    }

    /** Fills in the status and dates of online novels added before the library kept them. */
    suspend fun backfillOnlineInfo() {
        val online = web ?: return
        for (key in db.books().keys().filter(WebKey::isWeb)) {
            val row = db.books().get(key) ?: continue
            if (row.lastCheckedAt != null) continue
            val stored = online.stored(key) ?: continue
            val latest = withContext(Dispatchers.Default) { ReleaseDates.latest(stored.novel.chapters) }
            db.books().upsert(
                row.copy(
                    status = row.status ?: stored.novel.status.takeIf { it != EntryStatus.UNKNOWN }?.name,
                    language = row.language ?: online.sourceLanguage(key),
                    lastCheckedAt = stored.updatedAt.takeIf { it > 0 } ?: row.addedAt,
                    chaptersFetchedAt = row.chaptersFetchedAt ?: row.addedAt,
                    latestChapterAt = row.latestChapterAt ?: latest,
                ),
            )
        }
    }

    /** Drops the opened copy and parsed chapters of [key], so they are read again. */
    private suspend fun forget(key: String) = lock.withLock {
        openBooks.remove(key)?.close()
        chapters.keys.removeAll { it.startsWith("$key#") }
    }

    suspend fun chapter(key: String, index: Int): Result<Chapter> = runCatching {
        val cacheKey = "$key#$index"
        lock.withLock { chapters[cacheKey] }?.let { return@runCatching it }
        val book = open(key).getOrThrow()
        val installment = book.installments.getOrNull(index)
            ?: throw IndexOutOfBoundsException("Chapter ${index + 1} does not exist")
        val content = book.content(installment).getOrThrow()
        Chapter(index, installment, content).also { lock.withLock { chapters[cacheKey] = it } }
    }.also { result ->
        // A load that was given up (the reader moved on while a web chapter was fetched) is
        // not a broken chapter.
        val e = result.exceptionOrNull()
        if (e is CancellationException) throw e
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
                ?: book.contentOffline(installment)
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
        if (incognito()) return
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
        if (incognito()) return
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

    /** Sets an EPUB's publication status (online novels take theirs from the source). */
    suspend fun setStatus(key: String, status: EntryStatus) =
        db.books().setStatus(key, status.takeIf { it != EntryStatus.UNKNOWN }?.name)

    // --- Migration ----------------------------------------------------------------------

    /** What a migration carries over to the new book. */
    data class MigrationOptions(
        /** Read chapters, where reading continues, bookmarks, history and time spent. */
        val chapters: Boolean = true,
        val categories: Boolean = true,
        val customCover: Boolean = true,
    )

    /** A book's chapters as migration compares them. */
    suspend fun chapterRefs(key: String): List<ChapterRef> =
        open(key).getOrThrow().installments.map { ChapterRef(it.title, it.number) }

    /**
     * Carries what was done with the book [from] over to [to], another copy of the same novel
     * already in the library, matching their chapters (see [ChapterMatch]). Places within a
     * chapter can't be carried (the texts differ), so bookmarks and the reading position move
     * to the start of their chapter. With [replace], [from] is removed afterwards (Mihon's
     * "Migrate"); otherwise both stay ("Copy").
     */
    suspend fun migrate(from: String, to: String, options: MigrationOptions, replace: Boolean) {
        require(from != to) { "That is the same book" }
        val old = db.books().get(from) ?: error("The book to migrate is no longer in the library")
        val new = db.books().get(to) ?: error("The new book isn't in the library")
        val oldChapters = chapterRefs(from)
        val newChapters = chapterRefs(to)
        val pairs = withContext(Dispatchers.Default) { ChapterMatch.pairs(oldChapters, newChapters) }
        val oldCover = old.customCoverPath?.takeIf { options.customCover && new.customCoverPath == null }
        // Copy keeps the old book, so its cover file is copied; Migrate hands the file over.
        val cover = if (oldCover == null || replace) {
            oldCover
        } else {
            withContext(Dispatchers.IO) {
                val source = File(oldCover)
                if (!source.exists()) return@withContext null
                coversDir.mkdirs()
                File(coversDir, to.hashCode().toUInt().toString() + "-" + System.currentTimeMillis() + ".jpg")
                    .also { source.copyTo(it, overwrite = true) }.absolutePath
            }
        }
        db.withTransaction {
            if (options.chapters) {
                val now = System.currentTimeMillis()
                val readOld = db.chapterProgress().all(from).filter { it.read }.mapTo(HashSet()) { it.chapterIndex }
                val readAlready = db.chapterProgress().all(to).filter { it.read }.mapTo(HashSet()) { it.chapterIndex }
                for (i in ChapterMatch.readInNew(oldChapters, newChapters, readOld, pairs) - readAlready) {
                    db.chapterProgress().upsert(ChapterProgressEntity(to, i, 0, 0, 1f, read = true, updatedAt = now))
                }
                val position = db.progress().get(from)
                val chapter = position?.let { pairs[it.chapterIndex] }
                if (position != null && chapter != null && db.progress().get(to) == null) {
                    db.progress().upsert(ProgressEntity(to, chapter, 0, 0, 0f, position.updatedAt))
                }
                for (b in db.bookmarks().all(from)) {
                    val at = pairs[b.chapterIndex] ?: continue
                    db.bookmarks().insert(b.copy(id = 0, bookKey = to, chapterIndex = at, blockIndex = 0, charOffset = 0))
                }
                for (h in db.history().all(from)) {
                    val at = pairs[h.chapterIndex] ?: continue
                    db.history().upsert(h.copy(bookKey = to, chapterIndex = at, chapterTitle = newChapters.getOrNull(at)?.title ?: h.chapterTitle))
                }
                for (t in db.timeSpent().all(from)) {
                    val had = db.timeSpent().get(to, t.mode)?.millis ?: 0L
                    db.timeSpent().upsert(TimeSpentEntity(to, t.mode, had + t.millis))
                }
            }
            if (options.categories) {
                db.categories().insertMemberships(db.categories().categoriesOf(from).map { BookCategoryEntity(to, it) })
            }
            if (cover != null) {
                db.books().setCustomCover(to, cover)
                // The old book's removal must leave the handed-over file.
                if (replace) db.books().setCustomCover(from, null)
            }
            db.books().setDates(
                to,
                addedAt = if (replace) minOf(old.addedAt, new.addedAt) else new.addedAt,
                lastReadAt = if (options.chapters) listOfNotNull(old.lastReadAt, new.lastReadAt).maxOrNull() else new.lastReadAt,
            )
        }
        forget(to)
        if (replace) delete(from)
    }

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
        if (millis <= 0 || incognito()) return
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

    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Keys of books about to be removed (listening stops before their rows go). */
    val deletions: SharedFlow<String> = _deletions

    /** Removes the book, its progress and history, and its files. */
    suspend fun delete(key: String) {
        _deletions.emit(key)
        lock.withLock {
            openBooks.remove(key)?.close()
            chapters.keys.removeAll { it.startsWith("$key#") }
        }
        val custom = db.books().get(key)?.customCoverPath
        db.books().delete(key)
        if (local?.kindOf(key) != null) {
            withContext(Dispatchers.IO) { custom?.let { File(it).delete() } }
            local.delete(key)
            return
        }
        withContext(Dispatchers.IO) {
            custom?.let { File(it).delete() }
            if (WebKey.isWeb(key)) return@withContext
            val file = File(key)
            File(file.parentFile, file.nameWithoutExtension + ".png").delete()
            file.delete()
        }
        if (WebKey.isWeb(key)) web?.delete(key)
    }

    /** Moves books to another library (novels, comics, anime); an audiobook or video keeps its kind there. */
    suspend fun moveTo(keys: Collection<String>, shelf: Shelf) {
        val rows = keys.mapNotNull { db.books().get(it) }
        for ((kind, group) in rows.groupBy { row ->
            val now = MediaKind.entries.firstOrNull { it.name == row.kind } ?: MediaKind.NOVEL
            when {
                Shelf.of(now) == shelf -> now
                shelf == Shelf.NOVELS -> MediaKind.NOVEL
                shelf == Shelf.COMICS -> MediaKind.MANGA
                else -> MediaKind.ANIME
            }
        }) {
            db.books().setKind(group.map { it.key }, kind.name)
        }
    }

    private suspend fun register(book: Book) {
        val entry = book.entry
        val existing = db.books().get(entry.key)
        // The same file imported again (a download, a restore): keep what the user edited.
        db.books().upsert(
            BookEntity(
                key = entry.key,
                title = existing?.title ?: entry.title,
                authors = existing?.authors ?: entry.authors.joinToString(", "),
                coverPath = entry.coverUrl?.let { Uri.parse(it).path },
                description = existing?.description ?: entry.description,
                language = entry.language,
                chapterCount = book.installments.size,
                addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                lastReadAt = existing?.lastReadAt,
                customCoverPath = existing?.customCoverPath,
                status = existing?.status,
                lastCheckedAt = existing?.lastCheckedAt,
                chaptersFetchedAt = existing?.chaptersFetchedAt,
                latestChapterAt = existing?.latestChapterAt,
                // A book the user moved to another library stays there.
                kind = existing?.kind ?: entry.kind.name,
            ),
        )
    }

    private fun BookWithProgress.toModel(categoryIds: Set<Long> = emptySet(), downloads: Map<String, Int> = emptyMap()): LibraryBook {
        val source = WebKey.parse(book.key)?.first
        return LibraryBook(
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
            sourceId = source,
            sourceName = source?.let { web?.sourceName(book.key) ?: it },
            status = book.status?.let { s -> EntryStatus.entries.firstOrNull { it.name == s } } ?: EntryStatus.UNKNOWN,
            language = book.language,
            bookmarkCount = bookmarkCount,
            downloadedCount = if (source == null) book.chapterCount else downloads[book.key] ?: 0,
            lastCheckedAt = book.lastCheckedAt,
            chaptersFetchedAt = book.chaptersFetchedAt ?: book.addedAt,
            latestChapterAt = book.latestChapterAt,
            kind = MediaKind.entries.firstOrNull { it.name == book.kind } ?: MediaKind.NOVEL,
        )
    }

    private companion object {
        const val MAX_OPEN_BOOKS = 3
        const val MAX_CHAPTERS = 8

        /** Between novels when checking the library for new chapters, to go easy on the sites. */
        const val UPDATE_PAUSE_MS = 500L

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
