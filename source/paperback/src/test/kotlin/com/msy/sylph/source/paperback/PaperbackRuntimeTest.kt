package com.msy.sylph.source.paperback

import com.msy.sylph.source.lnreader.KeyValueStore
import com.msy.sylph.source.lnreader.PluginRuntime
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PaperbackRuntimeTest {
    private class MemoryStore : KeyValueStore {
        val map = LinkedHashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun set(key: String, value: String) {
            map[key] = value
        }
        override fun delete(key: String) {
            map.remove(key)
        }
        override fun keys() = map.keys.toList()
        override fun clear() = map.clear()
    }

    private val runtime = PaperbackRuntime(PluginRuntime(OkHttpClient(), userAgent = { "SylphTest" }))

    // Shaped like the real bundles: an esbuild IIFE, then `this.Sources = _Sources`.
    private val bundle = """
        "use strict";
        var _Sources = (() => {
          const TestInfo = { version: '1.2.3', name: 'Test Source', icon: 'icon.png', author: 'me', description: 'd',
            contentRating: 'MATURE', websiteBaseURL: 'https://example.org', intents: 5, sourceTags: [{ text: 'Buggy' }] };
          class Test {
            constructor(cheerio) {
              this.cheerio = cheerio;
              this.stateManager = App.createSourceStateManager();
              this.requestManager = App.createRequestManager({
                requestsPerSecond: 3,
                interceptor: {
                  interceptRequest: async (r) => { r.headers = { ...(r.headers ?? {}), referer: 'https://example.org/' }; return r; },
                  interceptResponse: async (r) => r,
                },
              });
            }
            async getHomePageSections(cb) {
              cb(App.createHomeSection({ id: 'popular', title: 'Popular', containsMoreItems: true, type: 'singleRowNormal' }));
              cb(App.createHomeSection({ id: 'popular', title: 'Popular', containsMoreItems: true, type: 'singleRowNormal',
                items: [App.createPartialSourceManga({ mangaId: 'm1', title: 'One', image: 'https://example.org/1.jpg' })] }));
              cb(App.createHomeSection({ id: 'latest', title: 'Latest', containsMoreItems: false,
                items: [App.createPartialSourceManga({ mangaId: 'm2', title: 'Two', image: 'https://example.org/2.jpg', subtitle: 'Ch. 9' })] }));
            }
            async getViewMoreItems(id, metadata) {
              const page = metadata?.page ?? 1;
              return App.createPagedResults({ results: [App.createPartialSourceManga({ mangaId: id + page, title: 'P' + page })],
                metadata: page < 2 ? { page: page + 1 } : undefined });
            }
            async getSearchResults(query, metadata) {
              await this.stateManager.store('last', { title: query.title });
              return App.createPagedResults({ results: [App.createPartialSourceManga({ mangaId: 'q', title: query.title + '|' + query.includedTags.map(t => t.id).join(',') })] });
            }
            async getSearchTags() {
              return [App.createTagSection({ id: 'genres', label: 'Genres', tags: [App.createTag({ id: 'action', label: 'Action' })] })];
            }
            async getMangaDetails(id) {
              return App.createSourceManga({ id, mangaInfo: App.createMangaInfo({ titles: ['Title ' + id, 'Alt'], image: 'img', author: 'A', artist: 'B',
                desc: 'Desc', status: 'Ongoing', hentai: false, tags: [App.createTagSection({ id: '0', label: 'genres', tags: [App.createTag({ id: 'x', label: 'Drama' })] })] }) });
            }
            async getChapters(id) {
              return [App.createChapter({ id: 'c2', chapNum: 2, name: 'Second', time: new Date(1700000000000), langCode: 'en', group: 'G' }),
                      App.createChapter({ id: 'c1', chapNum: 1, time: new Date('nope') })];
            }
            async getChapterDetails(mangaId, chapterId) {
              return App.createChapterDetails({ id: chapterId, mangaId, pages: ['https://example.org/' + chapterId + '/1.jpg'] });
            }
            getMangaShareUrl(id) { return 'https://example.org/manga/' + id; }
          }
          return { Test, TestInfo };
        })();
        this.Sources = _Sources; if (typeof exports === 'object' && typeof module !== 'undefined') {module.exports.Sources = this.Sources;}
    """.trimIndent()

    @Test
    fun runsASourceThroughTheShim() = runBlocking {
        val state = MemoryStore()
        val s = runtime.load(bundle, state, "Test")
        try {
            assertEquals("Test", s.info.id)
            assertEquals("Test Source", s.info.name)
            assertEquals(5, s.info.intents)
            assertEquals(listOf("Buggy"), s.info.tags)

            val home = s.homeSections()
            assertEquals(listOf("popular", "latest"), home.map { it.id })
            assertEquals("One", home[0].items.single().title)
            assertEquals("Ch. 9", home[1].items.single().subtitle)

            val first = s.viewMore("popular", null)
            assertEquals("popular1", first.results.single().id)
            val second = s.viewMore("popular", first.metadata)
            assertEquals("popular2", second.results.single().id)
            assertNull(second.metadata)

            val tags = s.searchTags()
            assertEquals("Action", tags.single().tags.single().label)
            val found = s.search("abc", listOf(PbTag("action", "Action")), emptyList(), null)
            assertEquals("abc|action", found.results.single().title)
            assertTrue(state.map["state:last"]!!.contains("abc"))

            val details = s.details("m1")
            assertEquals("Title m1", details.titles.first())
            assertEquals(listOf("Drama"), details.tags)
            assertEquals("Ongoing", details.status)

            val chapters = s.chapters("m1")
            assertEquals(1_700_000_000_000L, chapters[0].time)
            assertEquals("G", chapters[0].group)
            assertNull(chapters[1].time)
            assertEquals(1.0, chapters[1].chapNum!!, 0.0)

            assertEquals(listOf("https://example.org/c1/1.jpg"), s.pages("m1", "c1"))
            val image = s.imageRequest("https://example.org/c1/1.jpg")
            assertEquals("https://example.org/", image.headers["referer"])
            assertEquals("https://example.org/manga/m1", s.shareUrl("m1"))
        } finally {
            s.close()
        }
    }

    @Test
    fun readsARepositoryIndex() {
        val repo = PaperbackRepository.parse(
            """{"buildTime":"x","builtWith":{"toolchain":"0.8.7","types":"0.8.7"},"sources":[{"id":"MangaKatana","name":"MangaKatana","author":"Netsky","desc":"d","contentRating":"MATURE","version":"3.0.3","icon":"icon.png","websiteBaseURL":"https://mangakatana.com","intents":21,"tags":[{"text":"Buggy","type":"danger"}]}]}""",
            "https://example.org/0.8/",
        )
        assertTrue(PaperbackRepository.isSupported(repo.types))
        val s = repo.sources.single()
        assertEquals("https://example.org/0.8/MangaKatana/source.js", s.bundleUrl(repo.base))
        assertEquals("https://example.org/0.8/MangaKatana/includes/icon.png", s.iconUrl(repo.base))
        assertEquals(3_000_003L, s.code)
        assertEquals(listOf("Buggy"), s.tags)
    }

    /** -Psylph.paperback.bundle=<source.js>: a real source, against its site. */
    @Test
    fun liveBundle() = runBlocking {
        val path = System.getProperty("sylph.paperback.bundle")
        assumeTrue(path != null)
        val s = runtime.load(File(path!!).readText(), MemoryStore(), "live")
        try {
            println("info: ${s.info}")
            val home = s.homeSections()
            println("home: " + home.joinToString { "${it.id}(${it.items.size}, more=${it.containsMoreItems})" })
            val manga = home.firstOrNull { it.items.isNotEmpty() }?.items?.first() ?: s.search("one", emptyList(), emptyList(), null).results.first()
            println("manga: $manga")
            val details = s.details(manga.id)
            println("details: ${details.titles.firstOrNull()} / ${details.status} / ${details.tags.take(5)}")
            val chapters = s.chapters(manga.id)
            println("chapters: ${chapters.size}, first: ${chapters.firstOrNull()}")
            val pages = s.pages(manga.id, chapters.first().id)
            println("pages: ${pages.size}, first: ${pages.firstOrNull()}")
            println("image request: ${s.imageRequest(pages.first())}")
            val search = s.search("love", emptyList(), emptyList(), null)
            println("search: ${search.results.size} results, more=${search.metadata}")
            assertTrue(pages.isNotEmpty())
        } finally {
            s.close()
        }
    }
}
