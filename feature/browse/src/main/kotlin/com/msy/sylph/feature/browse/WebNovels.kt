package com.msy.sylph.feature.browse

import android.webkit.CookieManager
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.OnlineChapter
import com.msy.sylph.core.data.OnlineNovel
import com.msy.sylph.core.data.OnlineNovels
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.source.lnreader.LnPlugin
import com.msy.sylph.source.lnreader.LnReaderExtensions
import com.msy.sylph.source.lnreader.SourceNovel
import com.msy.sylph.source.lnreader.SourceSetting
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** A book being moved to another source (see [WebNovels.migrate]). */
sealed interface MigrationState {
    data class Running(val title: String) : MigrationState
    data class Failed(val message: String) : MigrationState
    data class Done(val from: String, val to: String, val title: String, val replaced: Boolean) : MigrationState
}

/** A novel being added from a source to the library. */
sealed interface AddState {
    data object Running : AddState
    data class Failed(val message: String) : AddState
    data class Done(val bookKey: String) : AddState
}

/**
 * Web novels in Browse: the LNReader plugins (see [LnReaderExtensions]) and adding their
 * novels to the library, where they are read and listened to like EPUBs. Adding runs in the
 * app's scope, so it finishes when the screen is left.
 */
class WebNovels(
    val extensions: LnReaderExtensions,
    private val novels: PluginNovels,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    /** The browser user agent plugins and Sylph's web pages both use (bot checks tie their cookie to it). */
    val userAgent: () -> String,
    /** Mihon sources (comics), when their extensions are supported. */
    val tachiyomi: TachiyomiNovels? = null,
    /** Aniyomi sources (anime). */
    val aniyomi: TachiyomiNovels? = null,
) {
    /** The Mihon or Aniyomi sources [source] belongs to; null for LNReader's. */
    fun extensionSourcesOf(source: String): TachiyomiNovels? = listOfNotNull(tachiyomi, aniyomi).firstOrNull { it.owns(source) }

    private val _adding = MutableStateFlow<Map<String, AddState>>(emptyMap())

    /** By library key. */
    val adding: StateFlow<Map<String, AddState>> = _adding.asStateFlow()

    /** Keys of the books in the library. */
    val libraryKeys: Flow<Set<String>> = library.library.map { books -> books.mapTo(HashSet()) { it.key } }

    /** The library's books (the Migrate tab lists them by source). */
    val libraryBooks: Flow<List<LibraryBook>> = library.library

    private val _migration = MutableStateFlow<MigrationState?>(null)

    /** The migration running or just finished, if any. */
    val migration: StateFlow<MigrationState?> = _migration.asStateFlow()

    /**
     * Moves the library book [from] to the novel at [path] of [source], like Mihon: adds the
     * novel (unless it is in the library already), carries over what [options] say, and with
     * [replace] removes [from] ("Migrate"; otherwise "Copy" keeps both). Runs in the app's
     * scope; [migration] tells how it went.
     */
    fun migrate(from: String, source: String, path: String, title: String, options: LibraryRepository.MigrationOptions, replace: Boolean) {
        if (_migration.value is MigrationState.Running) return
        _migration.value = MigrationState.Running(title)
        scope.launch {
            _migration.value = try {
                val to = keyOf(source, path)
                if (to == from) throw IllegalArgumentException("That is the novel being migrated")
                if (library.library.first().none { it.key == to }) {
                    val novel = extensionSourcesOf(source)?.novel(source, path) ?: run {
                        novels.novel(source, path)
                    }
                    if (novel.chapters.isEmpty()) throw IOException("The source lists no chapters for this book")
                    library.addOnline(source, path, novel)
                }
                library.migrate(from, to, options, replace)
                MigrationState.Done(from, to, title, replace)
            } catch (e: CancellationException) {
                _migration.value = null
                throw e
            } catch (e: Exception) {
                MigrationState.Failed(e.message ?: "The novel couldn't be migrated")
            }
        }
    }

    /** The finished migration was shown. */
    fun migrationShown() {
        if (_migration.value !is MigrationState.Running) _migration.value = null
    }

    fun keyOf(source: String, path: String) = library.onlineKey(source, path)

    /** The novel's page at its source: details and (the first page of) its chapters. */
    suspend fun preview(source: String, path: String): SourceNovel = extensions.using(source) { it.novel(path) }

    /** Where the novel is on its site. */
    suspend fun webUrl(source: String, path: String): String? = novels.webUrl(source, path, isNovel = true)

    /**
     * Adds the novel at [path] of [source] to the library: its details and whole chapter list
     * (chapters themselves are fetched when they are read or listened to). [preview], the
     * novel's page if it was just read, saves reading it again.
     */
    /**
     * Opens a series from a source without adding it, as TachiyomiSY does: its details and
     * chapters are kept (outside the library) so it can be read; returns its key.
     */
    suspend fun openBrowsed(source: String, path: String): String {
        val key = keyOf(source, path)
        if (library.book(key).first() != null) return key
        val novel = extensionSourcesOf(source)?.novel(source, path) ?: run {
            novels.novel(source, path)
        }
        return library.addOnline(source, path, novel, inLibrary = false)
    }

    fun addToLibrary(source: String, path: String, preview: SourceNovel? = null) {
        val key = keyOf(source, path)
        if (_adding.value[key] == AddState.Running) return
        set(key, AddState.Running)
        scope.launch {
            try {
                val novel = when {
                    extensionSourcesOf(source) != null -> extensionSourcesOf(source)!!.novel(source, path)
                    preview != null -> novels.complete(source, path, preview)
                    else -> novels.novel(source, path)
                }
                if (novel.chapters.isEmpty()) throw IOException("The source lists no chapters for this novel")
                library.addOnline(source, path, novel)
                set(key, AddState.Done(key))
            } catch (e: CancellationException) {
                set(key, null)
                throw e
            } catch (e: Exception) {
                set(key, AddState.Failed(e.message ?: "The novel couldn't be added"))
            }
        }
    }

    fun clear(key: String) = set(key, null)

    private var saving: Job? = null

    /** Saves a source's setting, in the app's scope (closing the screen doesn't lose it), in order. */
    fun saveSetting(sourceId: String, setting: SourceSetting, value: Any) {
        val previous = saving
        saving = scope.launch {
            previous?.join()
            runCatching { extensions.setSetting(sourceId, setting, value) }
        }
    }

    /** Waits until the settings changed so far are saved. */
    suspend fun settingsSaved() {
        saving?.join()
    }

    private fun set(key: String, state: AddState?) =
        _adding.update { if (state == null) it - key else it + (key to state) }
}

