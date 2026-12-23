package com.msy.sylph.source.tachiyomi

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.PreferenceScreen as AnimePreferenceScreen
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Request

/** A video an anime source found for an episode, ready to play. */
data class AnimeVideo(
    val url: String,
    val title: String,
    val resolution: Int?,
    val headers: Map<String, String>,
    val subtitles: List<Pair<String, String>>,
    val preferred: Boolean,
    /** Dubs in files of their own: (address, language). */
    val audio: List<Pair<String, String>> = emptyList(),
    /** The opening, ending and other parts the source marks. */
    val chapters: List<com.msy.sylph.core.model.VideoChapter> = emptyList(),
)

/**
 * An Aniyomi source ([AnimeCatalogueSource], extensions-lib 14–17) seen through Mihon's
 * source API, so Browse, the series page, updates and migration work for anime as for comics:
 * anime are series, episodes are chapters, filters are mirrored both ways. Episodes don't have
 * pages; [videos] finds what plays, the way Aniyomi's player does (hosters, then their videos).
 */
open class AnimeCatalogueAdapter internal constructor(val anime: AnimeCatalogueSource) : CatalogueSource, ScriptSource {
    override val id: Long get() = anime.id
    override val name: String get() = anime.name

    @Deprecated("Use the language API instead", replaceWith = ReplaceWith("language"))
    override val lang: String get() = anime.lang
    override val supportsLatest: Boolean get() = anime.supportsLatest

    private val http get() = anime as? AnimeHttpSource

    /** The source's site and the headers its requests carry (null if it isn't a web source). */
    val baseUrl: String? get() = runCatching { http?.baseUrl }.getOrNull()
    val headers: okhttp3.Headers? get() = runCatching { http?.headers }.getOrNull()

    override val imageHeaders: Map<String, String>
        get() = runCatching { http?.headers?.toMultimap()?.mapValues { it.value.joinToString(", ") } }.getOrNull().orEmpty()

    override val siteUrl: String? get() = runCatching { http?.baseUrl }.getOrNull()?.takeIf { it.startsWith("http") }

