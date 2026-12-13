package com.msy.sylph.source.lnreader

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs real LNReader plugins against their sites: popular list, a novel, its first chapter.
 * Off unless asked for, as it needs the network and the sites change:
 * `gradlew :source:lnreader:test -Psylph.plugins.dir=<folder of plugin .js files> -Psylph.plugins=royalroad,novelfull`
 */
class LivePluginsTest {

    @Test
    fun pluginsWorkAgainstTheirSites() = runBlocking {
        val dir = System.getProperty("sylph.plugins.dir")?.takeIf { it.isNotBlank() }
        assumeTrue("set -Psylph.plugins.dir to run plugins against their sites", dir != null)
        val names = System.getProperty("sylph.plugins").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val http = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()
        val runtime = PluginRuntime(http, userAgent = { USER_AGENT }) { id, level, message -> println("    [$id $level] ${message.take(300)}") }
        val report = StringBuilder()
        for (name in names) {
            val file = File(dir, "$name.js")
            val line = StringBuilder("$name: ")
            try {
                runtime.load(file.readText(), Store(), name).use { p ->
                    var t = System.currentTimeMillis()
                    val popular = p.popular(1)
                    line.append("popular ${popular.size} (${System.currentTimeMillis() - t} ms)")
                    val first = popular.firstOrNull() ?: error("no novels")
                    t = System.currentTimeMillis()
                    val novel = p.novel(first.path)
                    line.append(", \"${novel.name.take(40)}\" ${novel.chapters.size} chapters${novel.totalPages?.let { " in $it pages" } ?: ""} (${System.currentTimeMillis() - t} ms)")
                    val chapters = novel.chapters.ifEmpty { if ((novel.totalPages ?: 0) > 0) p.chapterPage(novel.path, "1") else emptyList() }
                    val chapter = chapters.firstOrNull() ?: error("no chapters")
                    t = System.currentTimeMillis()
                    val html = p.chapter(chapter.path)
                    val text = html.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                    line.append(", chapter ${html.length} chars of HTML (${System.currentTimeMillis() - t} ms): ${text.take(80)}")
                    if (text.length < 200) line.append("  <-- SHORT")
                }
            } catch (e: Throwable) {
                line.append("  FAILED: ${e.javaClass.simpleName}: ${e.message?.take(300)}")
            }
            println(line)
            report.appendLine(line)
        }
        File(System.getProperty("java.io.tmpdir"), "sylph-live-plugins.txt").writeText(report.toString())
    }

    private class Store : KeyValueStore {
        private val map = HashMap<String, String>()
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

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"
    }
}