/** The library's way to the plugins: novels with all their chapters, chapter text, covers. */
class PluginNovels(
    private val extensions: () -> LnReaderExtensions,
    private val http: OkHttpClient,
    private val userAgent: () -> String,
) : OnlineNovels {

    override suspend fun novel(source: String, path: String, memo: String?): OnlineNovel =
        extensions().using(source) { plugin -> complete(plugin, path, plugin.novel(path)) }

    /** [novel] with its whole chapter list: the other pages of it, for sources that page it. */
    suspend fun complete(source: String, path: String, novel: SourceNovel): OnlineNovel =
        extensions().using(source) { plugin -> complete(plugin, path, novel) }

    private suspend fun complete(plugin: LnPlugin, path: String, novel: SourceNovel): OnlineNovel {
        val pages = novel.totalPages ?: 1
        // Paged chapter lists: the novel's page has the first page; the others are asked for.
        val chapters = if (plugin.info.pagedChapters && (pages > 1 || novel.chapters.isEmpty())) {
            val first = novel.chapters.ifEmpty { plugin.chapterPage(path, "1") }
            first + (2..pages).flatMap { plugin.chapterPage(path, it.toString()) }
        } else {
            novel.chapters
        }
        return novel.toOnline(chapters.distinctBy { it.path }.map { OnlineChapter(it.path, it.name, it.chapterNumber?.toFloat(), it.releaseTime) })
    }

    override suspend fun chapter(source: String, path: String): String = extensions().using(source) { it.chapter(path) }

    override suspend fun cover(source: String, url: String): ByteArray? = withContext(Dispatchers.IO) {
        // The source's own headers (some send their own User-Agent) go after the browser's.
        if (url.startsWith("data:")) return@withContext decodeDataUri(url)
        val headers = runCatching { extensions().using(source) { it.info.imageHeaders } }.getOrDefault(emptyMap())
        val request = Request.Builder().url(url)
            .header("User-Agent", userAgent())
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        runCatching {
            http.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.bytes() else null }
        }.getOrNull()
    }

    override fun sourceName(source: String): String? = extensions().nameOf(source)

    override fun sourceIcon(source: String): String? = extensions().installed.value.firstOrNull { it.id == source }?.iconUrl

    override fun sourceLanguage(source: String): String? =
        extensions().installed.value.firstOrNull { it.id == source }?.lang?.let(::languageCode)

    override suspend fun webUrl(source: String, path: String, isNovel: Boolean): String? =
        extensions().using(source) { it.webUrl(path, isNovel) }

    private fun decodeDataUri(uri: String): ByteArray? {
        val comma = uri.indexOf(',').takeIf { it > 0 } ?: return null
        val meta = uri.substring(5, comma)
        val data = uri.substring(comma + 1)
        return runCatching {
            if (meta.endsWith(";base64")) java.util.Base64.getDecoder().decode(data) else java.net.URLDecoder.decode(data, "UTF-8").toByteArray()
        }.getOrNull()
    }
}

