package com.msy.sylph.source.tachiyomi

import com.msy.sylph.source.lnreader.KeyValueStore
import com.msy.sylph.source.lnreader.PluginRuntime
import com.msy.sylph.source.paperback.PaperbackRepository
import com.msy.sylph.source.paperback.PaperbackRuntime
import com.msy.sylph.source.paperback.PbChapter
import com.msy.sylph.source.paperback.PbIntents
import com.msy.sylph.source.paperback.PbListing
import com.msy.sylph.source.paperback.PbManga
import com.msy.sylph.source.paperback.PbSection
import com.msy.sylph.source.paperback.PbSource
import com.msy.sylph.source.paperback.PbTag
import com.msy.sylph.source.paperback.PbTagSection
import com.msy.sylph.source.paperback.versionCode
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * A source that isn't a Mihon APK (a Paperback JavaScript source): it fetches its own images
 * (pages and covers need its headers) and knows its web addresses.
 */
interface ScriptSource {
    /** Headers covers should be loaded with. */
    val imageHeaders: Map<String, String>

    /** The source's site (for its WebView). */
    val siteUrl: String?

    suspend fun image(url: String): ByteArray

    suspend fun webUrl(path: String, isManga: Boolean): String?
}

/** The headers a source's images load with (Mihon's request headers, or a script source's). */
fun CatalogueSource.imageHeaders(): Map<String, String> = when (this) {
    is HttpSource -> headers.toMap()
    is ScriptSource -> imageHeaders
    else -> emptyMap()
}

/**
 * Paperback 0.8 sources as Mihon sources: browse (home sections as Popular and Latest), search
 * with tag filters, details, chapters and pages. Paperback's settings forms aren't shown yet.
 */