    override suspend fun image(url: String): ByteArray {
        val s = http
        val client = s?.client ?: throw IOException("$name can't load pictures")
        val request = runCatching { GET(url, s.headers) }.getOrElse { Request.Builder().url(url).build() }
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("The server answered ${r.code} for $url")
            return r.body.bytes()
        }
    }

    override suspend fun webUrl(path: String, isManga: Boolean): String? = runCatching {
        val s = http ?: return null
        if (isManga) s.getAnimeUrl(SAnime.create().apply { url = path; title = "" })
        else s.getEpisodeUrl(SEpisode.create().apply { url = path; name = "" })
    }.getOrNull()

    override fun toString(): String = anime.toString()

    // ------------------------------------------------------------------ lists

    override fun getFilterList(): FilterList = FilterList(anime.getFilterList().map(::mirror))

    override suspend fun getPopularManga(page: Int): MangasPage = anime.getPopularAnime(page).asMangas()

    override suspend fun getLatestUpdates(page: Int): MangasPage = anime.getLatestUpdates(page).asMangas()

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        val list = filters.mapNotNull { (it as? Mirror)?.let { m -> m.sync(); m.anime } }
        val animeFilters = if (list.isEmpty() || list.size != filters.size) anime.getFilterList() else AnimeFilterList(list)
        return anime.getSearchAnime(page, query, animeFilters).asMangas()
    }

    /** What browsing showed of a series (seasons-or-episodes), for its page. */
    private val fetchTypes = ConcurrentHashMap<String, FetchType>()

    private fun AnimesPage.asMangas() = MangasPage(
        animes.map { a ->
            runCatching { a.fetch_type }.getOrNull()?.let { fetchTypes[a.url] = it }
            a.asManga()
        },
        hasNextPage,
    )

    // ------------------------------------------------------------------ a series and its episodes

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val start = manga.asAnime()
        val details = if (fetchDetails) {
            anime.getAnimeEpisodeUpdate(start, emptyList(), fetchDetails = true, fetchEpisodes = false).anime.also { d ->
                // Details may leave out what the list had.
                if (runCatching { d.title }.getOrNull().isNullOrBlank()) d.title = start.title
                if (d.thumbnail_url.isNullOrBlank()) d.thumbnail_url = start.thumbnail_url
                if (runCatching { d.url }.getOrNull().isNullOrBlank()) d.url = start.url
            }
        } else {
            start
        }
        if (!fetchChapters) return SMangaUpdate(details.asManga(), chapters)
        val seasons = (runCatching { details.fetch_type }.getOrNull() ?: fetchTypes[start.url]) == FetchType.Seasons
        val episodes = if (seasons) seasonEpisodes(details) else episodesOf(details, null)
        logInfo("$anime ${start.url}: ${if (seasons) "seasons" else "episodes"}, ${episodes.size} episodes")
        return SMangaUpdate(details.asManga(), episodes)
    }

    private suspend fun episodesOf(a: SAnime, season: String?): List<SChapter> =
        anime.getAnimeEpisodeUpdate(a, emptyList(), fetchDetails = false, fetchEpisodes = true).episodes.map { e ->
            runCatching { http?.prepareNewEpisode(e, a) }
            e.asChapter(season)
        }

    /** A series of seasons: each season's episodes, one list (newest first, as sources give them). */
    private suspend fun seasonEpisodes(a: SAnime): List<SChapter> {
        val seasons = anime.getAnimeSeasonUpdate(a, emptyList(), fetchDetails = false, fetchSeasons = true).seasons
            .also { logInfo("$anime ${a.url}: ${it.size} seasons") }
            .sortedBy { runCatching { it.season_number }.getOrDefault(0.0) }
            .take(MAX_SEASONS)
        val gate = Semaphore(3)
        val lists = coroutineScope {
            seasons.map { s ->
                async {
                    gate.withPermit {
                        val label = runCatching { s.title }.getOrNull()?.takeIf { it.isNotBlank() }
                            ?: runCatching { s.season_number }.getOrNull()?.takeIf { it > 0 }?.let { "Season ${it.toInt()}" }
                        runCatching { episodesOf(s, label) }
                            .onFailure { logWarning("$anime: season ${s.url} failed", it) }
                            .getOrDefault(emptyList())
                    }
                }
            }.awaitAll()
        }
        // Sources list each season's newest first; the seasons come oldest first.
        return lists.asReversed().flatten()
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = throw UnsupportedOperationException("Episodes play as videos")

    // ------------------------------------------------------------------ videos

    private var server: HttpServer? = null

    /**
     * What plays for the episode at [path]: every hoster's videos (as Aniyomi: an extension
     * without hosters gives videos straight away), resolved, the preferred first.
     */
    suspend fun videos(path: String, memo: JsonObject?): List<AnimeVideo> = coroutineScope {
        val episode = SEpisode.create().apply {
            url = path
            name = ""
            memo?.let { this.memo = it }
        }
        val s = http
        val hosters: List<Hoster> = if (s != null && hasHosters(s)) {
            s.run { s.getHosterList(episode).sortHosters() }
        } else if (s != null) {
            s.run { s.getVideoList(episode).sortVideos() }.toHosterList()
        } else {
            @Suppress("DEPRECATION")
            anime.getVideoList(episode).toHosterList()
        }
        val gate = Semaphore(4)
        val found = hosters.map { h ->
            async {
                gate.withPermit {
                    withTimeoutOrNull(HOSTER_TIMEOUT_MS) {
                        runCatching {
                            val list = h.videoList ?: s?.getVideoList(h) ?: emptyList()
                            list.map { v -> h to v }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }
            }
        }.awaitAll().flatten()
        val sorted = if (s != null) {
            val order = s.run { found.map { it.second }.sortVideos() }
            order.mapNotNull { v -> found.firstOrNull { it.second === v } } + found.filter { f -> order.none { it === f.second } }
        } else {
            found
        }
        val resolved = sorted.map { (h, v) ->
            async {
                gate.withPermit {
                    withTimeoutOrNull(HOSTER_TIMEOUT_MS) { runCatching { resolve(s, v) }.getOrNull() }?.let { h to it }
                }
            }
        }.awaitAll().filterNotNull()
        val many = hosters.size > 1
        resolved.filter { (_, v) -> v.videoUrl.isNotBlank() && v.videoUrl != "null" }.map { (h, v) ->
            val title = runCatching { v.videoTitle }.getOrNull().orEmpty().ifBlank { "Video" }
            AnimeVideo(
                url = v.videoUrl,
                title = if (many && h.hosterName.isNotBlank() && h.hosterName != Hoster.NO_HOSTER_LIST && !title.contains(h.hosterName, ignoreCase = true)) "${h.hosterName} · $title" else title,
                resolution = v.resolution,
                headers = (v.headers ?: s?.headers)?.let { hs -> hs.names().associateWith { hs[it].orEmpty() } }.orEmpty(),
                subtitles = v.subtitleTracks.map { it.url to it.lang },
                preferred = v.preferred,
                audio = runCatching { v.audioTracks.map { it.url to it.lang } }.getOrDefault(emptyList()),
                chapters = runCatching { chaptersOf(v.timestamps) }.getOrDefault(emptyList()),
            )
        }.sortedByDescending { it.preferred }
    }

    private fun chaptersOf(marks: List<eu.kanade.tachiyomi.animesource.model.TimeStamp>) = marks
        .filter { it.end > it.start || it.end <= 0 }
        .sortedBy { it.start }
        .map { t ->
            com.msy.sylph.core.model.VideoChapter(
                startMs = (t.start * 1000).toLong(),
                endMs = (t.end * 1000).toLong().takeIf { t.end > t.start },
                title = t.name.ifBlank { t.type.name },
                kind = when (t.type) {
                    eu.kanade.tachiyomi.animesource.model.ChapterType.Opening, eu.kanade.tachiyomi.animesource.model.ChapterType.MixedOp -> com.msy.sylph.core.model.VideoChapter.Kind.OPENING
                    eu.kanade.tachiyomi.animesource.model.ChapterType.Ending -> com.msy.sylph.core.model.VideoChapter.Kind.ENDING
                    eu.kanade.tachiyomi.animesource.model.ChapterType.Recap -> com.msy.sylph.core.model.VideoChapter.Kind.RECAP
                    else -> com.msy.sylph.core.model.VideoChapter.Kind.OTHER
                },
            )
        }

    private suspend fun resolve(s: AnimeHttpSource?, video: Video): Video {
        var v = video
        if (s != null && !v.initialized) v = s.resolveVideo(v) ?: v
        if (s != null && (v.videoUrl.isBlank() || v.videoUrl == "null")) {
            @Suppress("DEPRECATION")
            v = v.copy(videoUrl = s.getVideoUrl(v))
        }
        if (s != null && v.usesHttpServer()) {
            val running = server?.takeIf { it.isRunning() } ?: s.createHttpServer()?.also { it.start(); server = it }
            if (running != null) v = v.copyHttpServer(running.listeningPort)
        }
        return v
    }

    companion object {
        private const val MAX_SEASONS = 40
        private const val HOSTER_TIMEOUT_MS = 30_000L

        fun of(source: AnimeCatalogueSource): AnimeCatalogueAdapter =
            if (source is ConfigurableAnimeSource) ConfigurableAnimeAdapter(source) else AnimeCatalogueAdapter(source)

        /** As Aniyomi: an extension built with hosters (extensions-lib 16) declares their functions. */
        private fun hasHosters(source: AnimeHttpSource): Boolean {
            var current: Class<*>? = source.javaClass
            while (current != null) {
                if (current == ParsedAnimeHttpSource::class.java || current == AnimeHttpSource::class.java || current == AnimeSource::class.java) return false
                if (current.declaredMethods.any { it.name in HOSTER_METHODS }) return true
                current = current.superclass
            }
            return false
        }

        private val HOSTER_METHODS = setOf("getHosterList", "hosterListRequest", "hosterListParse")
    }
}

/** An anime source with settings: they show in Sylph's extension settings, as Mihon's do. */
class ConfigurableAnimeAdapter internal constructor(private val configurable: ConfigurableAnimeSource) :
    AnimeCatalogueAdapter(configurable as AnimeCatalogueSource), ConfigurableSource {
    override fun setupPreferenceScreen(screen: androidx.preference.PreferenceScreen) =
        configurable.setupPreferenceScreen(screen as AnimePreferenceScreen)
}

// ---------------------------------------------------------------------- models

// Not in JVM tests, where android.util.Log is missing.
private fun logInfo(message: String) {
    runCatching { android.util.Log.i("SylphAnime", message) }
}

private fun logWarning(message: String, error: Throwable) {
    runCatching { android.util.Log.w("SylphAnime", message, error) }
}

private fun SAnime.asManga(): SManga {
    val a = this
    return SManga.create().apply {
        url = a.url
        title = runCatching { a.title }.getOrDefault("")
        artist = a.artist
        author = a.author
        description = a.description
        genre = a.genre
        status = a.status
        thumbnail_url = a.thumbnail_url
        update_strategy = if (a.update_strategy == AnimeUpdateStrategy.ONLY_FETCH_ONCE) UpdateStrategy.ONLY_FETCH_ONCE else UpdateStrategy.ALWAYS_UPDATE
        initialized = a.initialized
        runCatching { a.memo }.getOrNull()?.let { memo = it }
    }
}

private fun SManga.asAnime(): SAnime {
    val m = this
    return SAnime.create().apply {
        url = m.url
        title = runCatching { m.title }.getOrDefault("")
        artist = m.artist
        author = m.author
        description = m.description
        genre = m.genre
        status = m.status
        thumbnail_url = m.thumbnail_url
        initialized = m.initialized
        runCatching { m.memo }.getOrNull()?.let { memo = it }
    }
}

/** An episode as a Mihon chapter, with what Aniyomi adds: its season, picture and summary. */
class EpisodeChapter internal constructor(chapter: SChapter) : SChapter by chapter {
    var season: String? = null
    var preview: String? = null
    var summary: String? = null
}

private fun SEpisode.asChapter(season: String?): SChapter {
    val e = this
    return EpisodeChapter(SChapter.create()).apply {
        this.season = season
        preview = runCatching { e.preview_url }.getOrNull()?.takeIf { it.isNotBlank() }
        summary = runCatching { e.summary }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
        url = e.url
        val title = e.name.ifBlank { "Episode" }
        name = (if (season != null && !title.contains(season, ignoreCase = true)) "$season · $title" else title) +
            if (e.fillermark) " (filler)" else ""
        chapter_number = e.episode_number
        date_upload = e.date_upload
        scanlator = e.scanlator
        runCatching { e.memo }.getOrNull()?.let { memo = it }
    }
}

// ---------------------------------------------------------------------- filters

/** A Mihon filter standing for an Aniyomi one; [sync] passes its state back before a search. */
private interface Mirror {
    val anime: AnimeFilter<*>
    fun sync()
}

@Suppress("UNCHECKED_CAST")
private fun mirror(f: AnimeFilter<*>): Filter<*> = when (f) {
    is AnimeFilter.Header -> object : Filter.Header(f.name), Mirror {
        override val anime = f
        override fun sync() = Unit
    }
    is AnimeFilter.Separator -> object : Filter.Separator(f.name), Mirror {
        override val anime = f
        override fun sync() = Unit
    }
    is AnimeFilter.Select<*> -> object : Filter.Select<Any?>(f.name, f.values as Array<Any?>, f.state), Mirror {
        override val anime = f
        override fun sync() {
            f.state = state
        }
    }
    is AnimeFilter.Text -> object : Filter.Text(f.name, f.state), Mirror {
        override val anime = f
        override fun sync() {
            f.state = state
        }
    }
    is AnimeFilter.CheckBox -> object : Filter.CheckBox(f.name, f.state), Mirror {
        override val anime = f
        override fun sync() {
            f.state = state
        }
    }
    is AnimeFilter.TriState -> object : Filter.TriState(f.name, f.state), Mirror {
        override val anime = f
        override fun sync() {
            f.state = state
        }
    }
    is AnimeFilter.Sort -> object : Filter.Sort(f.name, f.values, f.state?.let { Filter.Sort.Selection(it.index, it.ascending) }), Mirror {
        override val anime = f
        override fun sync() {
            f.state = state?.let { AnimeFilter.Sort.Selection(it.index, it.ascending) }
        }
    }
    is AnimeFilter.Group<*> -> {
        val children = f.state.map { c -> if (c is AnimeFilter<*>) mirror(c) else c }
        object : Filter.Group<Any?>(f.name, children), Mirror {
            override val anime = f
            override fun sync() {
                state.forEach { (it as? Mirror)?.sync() }
            }
        }
    }
}
