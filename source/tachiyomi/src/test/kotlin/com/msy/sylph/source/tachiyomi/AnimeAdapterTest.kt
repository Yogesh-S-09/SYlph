package com.msy.sylph.source.tachiyomi

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SAnimeEpisodeUpdate
import eu.kanade.tachiyomi.animesource.model.SAnimeSeasonUpdate
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import rx.Observable

class AnimeAdapterTest {
    private class Genre(name: String) : AnimeFilter.CheckBox(name)
    private class Genres : AnimeFilter.Group<Genre>("Genres", listOf(Genre("Action"), Genre("Drama")))
    private class Kind : AnimeFilter.Select<String>("Type", arrayOf("TV", "Movie"))
    private class Order : AnimeFilter.Sort("Order", arrayOf("Name", "Date"))

    /** A source that remembers the filters it was searched with. */
    private class FakeSource : AnimeCatalogueSource {
        override val id = 7L
        override val name = "Fake"
        override val lang = "en"
        override val supportsLatest = true
        var searched: AnimeFilterList? = null

        @Deprecated("Use the suspend API instead")
        override fun fetchPopularAnime(page: Int): Observable<AnimesPage> = throw UnsupportedOperationException()

        @Deprecated("Use the suspend API instead")
        override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> = throw UnsupportedOperationException()

        @Deprecated("Use the suspend API instead")
        override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> = throw UnsupportedOperationException()

        override fun getFilterList() = AnimeFilterList(AnimeFilter.Header("Pick"), Kind(), Genres(), Order())

        private fun anime(url: String, type: FetchType = FetchType.Episodes) = SAnime.create().apply {
            this.url = url
            title = "Show $url"
            thumbnail_url = "https://img/$url"
            fetch_type = type
        }

        override suspend fun getPopularAnime(page: Int) = AnimesPage(listOf(anime("/a"), anime("/s", FetchType.Seasons)), hasNextPage = true)

        override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
            searched = filters
            return AnimesPage(emptyList(), false)
        }

        override suspend fun getAnimeEpisodeUpdate(anime: SAnime, episodes: List<SEpisode>, fetchDetails: Boolean, fetchEpisodes: Boolean): SAnimeEpisodeUpdate {
            val details = SAnime.create().apply {
                url = anime.url
                title = ""
                description = "About ${anime.url}"
                fetch_type = if (anime.url == "/s") FetchType.Seasons else FetchType.Episodes
            }
            val list = if (!fetchEpisodes) emptyList() else (2 downTo 1).map { n ->
                SEpisode.create().apply {
                    url = "${anime.url}/ep$n"
                    name = "Episode $n"
                    episode_number = n.toFloat()
                    fillermark = n == 2 && anime.url == "/a"
                }
            }
            return SAnimeEpisodeUpdate(details, list)
        }

        override suspend fun getAnimeSeasonUpdate(anime: SAnime, seasons: List<SAnime>, fetchDetails: Boolean, fetchSeasons: Boolean) =
            SAnimeSeasonUpdate(
                anime,
                listOf(2.0, 1.0).map { n -> SAnime.create().apply { url = "/s$n"; title = "Season ${n.toInt()}"; season_number = n } },
            )

        @Deprecated("Use the hoster version instead")
        override suspend fun getVideoList(episode: SEpisode): List<Video> = listOf(
            Video(videoUrl = "https://v/${episode.url}/720.m3u8", videoTitle = "720p", resolution = 720),
            Video(videoUrl = "https://v/${episode.url}/1080.m3u8", videoTitle = "1080p", resolution = 1080, preferred = true, subtitleTracks = listOf(Track("https://s/en.vtt", "English"))),
        )
    }

    @Test
    fun listsAndDetails() = runBlocking {
        val adapter = AnimeCatalogueAdapter.of(FakeSource())
        val page = adapter.getPopularManga(1)
        assertEquals(listOf("/a", "/s"), page.mangas.map { it.url })
        assertTrue(page.hasNextPage)
        val update = adapter.getMangaUpdate(SManga.create().apply { url = "/a"; title = "Show /a"; thumbnail_url = "https://img/a" }, emptyList(), true, true)
        // Details without a title keep the list's.
        assertEquals("Show /a", update.manga().title)
        assertEquals("About /a", update.manga().description)
        assertEquals(listOf("Episode 2 (filler)", "Episode 1"), update.chapters().map { it.name })
        assertEquals(2f, update.chapters().first().chapter_number)
    }

    @Test
    fun seasonsBecomeOneEpisodeList() = runBlocking {
        val adapter = AnimeCatalogueAdapter.of(FakeSource())
        adapter.getPopularManga(1)
        val update = adapter.getMangaUpdate(SManga.create().apply { url = "/s"; title = "Show /s" }, emptyList(), true, true)
        // Newest first, as sources give chapters: season 2's episodes, then season 1's.
        assertEquals(
            listOf("Season 2 · Episode 2", "Season 2 · Episode 1", "Season 1 · Episode 2", "Season 1 · Episode 1"),
            update.chapters().map { it.name },
        )
        assertEquals("/s2.0/ep2", update.chapters().first().url)
    }

    @Test
    fun filtersPassBack() = runBlocking {
        val source = FakeSource()
        val adapter = AnimeCatalogueAdapter.of(source)
        val filters: FilterList = adapter.getFilterList()
        assertTrue(filters[0] is Filter.Header)
        (filters[1] as Filter.Select<*>).state = 1
        @Suppress("UNCHECKED_CAST")
        val genres = (filters[2] as Filter.Group<Any?>).state
        (genres[1] as Filter.CheckBox).state = true
        (filters[3] as Filter.Sort).state = Filter.Sort.Selection(1, false)
        adapter.getSearchManga(1, "q", filters)
        val sent = source.searched!!
        assertEquals(1, (sent[1] as AnimeFilter.Select<*>).state)
        assertEquals(listOf(false, true), (sent[2] as Genres).state.map { it.state })
        assertEquals(AnimeFilter.Sort.Selection(1, false), (sent[3] as AnimeFilter.Sort).state)
    }

    @Test
    fun videosPreferredFirst() = runBlocking {
        val adapter = AnimeCatalogueAdapter.of(FakeSource())
        val videos = adapter.videos("/a/ep1", null)
        assertEquals(listOf("1080p", "720p"), videos.map { it.title })
        assertEquals(listOf("https://s/en.vtt" to "English"), videos.first().subtitles)
    }
}
