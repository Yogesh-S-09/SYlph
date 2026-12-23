package com.msy.sylph.core.data

import android.net.Uri
import com.msy.sylph.core.model.Book
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Page
import com.msy.sylph.core.model.PageBook
import com.msy.sylph.core.model.SourceId
import com.msy.sylph.core.model.StreamBook
import com.msy.sylph.reader.epub.HtmlBlocks
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What the library needs from online sources; the app implements it with the installed plugins. */
interface OnlineNovels {
    /**
     * The novel's details and its whole chapter list, from the source now. [memo]: what the
     * source kept with the book last time (Mihon extensions' `SManga.memo`), given back.
     */
    suspend fun novel(source: String, path: String, memo: String? = null): OnlineNovel

    /** A chapter's text as HTML. */
    suspend fun chapter(source: String, path: String): String

    /** The cover image at [url], fetched the way the source needs (its headers). */
    suspend fun cover(source: String, url: String): ByteArray?

    /** The source's name, if it is installed. */
    fun sourceName(source: String): String?

    /** The source's language code ("en"), if it is installed and says. */
    fun sourceLanguage(source: String): String? = null

    /** The source's logo (its extension's or plugin's), as an address images load from; null if none. */
    fun sourceIcon(source: String): String? = null

    /** The web page of a novel or chapter, to open in a browser. */
    suspend fun webUrl(source: String, path: String, isNovel: Boolean): String?

    /** What the source's entries are: novels (text chapters) unless it says. */
    fun kindOf(source: String): MediaKind = MediaKind.NOVEL

    /** A comic chapter's pages (sources whose [kindOf] is MANGA); [memo]: what the source kept with the chapter. */
    suspend fun pages(source: String, path: String, memo: String? = null): List<Page> = throw UnsupportedOperationException("$source has no pages")

    /** The picture of a page from [pages], fetched the way the source needs. */
    suspend fun pageImage(source: String, page: Page): ByteArray = throw UnsupportedOperationException("$source has no pages")

    /** What plays for an episode (sources whose [kindOf] is ANIME); [memo]: what the source kept with it. */
    suspend fun streams(source: String, path: String, memo: String? = null): InstallmentContent.Streams =
        throw UnsupportedOperationException("$source has no videos")
}

data class OnlineNovel(
    val title: String,
    val authors: List<String> = emptyList(),
    val coverUrl: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val status: EntryStatus = EntryStatus.UNKNOWN,
    val chapters: List<OnlineChapter> = emptyList(),
    /** What the source keeps with the book (a JSON object), given back to it later. */
    val memo: String? = null,
)

data class OnlineChapter(
    val path: String,
    val title: String,
    val number: Float? = null,
    val releaseTime: String? = null,
    /** What the source keeps with the chapter (a JSON object), given back when its pages are asked for. */
    val memo: String? = null,
    /** The group that translated it (comics' scanlators). */
    val scanlator: String? = null,
    /** The part of the series it belongs to (an anime's season), shown as a group of the list. */
    val section: String? = null,
    /** A picture of it (an episode's still), and what it is about. */
    val preview: String? = null,
    val summary: String? = null,
)

/** Library keys of novels from online sources: `web:<source>:<path>`. EPUBs are keyed by their file. */
object WebKey {
    private const val PREFIX = "web:"

    fun of(source: String, path: String) = "$PREFIX$source:$path"

    fun isWeb(key: String) = key.startsWith(PREFIX)

    /** The source and the novel's path in it. */
    fun parse(key: String): Pair<String, String>? {
        if (!isWeb(key)) return null
        val rest = key.removePrefix(PREFIX)
        val colon = rest.indexOf(':')
        if (colon <= 0) return null
        return rest.substring(0, colon) to rest.substring(colon + 1)
    }
}

/**
 * Novels from online sources in the library: their details, chapter lists and covers under
 * [root]/<sha1 of the key>/, and the chapters already fetched under [chaptersRoot] (apart, so
 * Android's cloud backup can leave them out). Chapters are fetched when they are first read or
 * listened to, and the next ones are fetched ahead.
 */
