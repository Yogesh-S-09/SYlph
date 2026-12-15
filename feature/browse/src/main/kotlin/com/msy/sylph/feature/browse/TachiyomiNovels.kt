package com.msy.sylph.feature.browse

import com.msy.sylph.core.data.OnlineChapter
import com.msy.sylph.core.data.OnlineNovel
import com.msy.sylph.core.data.OnlineNovels
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Page
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import eu.kanade.tachiyomi.source.model.Page as SourcePage

/**
 * Mihon sources as the library sees online sources: a series' details and chapters (oldest
 * first), a chapter's pages, covers fetched the way the source needs. Library keys name them
 * `tachiyomi.<source id>`.
 */
class TachiyomiNovels(private val extensions: TachiyomiExtensions) : OnlineNovels {

    /** What browsing showed of a series (its title and cover), for sources whose details lack them. */
    private val seen = ConcurrentHashMap<String, SManga>()

    fun remember(source: Long, manga: SManga) {
        seen["$source|${manga.url}"] = manga
    }

    suspend fun catalogue(source: String): CatalogueSource {
        if (!extensions.loaded.value) extensions.loaded.first { it }
        val id = idOf(source) ?: throw IOException("Not a Mihon source: $source")
        return extensions.source(id) ?: throw IOException("This source isn't installed. Install its extension in Browse › Extensions.")
    }

    /** The series' details and chapters (the chapters newest first, as sources give them). */
    suspend fun details(source: String, path: String): Pair<SManga, List<SChapter>> = withContext(Dispatchers.IO) {
        val s = catalogue(source)
        val known = seen["${idOf(source)}|$path"]
        val manga = SManga.create().apply {
            url = path
            title = known?.let { runCatching { it.title }.getOrNull() } ?: ""
            thumbnail_url = known?.thumbnail_url
        }
        val update = s.getMangaUpdate(manga, emptyList(), fetchDetails = true, fetchChapters = true)
        val details = update.manga()
        val title = runCatching { details.title }.getOrNull()?.takeIf { it.isNotBlank() } ?: manga.title
        val merged = SManga.create().apply {
            url = path
            this.title = title
            author = details.author
            artist = details.artist
            description = details.description
            genres = details.genres
            status = details.status
            thumbnail_url = details.thumbnail_url ?: manga.thumbnail_url
            update_strategy = details.update_strategy
            initialized = true
        }
        merged to update.chapters()
    }

    override suspend fun novel(source: String, path: String): OnlineNovel {
        val (manga, chapters) = details(source, path)
        return OnlineNovel(
            title = manga.title,
            authors = listOfNotNull(manga.author, manga.artist).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            coverUrl = manga.thumbnail_url,
            description = manga.description,
            genres = manga.genres,
            status = statusOf(manga.status),
            // Sources list the newest chapter first; the library reads oldest first.
            chapters = chapters.asReversed().map { c ->
                OnlineChapter(
                    path = c.url,
                    title = listOfNotNull(c.name.takeIf { it.isNotBlank() }, c.scanlator?.takeIf { it.isNotBlank() }?.let { "($it)" }).joinToString(" ").ifBlank { "Chapter" },
                    number = c.chapter_number.takeIf { it >= 0 },
                    releaseTime = c.date_upload.takeIf { it > 0 }?.toString(),
                )
            },
        )
    }

    override suspend fun chapter(source: String, path: String): String = throw UnsupportedOperationException("Comics have pages, not text")

    override suspend fun pages(source: String, path: String): List<Page> = withContext(Dispatchers.IO) {
        val s = catalogue(source)
        val chapter = SChapter.create().apply {
            url = path
            name = ""
        }
        s.getPageList(chapter).mapIndexed { i, p ->
            val link = JSONObject().put("s", source).put("i", p.index).put("u", p.url).apply { p.imageUrl?.let { put("m", it) } }
            Page(i, IMAGE + link)
        }
    }

    /** The picture of a page from [pages], fetched by its source (headers, cookies, image address lookups). */
    suspend fun image(address: String): ByteArray = withContext(Dispatchers.IO) {
        val link = JSONObject(address.removePrefix(IMAGE))
        val s = catalogue(link.getString("s")) as? HttpSource ?: throw IOException("This source can't show pages")
        val page = SourcePage(link.optInt("i"), link.optString("u"), link.optString("m").ifEmpty { null })
        if (page.imageUrl.isNullOrBlank()) page.imageUrl = s.getImageUrl(page)
        s.getImage(page).use { r -> r.body.bytes() }
    }

    override suspend fun cover(source: String, url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val s = catalogue(source)
            val request = (s as? HttpSource)?.let { GET(url, it.headers) } ?: Request.Builder().url(url).build()
            val client = (s as? HttpSource)?.client ?: extensions.network.client
            client.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.bytes() else null }
        }.getOrNull()
    }

    override fun sourceName(source: String): String? = idOf(source)?.let { extensions.source(it)?.name }

    override fun sourceLanguage(source: String): String? = idOf(source)?.let { extensions.source(it)?.language }?.takeIf { it.isNotBlank() && it != "mul" && it != "und" }

    override suspend fun webUrl(source: String, path: String, isNovel: Boolean): String? {
        val s = catalogue(source) as? HttpSource ?: return null
        return runCatching {
            if (isNovel) s.getMangaUrl(SManga.create().apply { url = path; title = "" })
            else s.getChapterUrl(SChapter.create().apply { url = path; name = "" })
        }.getOrNull()
    }

    override fun kindOf(source: String): MediaKind = MediaKind.MANGA

    companion object {
        const val PREFIX = "tachiyomi."
        const val IMAGE = "tachiyomi:"

        fun sourceKey(id: Long) = "$PREFIX$id"

        fun idOf(source: String): Long? = source.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull()

        fun statusOf(status: Int): EntryStatus = when (status) {
            SManga.ONGOING -> EntryStatus.ONGOING
            SManga.COMPLETED, SManga.PUBLISHING_FINISHED -> EntryStatus.COMPLETED
            SManga.ON_HIATUS -> EntryStatus.HIATUS
            SManga.CANCELLED -> EntryStatus.CANCELLED
            else -> EntryStatus.UNKNOWN
        }
    }
}

/** LNReader novels and Mihon comics behind one interface, by the source's name. */
class OnlineSources(private val lnreader: OnlineNovels, private val tachiyomi: OnlineNovels) : OnlineNovels {
    private fun of(source: String) = if (source.startsWith(TachiyomiNovels.PREFIX)) tachiyomi else lnreader

    override suspend fun novel(source: String, path: String) = of(source).novel(source, path)
    override suspend fun chapter(source: String, path: String) = of(source).chapter(source, path)
    override suspend fun cover(source: String, url: String) = of(source).cover(source, url)
    override fun sourceName(source: String) = of(source).sourceName(source)
    override fun sourceLanguage(source: String) = of(source).sourceLanguage(source)
    override suspend fun webUrl(source: String, path: String, isNovel: Boolean) = of(source).webUrl(source, path, isNovel)
    override fun kindOf(source: String) = of(source).kindOf(source)
    override suspend fun pages(source: String, path: String) = of(source).pages(source, path)
}
