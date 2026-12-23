package com.msy.sylph.feature.browse

import com.msy.sylph.core.data.OnlineChapter
import com.msy.sylph.core.data.OnlineNovel
import com.msy.sylph.core.data.OnlineNovels
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.SubtitleTrack
import com.msy.sylph.source.tachiyomi.AnimeCatalogueAdapter
import com.msy.sylph.source.tachiyomi.EpisodeChapter
import com.msy.sylph.source.tachiyomi.ExtensionFlavor
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Page
import com.msy.sylph.source.tachiyomi.ScriptSource
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Page as SourcePage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import org.json.JSONObject

/**
 * Mihon sources as the library sees online sources: a series' details and chapters (oldest
 * first), a chapter's pages, covers fetched the way the source needs. Library keys name them
 * `tachiyomi.<source id>`. Aniyomi's anime sources go through a second one, `aniyomi.<id>`:
 * episodes are chapters, and [streams] finds what plays.
 */
class TachiyomiNovels(private val extensions: TachiyomiExtensions) : OnlineNovels {
    private val anime = extensions.flavor == ExtensionFlavor.ANIYOMI

    /** What this one's library keys start with. */
    val prefix: String = if (anime) ANIME_PREFIX else PREFIX

    fun owns(source: String) = source.startsWith(prefix)

    /** The library key of a source. */
    fun keyOf(id: Long) = "$prefix$id"

    /** A source's id from its library key; null if it isn't one of this one's. */
    fun id(source: String): Long? = source.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.toLongOrNull()

    /** The library key of a series. */
    fun webKey(sourceId: Long, url: String) = com.msy.sylph.core.data.WebKey.of(keyOf(sourceId), url)


    /** What browsing showed of a series (its title and cover), for sources whose details lack them. */
    private val seen = ConcurrentHashMap<String, SManga>()

    fun remember(source: Long, manga: SManga) {
        seen["$source|${manga.url}"] = manga
    }

    suspend fun catalogue(source: String): CatalogueSource {
        if (!extensions.loaded.value) extensions.loaded.first { it }
        val id = id(source) ?: throw IOException("Not ${extensions.flavor.article} source: $source")
        return extensions.source(id) ?: throw IOException("This source isn't installed. Install its extension in Browse › Extensions.")
    }

    /**
     * The series' details and chapters (the chapters newest first, as sources give them).
     * [memo]: what the source kept with the series last time.
     */
    suspend fun details(source: String, path: String, memo: String? = null): Pair<SManga, List<SChapter>> = withContext(Dispatchers.IO) {
        val s = catalogue(source)
        val known = seen["${id(source)}|$path"]
        val manga = SManga.create().apply {
            url = path
            title = known?.let { runCatching { it.title }.getOrNull() } ?: ""
            thumbnail_url = known?.thumbnail_url
            // Current extensions keep what they need (ids, tokens) in memo, and want it back.
            (jsonObject(memo) ?: known?.memo)?.let { this.memo = it }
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
            this.memo = details.memo.takeIf { it.isNotEmpty() } ?: manga.memo
        }
        merged to update.chapters()
    }

    override suspend fun novel(source: String, path: String, memo: String?): OnlineNovel {
        val (manga, chapters) = details(source, path, memo)
        return OnlineNovel(
            title = manga.title,
            authors = listOfNotNull(manga.author, manga.artist).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            coverUrl = manga.thumbnail_url,
            description = manga.description,
            genres = manga.genres,
            status = statusOf(manga.status),
            memo = manga.memo.takeIf { it.isNotEmpty() }?.toString(),
            // Sources list the newest chapter first; the library reads oldest first.
            chapters = chapters.asReversed().map { c ->
                OnlineChapter(
                    path = c.url,
                    // The scanlator shows (and filters) apart, as in TachiyomiSY.
                    title = c.name.trim().ifBlank { "Chapter" },
                    scanlator = c.scanlator?.trim()?.takeIf { it.isNotBlank() },
                    number = c.chapter_number.takeIf { it >= 0 },
                    releaseTime = c.date_upload.takeIf { it > 0 }?.toString(),
                    memo = c.memo.takeIf { it.isNotEmpty() }?.toString(),
                    section = (c as? EpisodeChapter)?.season,
                    preview = (c as? EpisodeChapter)?.preview,
                    summary = (c as? EpisodeChapter)?.summary,
                )
            },
        )
    }

    override suspend fun chapter(source: String, path: String): String = throw UnsupportedOperationException("Comics have pages, not text")

    override suspend fun pages(source: String, path: String, memo: String?): List<Page> = withContext(Dispatchers.IO) {
        val s = catalogue(source)
        val chapter = SChapter.create().apply {
            url = path
            name = ""
            jsonObject(memo)?.let { this.memo = it }
        }
        s.getPageList(chapter).mapIndexed { i, p ->
            val link = JSONObject().put("s", source).put("i", p.index).put("u", p.url).apply { p.imageUrl?.let { put("m", it) } }
            Page(i, IMAGE + link)
        }
    }