class WebLibrary(
    private val root: File,
    private val chaptersRoot: File,
    private val sources: OnlineNovels,
    private val scope: CoroutineScope,
    /** Downloaded only (More): chapters aren't fetched to read or listen to them. */
    private val downloadedOnly: () -> Boolean = { false },
) {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val prefetching = ConcurrentHashMap<String, Job>()
    private val downloadJobs = ConcurrentHashMap<String, Job>()

    /** Chapters still to download, by library key; a running download takes more as they come. */
    private val wanted = ConcurrentHashMap<String, java.util.SortedSet<Int>>()

    /** At most this many books download at once; the others wait their turn. */
    private val downloadSlots = Semaphore(PARALLEL_DOWNLOADS)

    /** One book at a time per source (sites block fast readers); other sources go on meanwhile. */
    private val sourceSlots = ConcurrentHashMap<String, Semaphore>()

    private fun sourceSlot(key: String): Semaphore =
        sourceSlots.getOrPut(WebKey.parse(key)?.first ?: key) { Semaphore(1) }

    /** [waiting]: queued behind other books' downloads. [chapter]: the one downloading now. */
    data class DownloadProgress(val done: Int, val total: Int, val waiting: Boolean = false, val chapter: String? = null)

    private val _downloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())

    /** Chapter downloads in progress, by library key. */
    val downloads: StateFlow<Map<String, DownloadProgress>> = _downloads.asStateFlow()

    private val _downloadResults = MutableSharedFlow<Pair<String, Result<Int>>>(extraBufferCapacity = 8)

    /** Downloads that ended: how many chapters they fetched, or why they stopped. */
    val downloadResults: SharedFlow<Pair<String, Result<Int>>> = _downloadResults.asSharedFlow()

    private val _downloadCounts = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** How many chapters of each novel are on the device, for the novels counted so far ([countDownloads]). */
    val downloadCounts: StateFlow<Map<String, Int>> = _downloadCounts.asStateFlow()

    /** Counts the chapters on the device of those [keys] not counted yet. */
    suspend fun countDownloads(keys: Collection<String>) {
        val missing = keys.filter { it !in _downloadCounts.value }
        if (missing.isEmpty()) return
        val counted = withContext(Dispatchers.IO) {
            missing.associateWith { key -> countOnDevice(key) }
        }
        _downloadCounts.update { it + counted }
    }

    private fun countChanged(key: String, change: (Int) -> Int) =
        _downloadCounts.update { m -> m[key]?.let { m + (key to change(it).coerceAtLeast(0)) } ?: m }

    /** What is kept of a novel. */
    data class Stored(
        val source: String,
        val path: String,
        val novel: OnlineNovel,
        val cover: File?,
        val updatedAt: Long,
    )

    private fun folder(key: String) = File(root, sha1(key))
    private fun lockFor(key: String) = locks.getOrPut(key) { Mutex() }

    /**
     * Keeps [novel] as the details and chapters of [key]: chapters already known keep their
     * place (progress and read marks refer to it), new ones are added after them. Returns how
     * many chapters were new. Without [fetchCover] (restoring many at once) the cover is left
     * for [fetchCover] later.
     */
    suspend fun save(key: String, novel: OnlineNovel, fetchCover: Boolean = true, replace: Boolean = false): Pair<Stored, Int> = lockFor(key).withLock {
        val (source, path) = WebKey.parse(key) ?: error("Not an online novel: $key")
        withContext(Dispatchers.IO) {
            val dir = folder(key).apply { mkdirs() }
            val old = read(key)
            // A full refresh takes the source's list as it is now (see refreshAll).
            val merged = if (replace) novel.chapters.distinctBy { it.path } else merge(old?.novel?.chapters.orEmpty(), novel.chapters)
            val added = if (old == null) 0 else merged.size - old.novel.chapters.size
            val coverFile = File(dir, COVER)
            val oldCoverUrl = old?.novel?.coverUrl
            if (fetchCover && novel.coverUrl != null && (!coverFile.exists() || novel.coverUrl != oldCoverUrl)) {
                runCatching { sources.cover(source, novel.coverUrl) }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { bytes -> coverFile.writeBytes(bytes) }
            }
            val stored = Stored(source, path, novel.copy(chapters = merged), coverFile.takeIf { it.exists() }, System.currentTimeMillis())
            write(dir, stored)
            stored to added.coerceAtLeast(0)
        }
    }

    /** Downloads the cover of [key] if it has none yet; the stored novel when it was fetched. */
    suspend fun fetchCover(key: String): Stored? = lockFor(key).withLock {
        withContext(Dispatchers.IO) {
            val old = read(key) ?: return@withContext null
            val url = old.novel.coverUrl ?: return@withContext null
            val coverFile = File(folder(key), COVER)
            if (coverFile.exists()) return@withContext null
            val bytes = runCatching { sources.cover(old.source, url) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@withContext null
            coverFile.writeBytes(bytes)
            old.copy(cover = coverFile)
        }
    }

    /**
     * The source's whole chapter list again, replacing the kept one (pull to refresh on the
     * series page): removed chapters go, order and names are the source's. Returns the stored
     * book and where each old chapter went (old index → new index; gone ones are left out).
     */
    suspend fun refreshAll(key: String): Pair<Stored, Map<Int, Int>> {
        val (source, path) = WebKey.parse(key) ?: error("Not an online novel: $key")
        val old = withContext(Dispatchers.IO) { read(key) }
        val fresh = sources.novel(source, path, old?.novel?.memo)
        if (fresh.chapters.isEmpty() && !old?.novel?.chapters.isNullOrEmpty()) error("The source listed no chapters; the ones kept stay")
        val (stored, _) = save(key, fresh, replace = true)
        return stored to match(old?.novel?.chapters.orEmpty(), stored.novel.chapters)
    }

    /** The novel's details from the source again; returns how many chapters are new. */
    suspend fun refresh(key: String): Pair<Stored, Int> {
        val (source, path) = WebKey.parse(key) ?: error("Not an online novel: $key")
        val memo = withContext(Dispatchers.IO) { read(key)?.novel?.memo }
        return save(key, sources.novel(source, path, memo))
    }

    suspend fun stored(key: String): Stored? = withContext(Dispatchers.IO) { read(key) }

    /** Opens the novel, fetching its details first if they aren't kept (a restored library). */
    suspend fun open(key: String): Book {
        val stored = stored(key) ?: refresh(key).first
        return when (sources.kindOf(stored.source)) {
            MediaKind.MANGA -> WebPagesBook(key, stored)
            MediaKind.ANIME -> WebStreamsBook(key, stored)
            else -> WebNovelBook(key, stored)
        }
    }

    /** The chapter's HTML: kept, or fetched and kept. */
    suspend fun chapterHtml(key: String, chapterPath: String): String {
        val file = chapterFile(key, chapterPath)
        withContext(Dispatchers.IO) { file.takeIf { it.exists() }?.readText() }?.let { return it }
        val (source, _) = WebKey.parse(key) ?: error("Not an online novel: $key")
        val html = sources.chapter(source, chapterPath)
        // Not kept: a later try may get the text (a site's hiccup, a chapter not out yet).
        if (html.replace(TAGS, " ").isBlank()) throw IllegalStateException("The source returned an empty chapter")
        val added = withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val existed = file.exists()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(html)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            !existed
        }
        if (added) countChanged(key) { it + 1 }
        return html
    }

    fun isDownloaded(key: String, chapterPath: String) =
        if (isComic(key)) File(pagesFolder(key, chapterPath), DONE).exists() else chapterFile(key, chapterPath).exists()

    private fun isComic(key: String) = kindOf(key) == MediaKind.MANGA

    /** Chapters on the device: novels' `.html` files, comics' finished page folders. */
    private fun countOnDevice(key: String): Int =
        chaptersFolder(key).listFiles()?.count { it.name.endsWith(".html") || File(it, DONE).exists() } ?: 0

    /** A comic chapter's downloaded pages, in order; null if it isn't (fully) downloaded. */
    fun downloadedPages(key: String, chapterPath: String): List<File>? {
        val dir = pagesFolder(key, chapterPath)
        if (!File(dir, DONE).exists()) return null
        return dir.listFiles { f -> f.name != DONE && !f.name.startsWith(".") }?.sortedBy { it.name }
    }

    /** Downloads a comic chapter's pages into its folder; the `.done` marker comes last. */
    private suspend fun downloadPages(key: String, chapter: OnlineChapter) {
        val chapterPath = chapter.path
        val (source, _) = WebKey.parse(key) ?: error("Not an online book")
        if (isDownloaded(key, chapterPath)) return
        val pages = sources.pages(source, chapterPath, chapter.memo)
        if (pages.isEmpty()) error("The source found no pages in this chapter")
        val dir = pagesFolder(key, chapterPath)
        val part = File(dir.parentFile, dir.name + ".part")
        part.deleteRecursively()
        part.mkdirs()
        for ((i, page) in pages.withIndex()) {
            val bytes = sources.pageImage(source, page)
            File(part, "%03d.%s".format(i + 1, imageExtension(bytes))).writeBytes(bytes)
        }
        dir.deleteRecursively()
        if (!part.renameTo(dir)) {
            part.copyRecursively(dir, overwrite = true)
            part.deleteRecursively()
        }
        File(dir, DONE).writeText(pages.size.toString())
        countChanged(key) { it + 1 }
    }

    /**
     * Fetches the chapters [indices] that aren't on the device yet, one after another, in the
     * background (leaving the screen doesn't stop it). One download per novel at a time.
     */
    fun download(key: String, indices: Collection<Int>) {
        if (indices.isEmpty()) return
        // Episodes stream; saving videos isn't offered (yet).
        if (kindOf(key) == MediaKind.ANIME) return
        wanted.getOrPut(key) { java.util.Collections.synchronizedSortedSet(java.util.TreeSet()) }.addAll(indices)
        if (downloadJobs[key]?.isActive == true) {
            // The running download takes the new chapters too.
            _downloads.update { m -> m[key]?.let { p -> m + (key to p.copy(total = p.done + (wanted[key]?.size ?: 0))) } ?: m }
            return
        }
        _downloads.update { it + (key to DownloadProgress(0, wanted[key]?.size ?: 0, waiting = true)) }
        downloadJobs[key] = scope.launch(Dispatchers.IO) {
            var done = 0
            val result = try {
                sourceSlot(key).withPermit { downloadSlots.withPermit {
                    val chapters = read(key)?.novel?.chapters ?: error("This book's chapters aren't known yet")
                    val comic = isComic(key)
                    while (true) {
                        val queue = wanted[key] ?: break
                        val index = synchronized(queue) { queue.firstOrNull()?.also { queue.remove(it) } } ?: break
                        val chapter = chapters.getOrNull(index) ?: continue
                        if (isDownloaded(key, chapter.path)) continue
                        _downloads.update { it + (key to DownloadProgress(done, done + 1 + queue.size, chapter = chapter.title)) }
                        // Gently: sites block readers that fetch too fast.
                        if (done > 0) delay(DOWNLOAD_PAUSE_MS)
                        if (comic) downloadPages(key, chapter) else chapterHtml(key, chapter.path)
                        done++
                        _downloads.update { it + (key to DownloadProgress(done, done + queue.size)) }
                    }
                } }
                Result.success(done)
            } catch (e: CancellationException) {
                null
            } catch (e: Exception) {
                Result.failure(e)
            }
            downloadJobs.remove(key)
            // Chapters asked for just as this download ended are downloaded next.
            val leftover = wanted.remove(key)?.toList().orEmpty()
            if (result?.isSuccess == true && leftover.isNotEmpty()) download(key, leftover) else _downloads.update { it - key }
            if (result != null) _downloadResults.tryEmit(key to result)
        }
    }

    fun cancelDownload(key: String) {
        wanted.remove(key)
        downloadJobs.remove(key)?.cancel()
        _downloads.update { it - key }
    }

    /** Stops every download. */
    fun cancelAllDownloads() {
        downloadJobs.keys.toList().forEach(::cancelDownload)
    }

    /** Indexes of the chapters kept on the device. */
    suspend fun downloaded(key: String): Set<Int> = withContext(Dispatchers.IO) {
        val names = chaptersFolder(key).list()?.toHashSet() ?: return@withContext emptySet()
        val chapters = read(key)?.novel?.chapters ?: return@withContext emptySet()
        if (isComic(key)) {
            chapters.indices.filterTo(HashSet()) { sha1(chapters[it].path) in names && isDownloaded(key, chapters[it].path) }
        } else {
            chapters.indices.filterTo(HashSet()) { sha1(chapters[it].path) + ".html" in names }
        }
    }

    /** Removes the kept chapters (not the novel's details). */
    suspend fun deleteDownloads(key: String) {
        withContext(Dispatchers.IO) {
            cancelDownload(key)
            prefetching.remove(key)?.cancel()
            chaptersFolder(key).deleteRecursively()
        }
        countChanged(key) { 0 }
    }

    suspend fun delete(key: String) {
        withContext(Dispatchers.IO) {
            cancelDownload(key)
            prefetching.remove(key)?.cancel()
            folder(key).deleteRecursively()
            chaptersFolder(key).deleteRecursively()
            locks.remove(key)
        }
        _downloadCounts.update { it - key }
    }

    fun sourceName(key: String): String? = WebKey.parse(key)?.let { sources.sourceName(it.first) }

    fun sourceLanguage(key: String): String? = WebKey.parse(key)?.let { sources.sourceLanguage(it.first) }

    fun sourceIcon(key: String): String? = WebKey.parse(key)?.let { sources.sourceIcon(it.first) }

    /** What the entry is (by its source): a novel, or a comic read page by page. */
    fun kindOf(key: String): MediaKind = WebKey.parse(key)?.let { sources.kindOf(it.first) } ?: MediaKind.NOVEL

    /** The novel's page on its site. */
    suspend fun webUrl(key: String): String? {
        val (source, path) = WebKey.parse(key) ?: return null
        return sources.webUrl(source, path, isNovel = true)
    }

    /** The web page of the chapter at [index] of [key] (to open it in a WebView). */
    suspend fun chapterWebUrl(key: String, index: Int): String? {
        val (source, _) = WebKey.parse(key) ?: return null
        val chapter = withContext(Dispatchers.IO) { read(key) }?.novel?.chapters?.getOrNull(index) ?: return null
        return runCatching { sources.webUrl(source, chapter.path, isNovel = false) }.getOrNull()
    }

    /** The next chapters are fetched in the background, so listening doesn't wait for them. */
    private fun prefetch(key: String, paths: List<String>) {
        if (paths.isEmpty() || downloadedOnly() || prefetching[key]?.isActive == true) return
        prefetching[key] = scope.launch(Dispatchers.IO) {
            for (path in paths) {
                if (isDownloaded(key, path)) continue
                if (runCatching { chapterHtml(key, path) }.isFailure) break
            }
        }
    }

    private fun chaptersFolder(key: String) = File(chaptersRoot, sha1(key))
    private fun chapterFile(key: String, chapterPath: String) = File(chaptersFolder(key), sha1(chapterPath) + ".html")
    private fun pagesFolder(key: String, chapterPath: String) = File(chaptersFolder(key), sha1(chapterPath))

    private fun read(key: String): Stored? {
        val dir = folder(key)
        val file = File(dir, NOVEL)
        if (!file.exists()) return null
        return runCatching {
            val o = JSONObject(file.readText())
            val chapters = o.optJSONArray("chapters") ?: JSONArray()
            Stored(
                source = o.getString("source"),
                path = o.getString("path"),
                novel = OnlineNovel(
                    title = o.getString("title"),
                    authors = o.optJSONArray("authors").strings(),
                    coverUrl = o.optString("coverUrl").takeIf { it.isNotBlank() },
                    description = o.optString("description").takeIf { it.isNotBlank() },
                    genres = o.optJSONArray("genres").strings(),
                    status = runCatching { EntryStatus.valueOf(o.optString("status")) }.getOrDefault(EntryStatus.UNKNOWN),
                    memo = o.optString("memo").takeIf { it.isNotBlank() },
                    chapters = (0 until chapters.length()).mapNotNull { i ->
                        val c = chapters.optJSONObject(i) ?: return@mapNotNull null
                        OnlineChapter(
                            path = c.optString("path").takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                            title = c.optString("title"),
                            number = c.optDouble("number").takeIf { !it.isNaN() }?.toFloat(),
                            releaseTime = c.optString("released").takeIf { it.isNotBlank() },
                            memo = c.optString("memo").takeIf { it.isNotBlank() },
                            scanlator = c.optString("scanlator").takeIf { it.isNotBlank() },
                            section = c.optString("section").takeIf { it.isNotBlank() },
                            preview = c.optString("preview").takeIf { it.isNotBlank() },
                            summary = c.optString("summary").takeIf { it.isNotBlank() },
                        )
                    },
                ),
                cover = File(dir, COVER).takeIf { it.exists() },
                updatedAt = o.optLong("updatedAt"),
            )
        }.getOrNull()
    }

    private fun write(dir: File, s: Stored) {
        val o = JSONObject()
            .put("source", s.source)
            .put("path", s.path)
            .put("title", s.novel.title)
            .put("authors", JSONArray(s.novel.authors))
            .put("coverUrl", s.novel.coverUrl ?: "")
            .put("description", s.novel.description ?: "")
            .put("genres", JSONArray(s.novel.genres))
            .put("status", s.novel.status.name)
            .put("updatedAt", s.updatedAt)
            .apply { s.novel.memo?.let { put("memo", it) } }
            .put("chapters", JSONArray(s.novel.chapters.map { c ->
                JSONObject().put("path", c.path).put("title", c.title)
                    .apply {
                        c.number?.let { put("number", it.toDouble()) }
                        c.releaseTime?.let { put("released", it) }
                        c.memo?.let { put("memo", it) }
                        c.scanlator?.let { put("scanlator", it) }
                        c.section?.let { put("section", it) }
                        c.preview?.let { put("preview", it) }
                        c.summary?.let { put("summary", it) }
                    }
            }))
        val file = File(dir, NOVEL)
        val tmp = File(dir, "$NOVEL.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    /** A comic from an online source: its chapters' pages are asked for when read. */
    private inner class WebPagesBook(private val key: String, private val stored: Stored) : PageBook {
        private val sourceId = SourceId("tachiyomi:${stored.source}")

        override val entry = Entry(
            sourceId = sourceId,
            key = key,
            kind = MediaKind.MANGA,
            title = stored.novel.title,
            authors = stored.novel.authors,
            coverUrl = stored.cover?.let { Uri.fromFile(it).toString() } ?: stored.novel.coverUrl,
            description = stored.novel.description,
            genres = stored.novel.genres,
            status = stored.novel.status,
        )

        override val installments: List<Installment> = stored.novel.chapters.mapIndexed { i, c ->
            Installment(
                sourceId, key, c.path, c.title.ifBlank { "Chapter ${i + 1}" }, number = c.number,
                uploadedAtEpochMs = c.releaseTime?.let(ReleaseDates::parse), group = c.scanlator,
                sections = listOfNotNull(c.section), thumbnailUrl = c.preview, summary = c.summary,
            )
        }

        override suspend fun pages(installment: Installment): Result<InstallmentContent.Pages> = runCatching {
            val local = withContext(Dispatchers.IO) { downloadedPages(key, installment.key) }
            when {
                local != null -> InstallmentContent.Pages(local.mapIndexed { i, f -> Page(i, Uri.fromFile(f).toString()) })
                downloadedOnly() -> throw IllegalStateException("This chapter isn't downloaded. Turn off Downloaded only in More to read it.")
                else -> InstallmentContent.Pages(
                    sources.pages(stored.source, installment.key, stored.novel.chapters.firstOrNull { it.path == installment.key }?.memo),
                )
            }
        }

        override fun close() = Unit
    }

    /** An anime from an online source: what plays is asked for when an episode starts. */
    private inner class WebStreamsBook(private val key: String, private val stored: Stored) : StreamBook {
        private val sourceId = SourceId("aniyomi:${stored.source}")

        override val entry = Entry(
            sourceId = sourceId,
            key = key,
            kind = MediaKind.ANIME,
            title = stored.novel.title,
            authors = stored.novel.authors,
            coverUrl = stored.cover?.let { Uri.fromFile(it).toString() } ?: stored.novel.coverUrl,
            description = stored.novel.description,
            genres = stored.novel.genres,
            status = stored.novel.status,
        )

        override val installments: List<Installment> = stored.novel.chapters.mapIndexed { i, c ->
            Installment(
                sourceId, key, c.path, c.title.ifBlank { "Episode ${i + 1}" }, number = c.number,
                uploadedAtEpochMs = c.releaseTime?.let(ReleaseDates::parse), group = c.scanlator,
                sections = listOfNotNull(c.section), thumbnailUrl = c.preview, summary = c.summary,
            )
        }

        override suspend fun streams(installment: Installment): Result<InstallmentContent.Streams> = runCatching {
            if (downloadedOnly()) throw IllegalStateException("Episodes aren't downloaded. Turn off Downloaded only in More to watch.")
            sources.streams(stored.source, installment.key, stored.novel.chapters.firstOrNull { it.path == installment.key }?.memo)
        }

        override fun close() = Unit
    }

    /** An online novel opened for reading or listening. */
    private inner class WebNovelBook(private val key: String, stored: Stored) : Book {
        private val sourceId = SourceId("lnreader:${stored.source}")

        override val entry = Entry(
            sourceId = sourceId,
            key = key,
            kind = MediaKind.NOVEL,
            title = stored.novel.title,
            authors = stored.novel.authors,
            coverUrl = stored.cover?.let { Uri.fromFile(it).toString() } ?: stored.novel.coverUrl,
            description = stored.novel.description,
            genres = stored.novel.genres,
            status = stored.novel.status,
        )

        override val installments: List<Installment> = stored.novel.chapters.mapIndexed { i, c ->
            Installment(
                sourceId = sourceId,
                entryKey = key,
                key = c.path,
                title = c.title.ifBlank { "Chapter ${i + 1}" },
                number = c.number,
                uploadedAtEpochMs = c.releaseTime?.let(ReleaseDates::parse),
                group = c.scanlator,
                sections = listOfNotNull(c.section),
            )
        }

        override suspend fun content(installment: Installment): Result<InstallmentContent.Text> = runCatching {
            if (downloadedOnly() && !withContext(Dispatchers.IO) { isDownloaded(key, installment.key) }) {
                throw IllegalStateException("This chapter isn't downloaded. Turn off Downloaded only in More to fetch it.")
            }
            val html = chapterHtml(key, installment.key)
            val index = installments.indexOfFirst { it.key == installment.key }
            if (index >= 0) prefetch(key, installments.drop(index + 1).take(PREFETCH).map { it.key })
            InstallmentContent.Text(installment.title, withContext(Dispatchers.Default) { HtmlBlocks.parse(html) })
        }

        override suspend fun contentOffline(installment: Installment): InstallmentContent.Text? {
            if (!isDownloaded(key, installment.key)) return null
            return content(installment).getOrNull()
        }

        override fun close() = Unit
    }

    companion object {
        private val TAGS = Regex("<[^>]*>|&nbsp;")
        private const val DOWNLOAD_PAUSE_MS = 700L
        /** Books downloading at once, each from a different source. */
        private const val PARALLEL_DOWNLOADS = 5

        /** Marks a comic chapter's page folder as complete. */
        private const val DONE = ".done"

        /** The file extension for an image, from its first bytes. */
        internal fun imageExtension(bytes: ByteArray): String = when {
            bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
            bytes.size > 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "webp"
            bytes.size > 6 && String(bytes, 0, 3, Charsets.ISO_8859_1) == "GIF" -> "gif"
            bytes.size > 12 && String(bytes, 4, 8, Charsets.ISO_8859_1).let { it == "ftypavif" || it == "ftypavis" } -> "avif"
            bytes.size > 12 && String(bytes, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> "heic"
            else -> "img"
        }
        private const val NOVEL = "novel.json"
        private const val COVER = "cover"

        /** Chapters fetched ahead of the one being read or listened to. */
        private const val PREFETCH = 2

        /** Known chapters keep their place; new ones follow, in the source's order. */
        internal fun merge(old: List<OnlineChapter>, freshList: List<OnlineChapter>): List<OnlineChapter> {
            // A source may list a chapter twice; progress is kept by place, so keep the first.
            val fresh = freshList.distinctBy { it.path }
            if (old.isEmpty()) return fresh
            val m = match(old, fresh)
            val taken = m.values.toHashSet()
            return old.mapIndexed { i, c -> m[i]?.let { fresh[it] } ?: c } + fresh.filterIndexed { i, _ -> i !in taken }
        }

        /**
         * Which chapter of [fresh] each one of [old] is (old index → fresh index). By address first;
         * some sources put a token or a time in it that changes on every fetch, so the ones left
         * are matched by part and number, then by part and title, as Mihon keeps read chapters
         * whose address changed. A number or title only counts when it is one chapter's alone.
         */
        internal fun match(old: List<OnlineChapter>, fresh: List<OnlineChapter>): Map<Int, Int> {
            val moves = HashMap<Int, Int>()
            val at = HashMap<String, Int>()
            fresh.forEachIndexed { i, c -> at.putIfAbsent(c.path, i) }
            old.forEachIndexed { i, c -> at[c.path]?.let { moves[i] = it } }
            if (moves.size == old.size) return moves
            fun pass(keyOf: (OnlineChapter) -> Any?) {
                val taken = moves.values.toHashSet()
                fun unique(list: List<OnlineChapter>, skip: (Int) -> Boolean): Map<Any, Int> =
                    list.withIndex().filterNot { skip(it.index) }
                        .mapNotNull { (i, c) -> keyOf(c)?.let { it to i } }
                        .groupBy({ it.first }, { it.second })
                        .filterValues { it.size == 1 }.mapValues { it.value.single() }
                val left = unique(old) { it in moves }
                val right = unique(fresh) { it in taken }
                for ((k, i) in left) right[k]?.let { moves[i] = it }
            }
            pass { c -> c.number?.takeIf { it >= 0 }?.let { Triple(c.section, it, c.scanlator) } }
            pass { c -> c.title.trim().lowercase().takeIf { it.isNotEmpty() }?.let { c.section to it } }
            return moves
        }

        /** The folder (under `files/web`) an online book's details and cover are kept in. */
        fun folderName(key: String) = sha1(key)

        private fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun JSONArray?.strings(): List<String> =
            (0 until (this?.length() ?: 0)).mapNotNull { this!!.optString(it).takeIf(String::isNotBlank) }
    }
}
