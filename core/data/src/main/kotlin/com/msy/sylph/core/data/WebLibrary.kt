package com.msy.sylph.core.data

import android.net.Uri
import com.msy.sylph.core.model.Book
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.PageBook
import com.msy.sylph.core.model.Page
import com.msy.sylph.core.model.SourceId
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What the library needs from online sources; the app implements it with the installed plugins. */
interface OnlineNovels {
    /** The novel's details and its whole chapter list, from the source now. */
    suspend fun novel(source: String, path: String): OnlineNovel

    /** A chapter's text as HTML. */
    suspend fun chapter(source: String, path: String): String

    /** The cover image at [url], fetched the way the source needs (its headers). */
    suspend fun cover(source: String, url: String): ByteArray?

    /** The source's name, if it is installed. */
    fun sourceName(source: String): String?

    /** The source's language code ("en"), if it is installed and says. */
    fun sourceLanguage(source: String): String? = null

    /** The web page of a novel or chapter, to open in a browser. */
    suspend fun webUrl(source: String, path: String, isNovel: Boolean): String?

    /** What the source's entries are: novels (text chapters) unless it says. */
    fun kindOf(source: String): MediaKind = MediaKind.NOVEL

    /** A comic chapter's pages (sources whose [kindOf] is MANGA). */
    suspend fun pages(source: String, path: String): List<Page> = throw UnsupportedOperationException("$source has no pages")
}

data class OnlineNovel(
    val title: String,
    val authors: List<String> = emptyList(),
    val coverUrl: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val status: EntryStatus = EntryStatus.UNKNOWN,
    val chapters: List<OnlineChapter> = emptyList(),
)