    /** The picture of a page from [pages], fetched by its source (headers, cookies, image address lookups). */
    suspend fun image(address: String): ByteArray = withContext(Dispatchers.IO) {
        val link = JSONObject(address.removePrefix(IMAGE))
        val source = catalogue(link.getString("s"))
        if (source is ScriptSource) return@withContext source.image(link.optString("m").ifEmpty { link.optString("u") })
        val s = source as? HttpSource ?: throw IOException("This source can't show pages")
        val page = SourcePage(link.optInt("i"), link.optString("u"), link.optString("m").ifEmpty { null })
        if (page.imageUrl.isNullOrBlank()) page.imageUrl = s.getImageUrl(page)
        s.getImage(page).use { r -> r.body.bytes() }
    }

    override suspend fun pageImage(source: String, page: Page): ByteArray = image(page.imageUrl)

    override suspend fun cover(source: String, url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            // A series restored before its extension is installed still gets its cover, fetched plainly.
            val s = runCatching { catalogue(source) }.getOrNull()
            if (s is ScriptSource) return@runCatching s.image(url)
            val request = (s as? HttpSource)?.let { GET(url, it.headers) } ?: Request.Builder().url(url).build()
            val client = (s as? HttpSource)?.client ?: extensions.network.client
            client.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.bytes() else null }
        }.getOrNull()
    }

    override fun sourceName(source: String): String? = id(source)?.let { extensions.source(it)?.name }

    /** The source's site, for its WebView (Cloudflare checks, sign-ins). */
    fun siteUrl(id: Long): String? = when (val s = extensions.source(id)) {
        is HttpSource -> s.baseUrl.takeIf { it.startsWith("http") }
        is ScriptSource -> s.siteUrl
        else -> null
    }

    /** The source's extension logo. */
    fun iconUrl(source: String): String? = id(source)?.let(extensions::iconUrlFor)

    override fun sourceIcon(source: String): String? = iconUrl(source)

    override fun sourceLanguage(source: String): String? = id(source)?.let { extensions.source(it)?.language }?.takeIf { it.isNotBlank() && it != "mul" && it != "und" }

    override suspend fun webUrl(source: String, path: String, isNovel: Boolean): String? {
        val source0 = catalogue(source)
        if (source0 is ScriptSource) return runCatching { source0.webUrl(path, isNovel) }.getOrNull()
        val s = source0 as? HttpSource ?: return null
        return runCatching {
            if (isNovel) s.getMangaUrl(SManga.create().apply { url = path; title = "" })
            else s.getChapterUrl(SChapter.create().apply { url = path; name = "" })
        }.getOrNull()
    }

    override fun kindOf(source: String): MediaKind = if (anime) MediaKind.ANIME else MediaKind.MANGA

    /** What plays for an episode: its source's videos, the preferred first, each with its subtitles. */
    override suspend fun streams(source: String, path: String, memo: String?): InstallmentContent.Streams = withContext(Dispatchers.IO) {
        val s = catalogue(source) as? AnimeCatalogueAdapter ?: throw IOException("This source has no videos")
        val videos = s.videos(path, jsonObject(memo))
        InstallmentContent.Streams(
            videos.map { v ->
                Stream(
                    url = v.url,
                    label = v.title,
                    quality = v.resolution,
                    mimeType = when {
                        "m3u8" in v.url.lowercase() -> "application/x-mpegURL"
                        ".mpd" in v.url.lowercase() -> "application/dash+xml"
                        else -> null
                    },
                    headers = v.headers,
                    subtitles = v.subtitles.map { (url, lang) -> SubtitleTrack(url, lang, lang) },
                    audio = v.audio.map { (url, lang) -> com.msy.sylph.core.model.AudioTrack(url, lang, lang) },
                    chapters = v.chapters,
                )
            },
        )
    }

    companion object {
        const val PREFIX = "tachiyomi."

        /** Aniyomi's anime sources' library keys. */
        const val ANIME_PREFIX = "aniyomi."

        /** A kept memo as the JSON object extensions use; null if there is none (or it is broken). */
        internal fun jsonObject(memo: String?): JsonObject? =
            memo?.takeIf { it.isNotBlank() }?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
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

/** LNReader novels, Mihon comics and Aniyomi anime behind one interface, by the source's name. */
class OnlineSources(private val lnreader: OnlineNovels, private val tachiyomi: OnlineNovels, private val aniyomi: OnlineNovels? = null) : OnlineNovels {
    private fun of(source: String) = when {
        source.startsWith(TachiyomiNovels.PREFIX) -> tachiyomi
        aniyomi != null && source.startsWith(TachiyomiNovels.ANIME_PREFIX) -> aniyomi
        else -> lnreader
    }

    override suspend fun novel(source: String, path: String, memo: String?) = of(source).novel(source, path, memo)
    override suspend fun chapter(source: String, path: String) = of(source).chapter(source, path)
    override suspend fun cover(source: String, url: String) = of(source).cover(source, url)
    override fun sourceName(source: String) = of(source).sourceName(source)
    override fun sourceLanguage(source: String) = of(source).sourceLanguage(source)
    override fun sourceIcon(source: String) = of(source).sourceIcon(source)
    override suspend fun webUrl(source: String, path: String, isNovel: Boolean) = of(source).webUrl(source, path, isNovel)
    override fun kindOf(source: String) = of(source).kindOf(source)
    override suspend fun pages(source: String, path: String, memo: String?) = of(source).pages(source, path, memo)
    override suspend fun pageImage(source: String, page: Page) = of(source).pageImage(source, page)
    override suspend fun streams(source: String, path: String, memo: String?) = of(source).streams(source, path, memo)
}