internal fun SourceNovel.toOnline(chapters: List<OnlineChapter>) = OnlineNovel(
    title = name,
    authors = listOfNotNull(author).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    coverUrl = cover,
    description = summary,
    genres = genres,
    status = statusOf(status),
    chapters = chapters,
)

/** LNReader's NovelStatus values. */
internal fun statusOf(status: String?): EntryStatus = when (status?.trim()?.lowercase()) {
    "ongoing", "publishing" -> EntryStatus.ONGOING
    "completed", "publishing finished" -> EntryStatus.COMPLETED
    "on hiatus", "hiatus" -> EntryStatus.HIATUS
    "cancelled", "canceled", "inactive" -> EntryStatus.CANCELLED
    else -> EntryStatus.UNKNOWN
}

/**
 * Cookies shared with WebViews: a site's bot check passed in Sylph's browser (Cloudflare's
 * "Just a moment…") lets plugin requests through too. Falls back to memory if the device has
 * no WebView.
 */
class WebViewCookieJar : CookieJar {
    private val manager: CookieManager? by lazy { runCatching { CookieManager.getInstance() }.getOrNull() }
    private val memory = HashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val m = manager
        if (m == null) {
            synchronized(memory) {
                val list = memory.getOrPut(url.host) { mutableListOf() }
                list.removeAll { old -> cookies.any { it.name == old.name } }
                list += cookies
            }
            return
        }
        for (cookie in cookies) m.setCookie(url.toString(), cookie.toString())
        m.flush()
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val m = manager ?: return synchronized(memory) { memory[url.host].orEmpty().filter { it.matches(url) } }
        val header = m.getCookie(url.toString()) ?: return emptyList()
        return header.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
    }
}

/**
 * A language code ("en") for a plugin's language as LNReader names it ("English"); names
 * that aren't languages ("Multi") are kept short.
 */
internal fun languageCode(name: String): String? {
    val n = name.trim().takeIf { it.isNotEmpty() } ?: return null
    if (n.length <= 3) return n.lowercase()
    val english = java.util.Locale.ENGLISH
    return java.util.Locale.getAvailableLocales()
        .firstOrNull { it.getDisplayLanguage(english).equals(n, ignoreCase = true) || it.getDisplayLanguage(it).equals(n, ignoreCase = true) }
        ?.language?.takeIf { it.isNotEmpty() }
        ?: n.take(3).lowercase()
}

/** Headers for a source's cover images: the browser's User-Agent, unless the source sends its own. */
internal fun coverHeaders(source: Map<String, String>, userAgent: String): Map<String, String> =
    if (source.keys.any { it.equals("User-Agent", ignoreCase = true) }) source else mapOf("User-Agent" to userAgent) + source