data class OnlineChapter(
    val path: String,
    val title: String,
    val number: Float? = null,
    val releaseTime: String? = null,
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

    data class DownloadProgress(val done: Int, val total: Int)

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
            missing.associateWith { key -> chaptersFolder(key).list()?.count { it.endsWith(".html") } ?: 0 }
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
     * many chapters were new.
     */
    suspend fun save(key: String, novel: OnlineNovel): Pair<Stored, Int> = lockFor(key).withLock {
        val (source, path) = WebKey.parse(key) ?: error("Not an online novel: $key")
        withContext(Dispatchers.IO) {
            val dir = folder(key).apply { mkdirs() }
            val old = read(key)
            val merged = merge(old?.novel?.chapters.orEmpty(), novel.chapters)
            val added = if (old == null) 0 else merged.size - old.novel.chapters.size
            val coverFile = File(dir, COVER)
            val oldCoverUrl = old?.novel?.coverUrl
            if (novel.coverUrl != null && (!coverFile.exists() || novel.coverUrl != oldCoverUrl)) {
                runCatching { sources.cover(source, novel.coverUrl) }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { bytes -> coverFile.writeBytes(bytes) }
            }
            val stored = Stored(source, path, novel.copy(chapters = merged), coverFile.takeIf { it.exists() }, System.currentTimeMillis())
            write(dir, stored)
            stored to added.coerceAtLeast(0)
        }
    }

    /** The novel's details from the source again; returns how many chapters are new. */
    suspend fun refresh(key: String): Pair<Stored, Int> {
        val (source, path) = WebKey.parse(key) ?: error("Not an online novel: $key")
        return save(key, sources.novel(source, path))
    }

    suspend fun stored(key: String): Stored? = withContext(Dispatchers.IO) { read(key) }

    /** Opens the novel, fetching its details first if they aren't kept (a restored library). */
    suspend fun open(key: String): Book {
        val stored = stored(key) ?: refresh(key).first
        return if (sources.kindOf(stored.source) == MediaKind.MANGA) WebPagesBook(key, stored) else WebNovelBook(key, stored)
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

    fun isDownloaded(key: String, chapterPath: String) = chapterFile(key, chapterPath).exists()

    /**
     * Fetches the chapters [indices] that aren't on the device yet, one after another, in the
     * background (leaving the screen doesn't stop it). One download per novel at a time.
     */
    fun download(key: String, indices: Collection<Int>) {
        if (downloadJobs[key]?.isActive == true) return
        downloadJobs[key] = scope.launch(Dispatchers.IO) {
            var done = 0
            val result = try {
                val chapters = read(key)?.novel?.chapters ?: error("This novel's chapters aren't known yet")
                val wanted = indices.toSortedSet().mapNotNull { chapters.getOrNull(it) }.filterNot { isDownloaded(key, it.path) }
                _downloads.update { it + (key to DownloadProgress(0, wanted.size)) }
                for ((i, chapter) in wanted.withIndex()) {
                    // Gently: sites block readers that fetch too fast.
                    if (i > 0) delay(DOWNLOAD_PAUSE_MS)
                    chapterHtml(key, chapter.path)
                    done++
                    _downloads.update { it + (key to DownloadProgress(done, wanted.size)) }
                }
                Result.success(done)
            } catch (e: CancellationException) {
                null
            } catch (e: Exception) {
                Result.failure(e)
            }
            _downloads.update { it - key }
            downloadJobs.remove(key)
            if (result != null) _downloadResults.tryEmit(key to result)
        }
    }

    fun cancelDownload(key: String) {
        downloadJobs.remove(key)?.cancel()
        _downloads.update { it - key }
    }

    /** Indexes of the chapters kept on the device. */
    suspend fun downloaded(key: String): Set<Int> = withContext(Dispatchers.IO) {
        val names = chaptersFolder(key).list()?.toHashSet() ?: return@withContext emptySet()
        val chapters = read(key)?.novel?.chapters ?: return@withContext emptySet()
        chapters.indices.filterTo(HashSet()) { sha1(chapters[it].path) + ".html" in names }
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

    /** What the entry is (by its source): a novel, or a comic read page by page. */
    fun kindOf(key: String): MediaKind = WebKey.parse(key)?.let { sources.kindOf(it.first) } ?: MediaKind.NOVEL

    /** The novel's page on its site. */
    suspend fun webUrl(key: String): String? {
        val (source, path) = WebKey.parse(key) ?: return null
        return sources.webUrl(source, path, isNovel = true)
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
                    chapters = (0 until chapters.length()).mapNotNull { i ->
                        val c = chapters.optJSONObject(i) ?: return@mapNotNull null
                        OnlineChapter(
                            path = c.optString("path").takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                            title = c.optString("title"),
                            number = c.optDouble("number").takeIf { !it.isNaN() }?.toFloat(),
                            releaseTime = c.optString("released").takeIf { it.isNotBlank() },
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
            .put("chapters", JSONArray(s.novel.chapters.map { c ->
                JSONObject().put("path", c.path).put("title", c.title)
                    .apply {
                        c.number?.let { put("number", it.toDouble()) }
                        c.releaseTime?.let { put("released", it) }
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
            Installment(sourceId, key, c.path, c.title.ifBlank { "Chapter ${i + 1}" }, number = c.number)
        }

        override suspend fun pages(installment: Installment): Result<InstallmentContent.Pages> = runCatching {
            if (downloadedOnly()) throw IllegalStateException("Comic chapters from sources aren't kept offline yet. Turn off Downloaded only in More to read it.")
            InstallmentContent.Pages(sources.pages(stored.source, installment.key))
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
        private const val NOVEL = "novel.json"
        private const val COVER = "cover"

        /** Chapters fetched ahead of the one being read or listened to. */
        private const val PREFETCH = 2

        /** Known chapters keep their place; new ones follow, in the source's order. */
        internal fun merge(old: List<OnlineChapter>, fresh: List<OnlineChapter>): List<OnlineChapter> {
            if (old.isEmpty()) return fresh
            val byPath = fresh.associateBy { it.path }
            val known = old.mapTo(HashSet()) { it.path }
            return old.map { byPath[it.path] ?: it } + fresh.filter { it.path !in known }
        }

        private fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun JSONArray?.strings(): List<String> =
            (0 until (this?.length() ?: 0)).mapNotNull { this!!.optString(it).takeIf(String::isNotBlank) }
    }
}
