package com.msy.sylph.source.paperback

import com.msy.sylph.source.lnreader.JsEngine
import com.msy.sylph.source.lnreader.KeyValueStore
import com.msy.sylph.source.lnreader.PluginRuntime
import com.msy.sylph.source.lnreader.SourceException
import com.msy.sylph.source.lnreader.jsLiteral
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/** What a Paperback source says about itself (its `<id>Info`). */
data class PbInfo(
    val id: String,
    val name: String,
    val version: String,
    val icon: String,
    val author: String,
    val description: String,
    /** EVERYONE, MATURE or ADULT. */
    val contentRating: String,
    val websiteBaseURL: String,
    val language: String,
    /** Paperback's SourceIntents bits (see [PbIntents]). */
    val intents: Int,
    val tags: List<String>,
)

object PbIntents {
    const val MANGA_CHAPTERS = 1
    const val HOMEPAGE_SECTIONS = 4
    const val CLOUDFLARE_BYPASS_REQUIRED = 16
    const val SETTINGS_UI = 32
}

data class PbManga(val id: String, val title: String, val image: String?, val subtitle: String?)

/** A page of results; [metadata] (JSON, as the source gave it) asks for the next page, null at the end. */
data class PbPage(val results: List<PbManga>, val metadata: String?)

data class PbSection(val id: String, val title: String, val type: String?, val containsMoreItems: Boolean, val items: List<PbManga>)

data class PbTag(val id: String, val label: String)

data class PbTagSection(val id: String, val label: String, val tags: List<PbTag>)

data class PbDetails(
    val titles: List<String>,
    val image: String?,
    val author: String?,
    val artist: String?,
    val desc: String?,
    val status: String?,
    val hentai: Boolean,
    val tags: List<String>,
)

data class PbChapter(
    val id: String,
    val name: String?,
    val chapNum: Double?,
    val volume: Double?,
    val group: String?,
    val langCode: String?,
    /** Release time, epoch milliseconds. */
    val time: Long?,
    val sortingIndex: Double?,
)

/** An image request as the source wants it sent (its interceptor's headers applied). */
data class PbImageRequest(val url: String, val headers: Map<String, String>)

/**
 * Loads Paperback 0.8 sources (bundled `source.js` files) into their own QuickJS context with
 * Paperback's `App` API (shim.js) on top of Sylph's JavaScript runtime.
 */
class PaperbackRuntime(private val runtime: PluginRuntime) {
    private val shimLock = Mutex()
    private var shim: String? = null

    /** Loads [code]; [state] keeps what the source stores (its state manager). */
    suspend fun load(code: String, state: KeyValueStore, name: String): PbSource {
        val engine = runtime.engine(state, name)
        try {
            engine.evaluate(shim(), "paperback-shim.js")
            val info = PaperbackJson.info(
                engine.evaluate("__pbLoad(${jsLiteral(code)})", "$name.js") ?: throw SourceException("$name could not be loaded"),
            )
            return PbSource(info, engine)
        } catch (e: Throwable) {
            engine.close()
            if (e is SourceException) throw SourceException("$name could not be loaded: ${e.message}", e)
            throw e
        }
    }

    private suspend fun shim(): String = shimLock.withLock {
        shim ?: (
            PaperbackRuntime::class.java.getResourceAsStream("/paperback/shim.js")?.use { it.readBytes().decodeToString() }
                ?: error("paperback/shim.js is missing from the app")
            ).also { shim = it }
    }
}

/** A loaded Paperback source. Calls run one at a time; close it when it is no longer needed. */
class PbSource internal constructor(val info: PbInfo, private val engine: JsEngine) : Closeable {
    private suspend fun call(expression: String, timeoutMs: Long = CALL_MS): String =
        engine.evaluate("await $expression", "call.js", timeoutMs) ?: "null"

    private fun arg(text: String?) = if (text == null) "null" else jsLiteral(text)

