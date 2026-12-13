package com.msy.sylph.source.lnreader

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionsTest {

    private fun pluginCode(id: String, version: String) = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        exports.default = {
            id: "$id", name: "Source $id", site: "https://$id.example/", version: "$version",
            popularNovels: async function () { return [{ name: "A novel", path: "/a" }]; },
        };
    """.trimIndent()

    private val files = mutableMapOf<String, String>()

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val url = chain.request().url.toString()
        val body = files[url]
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (body == null) 404 else 200).message("OK")
            .body((body ?: "").toResponseBody("text/plain".toMediaType())).build()
    }).build()

    private val index = "https://repo.example/plugins.min.json"

    private fun entry(id: String, version: String, lang: String = "English") =
        """{"id":"$id","name":"Source $id","site":"https://$id.example/","lang":"$lang","version":"$version","url":"https://repo.example/$id.js","iconUrl":"https://repo.example/$id.png"}"""

    @Test
    fun repositoriesInstallUpdateRemove() = runBlocking {
        val dir = Files.createTempDirectory("lnreader").toFile()
        try {
            files[index] = "[${entry("one", "1.0.0")},${entry("two", "2.0.0", "\u200E\u0627\u0644\u0639\u0631\u0628\u064A\u0629\u200E")},{\"id\":\"../bad\",\"url\":\"https://x/y.js\"}]"
            files["https://repo.example/one.js"] = pluginCode("one", "1.0.0")
            files["https://repo.example/two.js"] = pluginCode("not-two", "2.0.0")

            val ext = LnReaderExtensions(dir, http, userAgent = { "test" })
            assertTrue(ext.addRepository("https://example.org/not-a-repo").isFailure)
            assertEquals(2, ext.addRepository(index).getOrThrow())
            assertTrue(ext.addRepository(index).isFailure)
            assertEquals(listOf("one", "two"), ext.available().map { it.id })
            assertEquals("\u0627\u0644\u0639\u0631\u0628\u064A\u0629", ext.available()[1].lang)

            val one = ext.install(ext.available()[0]).getOrThrow()
            assertEquals("Source one", one.name)
            // A file that turns out to be another plugin is refused.
            assertTrue(ext.install(ext.available()[1]).exceptionOrNull()?.message.orEmpty().contains("different plugin"))
            assertEquals(listOf("one"), ext.installed.value.map { it.id })
            assertEquals(listOf(NovelItem("A novel", "/a")), ext.plugin("one").popular(1))

            // A new version in the repository is offered as an update.
            assertNull(ext.updateFor(one))
            files[index] = "[${entry("one", "1.10.0")}]"
            files["https://repo.example/one.js"] = pluginCode("one", "1.10.0")
            ext.refreshRepositories()
            val update = ext.updateFor(ext.installed.value.single())!!
            assertEquals("1.10.0", ext.install(update).getOrThrow().version)

            // Everything survives a restart.
            val again = LnReaderExtensions(dir, http, userAgent = { "test" })
            assertEquals(listOf("one"), again.installed.value.map { it.id })
            assertEquals(index, again.repositories.value.single().url)
            assertEquals("1.10.0", again.installed.value.single().version)

            again.uninstall("one")
            assertTrue(again.installed.value.isEmpty())
            assertTrue(!File(dir, "plugins/one").exists())
            assertEquals(listOf(-1, 0, 1, -1), listOf(
                LnReaderExtensions.compareVersions("1.9.0", "1.10.0"),
                LnReaderExtensions.compareVersions("2.0", "2.0"),
                LnReaderExtensions.compareVersions("2.0.1", "2.0.0"),
                LnReaderExtensions.compareVersions("2.0", "2.0.1"),
            ))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aPluginInUseStaysLoaded() = runBlocking {
        val dir = Files.createTempDirectory("lnreader").toFile()
        try {
            val ids = (1..5).map { "p$it" }
            files[index] = ids.joinToString(",", "[", "]") { entry(it, "1.0.0") }
            ids.forEach { files["https://repo.example/$it.js"] = pluginCode(it, "1.0.0") }
            val ext = LnReaderExtensions(dir, http, userAgent = { "test" })
            ext.addRepository(index).getOrThrow()
            ext.available().forEach { ext.install(it).getOrThrow() }

            // Searching all sources at once loads more than are kept; the held one survives.
            val result = ext.using("p1") { held ->
                for (id in ids.drop(1)) assertEquals("A novel", ext.plugin(id).popular(1).single().name)
                assertTrue("p1" in ext.loadedIds())
                held.popular(1)
            }
            assertEquals("A novel", result.single().name)
            assertEquals(listOf("p1", "p4", "p5"), ext.loadedIds())
            // Once let go, it can be unloaded like any other.
            ext.plugin("p2")
            assertEquals(listOf("p4", "p5", "p2"), ext.loadedIds())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun settingsReachThePluginAndAreKept() = runBlocking {
        val dir = Files.createTempDirectory("lnreader").toFile()
        try {
            files[index] = "[${entry("set", "1.0.0")}]"
            // Like most plugins, it reads its settings once, when it loads.
            files["https://repo.example/set.js"] = """
                "use strict";
                Object.defineProperty(exports, "__esModule", { value: true });
                var storage_1 = require("@libs/storage");
                var hideLocked = storage_1.storage.get("hideLocked");
                var host = storage_1.storage.get("host");
                var tags = storage_1.storage.get("tags") || [];
                exports.default = {
                    id: "set", name: "Source set", site: "https://set.example/", version: "1.0.0",
                    pluginSettings: {
                        hideLocked: { value: "", label: "Hide locked chapters", type: "Switch" },
                        host: { value: "https://set.example", label: "Host", type: "Text" },
                        tags: { value: [], label: "Tags", type: "CheckboxGroup", options: [{ label: "A", value: "a" }, { label: "B", value: "b" }] },
                    },
                    popularNovels: async function () {
                        return [{ name: (hideLocked === true ? "hidden" : "shown") + " " + host + " " + tags.join("+"), path: "/a" }];
                    },
                };
            """.trimIndent()
            val ext = LnReaderExtensions(dir, http, userAgent = { "test" })
            ext.addRepository(index).getOrThrow()
            ext.install(ext.available().single()).getOrThrow()

            val settings = ext.plugin("set").info.settings
            assertEquals(listOf("hideLocked", "host", "tags"), settings.map { it.key })
            val (hide, host, tags) = settings
            assertEquals(false, ext.settingValue("set", hide))
            assertEquals("https://set.example", ext.settingValue("set", host))
            assertEquals(emptySet<String>(), ext.settingValue("set", tags))
            assertEquals("shown undefined", ext.plugin("set").popular(1).single().name)

            ext.setSetting("set", hide, true)
            ext.setSetting("set", host, "https://mirror.example")
            ext.setSetting("set", tags, setOf("a", "b"))
            assertEquals(true, ext.settingValue("set", hide))
            assertEquals(setOf("a", "b"), ext.settingValue("set", tags))
            assertEquals("hidden https://mirror.example a+b", ext.plugin("set").popular(1).single().name)

            // Kept between runs; switched off is false, not the text "false".
            val again = LnReaderExtensions(dir, http, userAgent = { "test" })
            again.setSetting("set", hide, false)
            assertEquals("shown https://mirror.example a+b", again.plugin("set").popular(1).single().name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