class PaperbackCatalogueSource internal constructor(
    private val pb: PbSource,
    private val http: OkHttpClient,
) : CatalogueSource, ScriptSource {
    override val id: Long = idOf(pb.info.id)
    override val name: String = pb.info.name

    @Deprecated("Use the language API instead", replaceWith = ReplaceWith("language"))
    override val lang: String = pb.info.language.ifBlank { "all" }

    override val supportsLatest: Boolean = pb.info.intents and PbIntents.HOMEPAGE_SECTIONS != 0

    override val siteUrl: String? = pb.info.websiteBaseURL.takeIf { it.startsWith("http") }

    override val imageHeaders: Map<String, String> =
        pb.info.websiteBaseURL.takeIf { it.startsWith("http") }?.let { mapOf("Referer" to it.trimEnd('/') + "/") }.orEmpty()

    private val homeLock = Mutex()
    private var home: Pair<Long, List<PbSection>>? = null
    private var tags: List<PbTagSection>? = null
    private var canExclude = false

    /** What each list's next page needs (the source's metadata), by list and page. */
    private val cursors = ConcurrentHashMap<String, String>()

    override fun toString() = "$name (Paperback)"

    private suspend fun home(): List<PbSection> = homeLock.withLock {
        home?.takeIf { System.currentTimeMillis() - it.first < HOME_TTL_MS }?.second
            ?: pb.homeSections().also { home = System.currentTimeMillis() to it }
    }

    private suspend fun loadTags() {
        if (tags != null) return
        tags = runCatching { pb.searchTags() }.getOrDefault(emptyList())
        canExclude = runCatching { pb.canExcludeTags() }.getOrDefault(false)
    }

    private fun manga(m: PbManga) = SManga.create().apply {
        url = m.id
        title = m.title
        thumbnail_url = m.image
    }

    private suspend fun sectionPage(page: Int, pick: (List<PbSection>) -> PbSection?): MangasPage {
        if (!supportsLatest) return getSearchManga(page, "", FilterList())
        val section = pick(home()) ?: return getSearchManga(page, "", FilterList())
        if (!section.containsMoreItems) {
            return MangasPage(if (page == 1) section.items.map(::manga) else emptyList(), false)
        }
        val key = "view|${section.id}"
        val metadata = if (page == 1) null else cursors["$key|$page"] ?: return MangasPage(emptyList(), false)
        val result = pb.viewMore(section.id, metadata)
        result.metadata?.let { cursors["$key|${page + 1}"] = it }
        return MangasPage(result.results.map(::manga), result.metadata != null && result.results.isNotEmpty())
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        loadTags()
        return sectionPage(page) { sections ->
            sections.firstOrNull { s -> POPULAR.any { it in s.id.lowercase() || it in s.title.lowercase() } } ?: sections.firstOrNull()
        }
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = sectionPage(page) { sections ->
        sections.firstOrNull { s -> LATEST.any { it in s.id.lowercase() || it in s.title.lowercase() } } ?: sections.getOrNull(1) ?: sections.firstOrNull()
    }

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        val chosen = filters.filterIsInstance<TagGroup>().flatMap { it.state }
        val included = chosen.filter { it.state == Filter.TriState.STATE_INCLUDE }.map { it.tag }
        val excluded = chosen.filter { it.state == Filter.TriState.STATE_EXCLUDE }.map { it.tag }
        val key = "search|$query|" + included.joinToString(",") { it.id } + "|" + excluded.joinToString(",") { it.id }
        val metadata = if (page == 1) null else cursors["$key|$page"] ?: return MangasPage(emptyList(), false)
        val result = pb.search(query, included, excluded, metadata)
        result.metadata?.let { cursors["$key|${page + 1}"] = it }
        return MangasPage(result.results.map(::manga), result.metadata != null && result.results.isNotEmpty())
    }

    override fun getFilterList(): FilterList {
        val sections = tags.orEmpty().filter { it.tags.isNotEmpty() }
        if (sections.isEmpty()) return FilterList()
        return FilterList(sections.map { s -> TagGroup(s.label, s.tags.map { TagFilter(it, canExclude) }) })
    }

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate = supervisorScope {
        val details = if (fetchDetails) async { details(manga) } else null
        val list = if (fetchChapters) async { chapters(manga.url) } else null
        SMangaUpdate(details?.await() ?: manga, list?.await() ?: chapters)
    }

    private suspend fun details(manga: SManga): SManga {
        val d = pb.details(manga.url)
        return SManga.create().apply {
            url = manga.url
            title = d.titles.firstOrNull()?.takeIf { it.isNotBlank() } ?: manga.title
            thumbnail_url = d.image ?: manga.thumbnail_url
            author = d.author
            artist = d.artist?.takeIf { it != d.author }
            description = d.desc?.let { desc -> if (d.titles.size > 1) desc + "\n\nAlso known as: " + d.titles.drop(1).joinToString(", ") else desc }
            genre = d.tags.joinToString(", ").ifBlank { null }
            status = statusOf(d.status)
            initialized = true
        }
    }

    private suspend fun chapters(mangaId: String): List<SChapter> {
        val list = pb.chapters(mangaId)
        // Newest first, as Mihon sources list them (sources mostly do; by number when all have one).
        val ordered = if (list.isNotEmpty() && list.all { (it.chapNum ?: -1.0) >= 0 }) {
            list.withIndex().sortedWith(compareByDescending<IndexedValue<PbChapter>> { it.value.chapNum }.thenBy { it.index }).map { it.value }
        } else {
            list
        }
        return ordered.map { c ->
            SChapter.create().apply {
                url = mangaId + SEPARATOR + c.id
                name = chapterName(c)
                chapter_number = c.chapNum?.toFloat() ?: -1f
                date_upload = c.time ?: 0L
                scanlator = c.group
            }
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val (mangaId, chapterId) = split(chapter.url)
        return pb.pages(mangaId, chapterId).mapIndexed { i, url -> Page(i, "", url) }
    }

    override suspend fun image(url: String): ByteArray = withContext(Dispatchers.IO) {
        val request = pb.imageRequest(url)
        val builder = Request.Builder().url(request.url)
        for ((k, v) in request.headers) {
            if (k.equals("host", true) || k.equals("content-length", true)) continue
            builder.header(k, v)
        }
        http.newCall(builder.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for the image")
            r.body.bytes()
        }
    }

    override suspend fun webUrl(path: String, isManga: Boolean): String? =
        if (isManga) pb.shareUrl(path) else pb.shareUrl(split(path).first)

    internal fun close() = pb.close()

    private class TagFilter(val tag: PbTag, val canExclude: Boolean) : Filter.TriState(tag.label)
    private class TagGroup(name: String, tags: List<TagFilter>) : Filter.Group<TagFilter>(name, tags)

    companion object {
        /** Chapter addresses hold the series' id too (Paperback asks for pages with both). */
        const val SEPARATOR = "#pb#"

        private const val HOME_TTL_MS = 5 * 60_000L
        private val POPULAR = listOf("popular", "hot", "trending", "top", "most")
        private val LATEST = listOf("latest", "update", "recent", "new")

        fun split(url: String): Pair<String, String> {
            val i = url.indexOf(SEPARATOR)
            if (i < 0) throw IOException("Not a Paperback chapter: $url")
            return url.substring(0, i) to url.substring(i + SEPARATOR.length)
        }

        /** As Mihon makes ids: the first 8 bytes of an MD5, positive. */
        fun idOf(paperbackId: String): Long {
            val bytes = MessageDigest.getInstance("MD5").digest("paperback/$paperbackId".toByteArray())
            return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
        }

        fun statusOf(status: String?): Int = when {
            status == null -> SManga.UNKNOWN
            status.contains("ongoing", true) || status.contains("publishing", true) -> SManga.ONGOING
            status.contains("complete", true) || status.contains("finished", true) -> SManga.COMPLETED
            status.contains("hiatus", true) -> SManga.ON_HIATUS
            status.contains("cancel", true) || status.contains("abandon", true) || status.contains("dropped", true) -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }

        private fun chapterName(c: PbChapter): String {
            val number = c.chapNum?.takeIf { it >= 0 }?.let { n -> if (n % 1.0 == 0.0) n.toLong().toString() else n.toString() }
            val prefix = listOfNotNull(c.volume?.let { v -> "Vol." + (if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()) }, number?.let { "Ch. $it" })
                .joinToString(" ")
            val name = c.name
            return when {
                name == null -> prefix.ifBlank { "Chapter" }
                prefix.isEmpty() || name.contains(number ?: "\u0000") -> name
                else -> "$prefix - $name"
            }
        }
    }
}

/**
 * Paperback repositories (`versioning.json`, sources built for 0.8) and their sources,
 * installed as their JavaScript bundle under `files/paperback/<id>/`. They run in QuickJS,
 * without access to the device or other sources.
 */
internal class PaperbackExtensions(root: File, private val http: OkHttpClient, userAgent: () -> String) {
    private val dir = File(root, "paperback").apply { mkdirs() }
    private val runtime = PaperbackRuntime(PluginRuntime(http, userAgent))

    fun owns(pkg: String) = pkg.startsWith(PKG)

    /** The repository at [base] (ending in `/`) if it is a Paperback one, else null. */
    fun index(base: String, body: String): ExtensionRepository {
        val repo = runCatching { PaperbackRepository.parse(body, base) }.getOrElse { throw IOException("That address isn't an extension repository") }
        if (!PaperbackRepository.isSupported(repo.types)) {
            throw IOException("This Paperback repository is built for ${repo.types.ifBlank { "another version" }}; Sylph runs 0.8 sources")
        }
        return ExtensionRepository(base, repo.sources.map { available(it, base) }, name = base.substringAfter("://").substringBefore('/'))
    }

    private fun available(s: PbListing, base: String) = AvailableExtension(
        name = s.name,
        pkg = PKG + s.id,
        apkUrl = s.bundleUrl(base),
        iconUrl = s.iconUrl(base),
        lang = s.language?.takeIf { it.isNotBlank() } ?: "all",
        code = s.code,
        version = s.version,
        nsfw = s.contentRating.equals("ADULT", true),
        repository = base,
        sources = listOf(s.name),
    )

    /** Saves the bundle (and its icon) and loads it. */
    suspend fun install(extension: AvailableExtension, get: (String) -> ByteArray): InstalledExtension = withContext(Dispatchers.IO) {
        val code = get(extension.apkUrl).toString(Charsets.UTF_8)
        val id = extension.pkg.removePrefix(PKG)
        val target = File(dir, id).apply { mkdirs() }
        val tmp = File(target, "source.js.tmp").apply { writeText(code) }
        // It must load before it replaces what is installed.
        val loaded = load(id, tmp, extension)
        if (loaded.error != null) {
            tmp.delete()
            throw IOException(loaded.error)
        }
        (loaded.sources.singleOrNull() as? PaperbackCatalogueSource)?.close()
        File(target, "source.js").delete()
        if (!tmp.renameTo(File(target, "source.js"))) throw IOException("The source couldn't be saved")
        extension.iconUrl?.let { url -> runCatching { File(target, ICON).writeBytes(get(url)) } }
        File(target, INFO).writeText(
            JSONObject().put("name", extension.name).put("version", extension.version).put("lang", extension.lang)
                .put("nsfw", extension.nsfw).put("repository", extension.repository).toString(),
        )
        loadInstalled(id) ?: throw IOException("The source couldn't be loaded")
    }

    suspend fun loadAll(): List<InstalledExtension> = withContext(Dispatchers.IO) {
        dir.listFiles { f -> f.isDirectory && File(f, "source.js").exists() }.orEmpty().sortedBy { it.name }.mapNotNull { loadInstalled(it.name) }
    }

    private suspend fun loadInstalled(id: String): InstalledExtension? {
        val folder = File(dir, id)
        val bundle = File(folder, "source.js").takeIf { it.exists() } ?: return null
        val meta = runCatching { JSONObject(File(folder, INFO).readText()) }.getOrNull()
        val listing = AvailableExtension(
            name = meta?.optString("name")?.ifBlank { null } ?: id, pkg = PKG + id, apkUrl = "", iconUrl = null,
            lang = meta?.optString("lang")?.ifBlank { null } ?: "all", code = versionCode(meta?.optString("version").orEmpty()),
            version = meta?.optString("version").orEmpty(), nsfw = meta?.optBoolean("nsfw") ?: false,
            repository = meta?.optString("repository").orEmpty(), sources = emptyList(),
        )
        return load(id, bundle, listing)
    }

    private suspend fun load(id: String, bundle: File, listing: AvailableExtension): InstalledExtension {
        val icon = File(dir, "$id/$ICON").takeIf { it.exists() }
        fun result(sources: List<CatalogueSource>, error: String?, version: String = listing.version) = InstalledExtension(
            pkg = PKG + id, name = listing.name, version = version, code = versionCode(version), lang = listing.lang,
            nsfw = listing.nsfw, signature = SIGNATURE, sources = sources, error = error, icon = icon,
        )
        return try {
            val source = runtime.load(bundle.readText(), FileStore(File(dir, "$id/$STATE")), listing.name)
            result(listOf(PaperbackCatalogueSource(source, http)), null, source.info.version.ifBlank { listing.version })
        } catch (e: Exception) {
            result(emptyList(), e.message ?: "${listing.name} couldn't be loaded")
        }
    }

    fun uninstall(pkg: String) {
        File(dir, pkg.removePrefix(PKG)).deleteRecursively()
    }

    /** A source's stored state, as a small JSON file. */
    private class FileStore(private val file: File) : KeyValueStore {
        private val map: MutableMap<String, String> = runCatching {
            val o = JSONObject(file.readText())
            o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
        }.getOrDefault(LinkedHashMap())

        @Synchronized private fun save() {
            runCatching { file.writeText(JSONObject(map as Map<*, *>).toString()) }
        }

        @Synchronized override fun get(key: String) = map[key]
        @Synchronized override fun set(key: String, value: String) {
            map[key] = value
            save()
        }
        @Synchronized override fun delete(key: String) {
            map.remove(key)
            save()
        }
        @Synchronized override fun keys() = map.keys.toList()
        @Synchronized override fun clear() {
            map.clear()
            save()
        }
    }

    companion object {
        const val PKG = "paperback."
        const val SIGNATURE = "paperback"
        private const val ICON = "icon.png"
        private const val INFO = "info.json"
        private const val STATE = "state.json"
    }
}