    suspend fun homeSections(): List<PbSection> = PaperbackJson.sections(call("__pbHome()"))

    suspend fun viewMore(sectionId: String, metadata: String?): PbPage =
        PaperbackJson.page(call("__pbViewMore(${arg(sectionId)}, ${arg(metadata)})"))

    suspend fun search(title: String, included: List<PbTag>, excluded: List<PbTag>, metadata: String?): PbPage {
        val query = JSONObject()
            .put("title", title)
            .put("included", JSONArray(included.map { JSONObject().put("id", it.id).put("label", it.label) }))
            .put("excluded", JSONArray(excluded.map { JSONObject().put("id", it.id).put("label", it.label) }))
        return PaperbackJson.page(call("__pbSearch(${arg(query.toString())}, ${arg(metadata)})"))
    }

    suspend fun searchTags(): List<PbTagSection> = PaperbackJson.tagSections(call("__pbTags()"))

    suspend fun canExcludeTags(): Boolean = call("__pbCanExclude()") == "true"

    suspend fun details(mangaId: String): PbDetails = PaperbackJson.details(call("__pbDetails(${arg(mangaId)})"))

    suspend fun chapters(mangaId: String): List<PbChapter> = PaperbackJson.chapters(call("__pbChapters(${arg(mangaId)})", LONG_CALL_MS))

    suspend fun pages(mangaId: String, chapterId: String): List<String> =
        PaperbackJson.strings(call("__pbPages(${arg(mangaId)}, ${arg(chapterId)})"))

    suspend fun imageRequest(url: String): PbImageRequest = PaperbackJson.imageRequest(call("__pbImageRequest(${arg(url)})"))

    suspend fun shareUrl(mangaId: String): String? = call("__pbShareUrl(${arg(mangaId)})").takeIf { it != "null" }

    override fun close() = engine.close()

    private companion object {
        const val CALL_MS = 90_000L
        const val LONG_CALL_MS = 300_000L
    }
}

/** A Paperback repository: `versioning.json` and the sources it lists. */
data class PbRepository(val base: String, val types: String, val sources: List<PbListing>)

data class PbListing(
    val id: String,
    val name: String,
    val author: String,
    val description: String,
    val version: String,
    val icon: String,
    val contentRating: String,
    val websiteBaseURL: String,
    val language: String?,
    val tags: List<String>,
) {
    fun bundleUrl(base: String) = "$base$id/source.js"
    fun iconUrl(base: String) = "$base$id/includes/$icon"

    /** The version as one growing number (2.0.13 → 2000013). */
    val code: Long get() = versionCode(version)
}

fun versionCode(version: String): Long =
    version.split('.').map { part -> part.takeWhile(Char::isDigit).toLongOrNull() ?: 0 }
        .let { p -> (p.getOrElse(0) { 0 } * 1_000_000) + (p.getOrElse(1) { 0 } * 1_000) + p.getOrElse(2) { 0 } }

internal object PaperbackJson {
    private fun JSONObject.str(name: String): String? = if (isNull(name)) null else optString(name).takeIf { has(name) }

    fun info(json: String): PbInfo {
        val o = JSONObject(json)
        return PbInfo(
            id = o.getString("id"),
            name = o.optString("name"),
            version = o.optString("version"),
            icon = o.optString("icon"),
            author = o.optString("author"),
            description = o.optString("description"),
            contentRating = o.optString("contentRating", "EVERYONE"),
            websiteBaseURL = o.optString("websiteBaseURL"),
            language = o.optString("language"),
            intents = o.optInt("intents"),
            tags = o.optJSONArray("tags").strings(),
        )
    }

    private fun manga(o: JSONObject) = PbManga(o.optString("id"), o.optString("title"), o.str("image"), o.str("subtitle"))

