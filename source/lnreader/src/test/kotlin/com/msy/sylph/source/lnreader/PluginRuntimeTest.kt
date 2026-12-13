package com.msy.sylph.source.lnreader

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRuntimeTest {

    private val requests = mutableListOf<String>()

    /** Answers every request from [pages] (by path), as a site would. */
    private fun client(pages: Map<String, String>) = OkHttpClient.Builder()
        .addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }
            requests += "${request.method} ${request.url} ${request.header("User-Agent")} ${request.body?.contentType()} ${body.orEmpty().length}"
            val page = pages[request.url.encodedPath]
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (page == null) 404 else if (request.method == "POST") 201 else 200)
                .message("OK")
                .header("Content-Type", "text/html; charset=utf-8")
                .body((page ?: "missing").toResponseBody("text/html; charset=utf-8".toMediaType()))
                .build()
        })
        .build()

    private class MapStore : KeyValueStore {
        val map = linkedMapOf<String, String>()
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

    // Written the way TypeScript compiles LNReader plugins: CommonJS with a default export.
    private val plugin = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        var cheerio_1 = require("cheerio");
        var fetch_1 = require("@libs/fetch");
        var storage_1 = require("@libs/storage");
        var novelStatus_1 = require("@libs/novelStatus");
        var __importDefault = function (mod) { return (mod && mod.__esModule) ? mod : { "default": mod }; };
        var dayjs_1 = __importDefault(require("dayjs"));
        var TestPlugin = /** @class */ (function () {
            function TestPlugin() {
                this.id = "test";
                this.name = "Test source";
                this.site = "https://novels.example/";
                this.version = "1.2.3";
                this.imageRequestInit = { headers: { Referer: "https://novels.example/" } };
                this.filters = {
                    sort: { type: "Picker", label: "Sort", value: "new", options: [{ label: "Newest", value: "new" }, { label: "Oldest", value: "old" }] },
                    genres: { type: "Checkbox", label: "Genres", value: [], options: [{ label: "Fantasy", value: "fantasy" }] },
                };
                this.pluginSettings = { hideLocked: { value: false, label: "Hide locked chapters", type: "Switch" } };
            }
            TestPlugin.prototype.popularNovels = async function (page, options) {
                var url = new URL("list", this.site);
                url.searchParams.set("page", String(page));
                url.searchParams.set("sort", options.filters.sort.value);
                url.searchParams.set("latest", String(options.showLatestNovels));
                var html = await (0, fetch_1.fetchText)(url.toString());
                var ${'$'} = (0, cheerio_1.load)(html);
                var novels = [];
                ${'$'}("a.novel").each(function (i, el) {
                    novels.push({ name: ${'$'}(el).text().trim(), path: ${'$'}(el).attr("href"), cover: ${'$'}(el).find("img").attr("src") });
                });
                return novels;
            };
            TestPlugin.prototype.parseNovel = async function (path) {
                var res = await (0, fetch_1.fetchApi)(new URL(path, this.site).href, { headers: { Referer: this.site } });
                var ${'$'} = (0, cheerio_1.load)(await res.text());
                storage_1.storage.set("visited", path);
                var never = setTimeout(function () { throw new Error("a cleared timer ran"); }, 60000);
                clearTimeout(never);
                await new Promise(function (r) { return setTimeout(r, 5); });
                var controller = new AbortController();
                controller.abort();
                var aborted = await (0, fetch_1.fetchApi)(this.site, { signal: controller.signal }).then(function () { return "no"; }, function (e) { return e.name; });
                var text = new TextDecoder().decode(new TextEncoder().encode("Ünïcødé ✓ 𝄞"));
                return {
                    path: path,
                    name: ${'$'}("h1").text(),
                    genres: "Fantasy, Adventure",
                    status: novelStatus_1.NovelStatus.OnHiatus,
                    summary: (0, dayjs_1.default)("2024-01-05").format("LL") + " | " + aborted + " | " + text,
                    author: new URLSearchParams({ q: "a b&c" }).toString() + " " + storage_1.storage.get("visited") + " " + btoa("hi"),
                    chapters: ${'$'}("li a").map(function (i, el) { return { name: ${'$'}(el).text(), path: ${'$'}(el).attr("href"), chapterNumber: i + 1 }; }).get(),
                    totalPages: 1,
                };
            };
            TestPlugin.prototype.parseChapter = async function (path) {
                var form = new FormData();
                form.append("chapter", path);
                var res = await (0, fetch_1.fetchApi)(new URL(path, this.site).href, { method: "POST", body: form });
                return "<p>" + res.status + " " + (await res.text()) + "</p>";
            };
            TestPlugin.prototype.searchNovels = async function (term, page) {
                throw new Error("Search is broken: " + term);
            };
            return TestPlugin;
        }());
        exports.default = new TestPlugin();
    """.trimIndent()

    @Test
    fun runsAPluginWithTheLibrariesItExpects() = runBlocking {
        val store = MapStore()
        val runtime = PluginRuntime(
            client(
                mapOf(
                    "/list" to """<a class="novel" href="/n/1"><img src="https://img.example/1.jpg"> Novel One </a><a class="novel" href="/n/2">Novel Two</a>""",
                    "/n/1" to """<h1>Novel One</h1><ul><li><a href="/n/1/c1">Start</a></li><li><a href="/n/1/c2">Middle</a></li></ul>""",
                    "/n/1/c1" to "chapter one",
                ),
            ),
            userAgent = { "SylphTest/1" },
        )
        runtime.load(plugin, store, "test").use { p ->
            assertEquals("test", p.info.id)
            assertEquals("Test source", p.info.name)
            assertEquals(mapOf("Referer" to "https://novels.example/"), p.info.imageHeaders)
            assertEquals(2, p.info.filters.size)
            assertTrue(p.info.settings.single() is SourceSetting.Switch)

            val popular = p.popular(page = 2, latest = true)
            assertEquals(listOf(NovelItem("Novel One", "/n/1", "https://img.example/1.jpg"), NovelItem("Novel Two", "/n/2")), popular)
            assertTrue(requests.last(), requests.last().startsWith("GET https://novels.example/list?page=2&sort=new&latest=true SylphTest/1"))

            val chosen = p.info.filters.map { if (it is SourceFilter.Picker) it.copy(value = "old") else it }.toValues()
            p.popular(page = 1, filters = chosen)
            assertTrue(requests.last(), requests.last().contains("sort=old"))

            val novel = p.novel("/n/1")
            assertEquals("Novel One", novel.name)
            assertEquals(listOf("Fantasy", "Adventure"), novel.genres)
            assertEquals("On Hiatus", novel.status)
            assertEquals("January 5, 2024 | AbortError | Ünïcødé ✓ 𝄞", novel.summary)
            assertEquals("q=a+b%26c /n/1 aGk=", novel.author)
            assertEquals(listOf(ChapterItem("Start", "/n/1/c1", chapterNumber = 1.0), ChapterItem("Middle", "/n/1/c2", chapterNumber = 2.0)), novel.chapters)
            assertTrue(store.map["visited"]!!.contains("\"value\":\"/n/1\""))

            assertEquals("<p>201 chapter one</p>", p.chapter("/n/1/c1"))
            assertTrue(requests.last(), requests.last().startsWith("POST https://novels.example/n/1/c1 SylphTest/1 multipart/form-data"))

            val error = runCatching { p.search("dragons", 1) }.exceptionOrNull()
            assertTrue("$error", error is SourceException && error.message!!.contains("Search is broken: dragons"))
            assertEquals("https://novels.example/n/1", p.webUrl("/n/1", isNovel = true))
        }
    }

    @Test
    fun saysWhenASiteRefusesInsteadOfShowingNothing() = runBlocking {
        // A plugin that, like many, parses whatever page it gets.
        val naive = """
            var cheerio_1 = require("cheerio");
            var fetch_1 = require("@libs/fetch");
            exports.default = {
                id: "naive", name: "Naive", site: "https://blocked.example/", version: "1.0.0",
                popularNovels: async function (page) {
                    var html = await (await fetch_1.fetchApi(this.site + "list")).text();
                    var $ = cheerio_1.load(html);
                    return $("a.novel").map(function (i, a) { return { name: $(a).text(), path: $(a).attr("href") }; }).get();
                },
                searchNovels: async function () { return []; },
                parseNovel: async function (path) { return { path: path, name: "N" }; },
                parseChapter: async function () { return ""; },
            };
        """.trimIndent()
        var challenge = true
        val http = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val request = chain.request()
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).header("Content-Type", "text/html")
                if (challenge) {
                    response.code(403).message("Forbidden").header("cf-mitigated", "challenge")
                        .body("<title>Just a moment...</title>".toResponseBody("text/html".toMediaType()))
                } else {
                    response.code(200).message("OK").body("<p>No novels here</p>".toResponseBody("text/html".toMediaType()))
                }.build()
            })
            .build()
        PluginRuntime(http, userAgent = { "SylphTest/1" }).load(naive, MapStore(), "naive").use { p ->
            val blocked = runCatching { p.popular(1) }.exceptionOrNull()
            assertTrue("$blocked", blocked is SourceException && blocked.message == "blocked.example is checking for bots (HTTP 403)")
            // A refusal belongs to the call that met it: a later call that made no request is just empty.
            val chapter = runCatching { p.chapter("/c/1") }.exceptionOrNull()
            assertEquals("The source returned no text for this chapter", chapter?.message)

            // A list that is really empty stays empty.
            challenge = false
            assertEquals(emptyList<NovelItem>(), p.popular(1))
        }
    }

    @Test
    fun showsAPluginsOwnErrorWithoutItsStack() = runBlocking {
        val failing = """
            exports.default = {
                id: "failing", name: "Failing", site: "https://failing.example/", version: "1.0.0",
                popularNovels: async function () { throw new Error("Captcha error, please open in webview"); },
                searchNovels: async function () { return [].x.y; },
                parseNovel: async function (path) { return { path: path, name: "N" }; },
                parseChapter: async function () { return ""; },
            };
        """.trimIndent()
        PluginRuntime(client(emptyMap()), userAgent = { "SylphTest/1" }).load(failing, MapStore(), "failing").use { p ->
            assertEquals("Captcha error, please open in webview", runCatching { p.popular(1) }.exceptionOrNull()?.message)
            // A plugin's bug keeps its kind, which helps a bug report, but not its stack either.
            val bug = runCatching { p.search("x", 1) }.exceptionOrNull()?.message.orEmpty()
            assertTrue(bug, bug.startsWith("TypeError") && "\n" !in bug)
        }
    }
}