    fun page(json: String): PbPage {
        val o = JSONObject(json)
        val results = o.optJSONArray("results") ?: JSONArray()
        val metadata = if (o.isNull("metadata")) null else o.get("metadata").toString()
        return PbPage((0 until results.length()).map { manga(results.getJSONObject(it)) }.filter { it.id.isNotEmpty() }, metadata)
    }

    fun sections(json: String): List<PbSection> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val s = a.getJSONObject(i)
            val items = s.optJSONArray("items") ?: JSONArray()
            PbSection(
                s.getString("id"),
                s.optString("title"),
                s.str("type"),
                s.optBoolean("containsMoreItems"),
                (0 until items.length()).map { manga(items.getJSONObject(it)) }.filter { it.id.isNotEmpty() },
            )
        }
    }

    fun tagSections(json: String): List<PbTagSection> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val s = a.getJSONObject(i)
            val tags = s.optJSONArray("tags") ?: JSONArray()
            PbTagSection(s.getString("id"), s.optString("label"), (0 until tags.length()).map { j ->
                val t = tags.getJSONObject(j)
                PbTag(t.getString("id"), t.optString("label"))
            })
        }
    }

    fun details(json: String): PbDetails {
        val o = JSONObject(json)
        return PbDetails(
            titles = o.optJSONArray("titles").strings(),
            image = o.str("image"),
            author = o.str("author"),
            artist = o.str("artist"),
            desc = o.str("desc"),
            status = o.str("status"),
            hentai = o.optBoolean("hentai"),
            tags = o.optJSONArray("tags").strings(),
        )
    }

    fun chapters(json: String): List<PbChapter> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val c = a.getJSONObject(i)
            PbChapter(
                id = c.getString("id"),
                name = c.str("name")?.takeIf { it.isNotBlank() },
                chapNum = c.optDouble("chapNum").takeIf { !it.isNaN() },
                volume = c.optDouble("volume").takeIf { !it.isNaN() && it > 0 },
                group = c.str("group")?.takeIf { it.isNotBlank() },
                langCode = c.str("langCode"),
                time = if (c.isNull("time")) null else c.optLong("time").takeIf { it > 0 },
                sortingIndex = c.optDouble("sortingIndex").takeIf { !it.isNaN() },
            )
        }
    }

    fun strings(json: String): List<String> = JSONArray(json).strings()

    fun imageRequest(json: String): PbImageRequest {
        val o = JSONObject(json)
        val h = o.optJSONObject("headers") ?: JSONObject()
        return PbImageRequest(o.getString("url"), h.keys().asSequence().associateWith { h.optString(it) })
    }

    /** `versioning.json`; [base] is the repository's address (ending in `/`). */
    fun repository(json: String, base: String): PbRepository {
        val o = JSONObject(json)
        val types = o.optJSONObject("builtWith")?.optString("types").orEmpty()
        val sources = o.optJSONArray("sources") ?: JSONArray()
        return PbRepository(base, types, (0 until sources.length()).map { i ->
            val s = sources.getJSONObject(i)
            PbListing(
                id = s.getString("id"),
                name = s.optString("name", s.getString("id")),
                author = s.optString("author"),
                description = s.optString("desc"),
                version = s.optString("version"),
                icon = s.optString("icon", "icon.png"),
                contentRating = s.optString("contentRating", "EVERYONE"),
                websiteBaseURL = s.optString("websiteBaseURL"),
                language = s.str("language"),
                tags = (s.optJSONArray("tags") ?: JSONArray()).let { t -> (0 until t.length()).mapNotNull { t.optJSONObject(it)?.optString("text") } },
            )
        })
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
}

/** Reads a repository index ([PaperbackJson.repository]); public for the extension manager. */
object PaperbackRepository {
    /** Only sources built for Paperback 0.8 run in Sylph. */
    fun isSupported(types: String) = types.startsWith("0.8")

    fun parse(json: String, base: String): PbRepository = PaperbackJson.repository(json, base)
}
