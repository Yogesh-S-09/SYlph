package com.msy.sylph.source.lnreader

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** A plugin listed by a repository (an entry of its `plugins.min.json`). */
data class AvailablePlugin(
    val id: String,
    val name: String,
    val site: String,
    /** The language's own name, as the repository gives it ("English", "Español" …). */
    val lang: String,
    val version: String,
    val url: String,
    val iconUrl: String?,
    val repository: String,
)

/** A plugin on the device. */
data class InstalledPlugin(
    val id: String,
    val name: String,
    val site: String,
    val lang: String,
    val version: String,
    val iconUrl: String?,
    /** The repository it was installed from. */
    val repository: String,
    val installedAt: Long,
)

/** A repository the user added, and what it last listed. */
data class PluginRepository(
    val url: String,
    val plugins: List<AvailablePlugin> = emptyList(),
    /** Why the last refresh failed, if it did. */
    val error: String? = null,
    val refreshedAt: Long = 0L,
)

/**
 * LNReader plugins: the repositories the user added, the plugins installed from them and the
 * loaded plugins. Sylph ships no repository. Files under [dir]: `repositories.json`, and per
 * plugin `plugins/<id>/plugin.js`, `meta.json` and `storage.json`.
 */
class LnReaderExtensions(
    private val dir: File,
    private val http: OkHttpClient,
    userAgent: () -> String,
    log: (pluginId: String, level: String, message: String) -> Unit = { _, _, _ -> },
) {
    private val runtime = PluginRuntime(http, userAgent, log)
    private val pluginsDir = File(dir, "plugins")
    private val reposFile = File(dir, "repositories.json")
    private val lock = Mutex()

    private val _repositories = MutableStateFlow(readRepositories())
    val repositories: StateFlow<List<PluginRepository>> = _repositories.asStateFlow()

    private val _installed = MutableStateFlow(readInstalled())
    val installed: StateFlow<List<InstalledPlugin>> = _installed.asStateFlow()

    private val loaded = LinkedHashMap<String, LnPlugin>(4, 0.75f, true)

    /** How many [using] blocks hold each plugin: those stay loaded. */
    private val inUse = HashMap<String, Int>()
    private val loadLock = Mutex()

    /** Every plugin the repositories list, newest version first when several list one. */
    fun available(): List<AvailablePlugin> =
        _repositories.value.flatMap { it.plugins }
            .groupBy { it.id }
            .map { (_, same) -> same.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }!! }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** The newer version a repository offers for [plugin], if any. */
    fun updateFor(plugin: InstalledPlugin): AvailablePlugin? =
        available().firstOrNull { it.id == plugin.id && compareVersions(it.version, plugin.version) > 0 }

    // ------------------------------------------------------------------ repositories

    /** Adds the repository at [url] after reading its list; returns how many plugins it lists. */
    suspend fun addRepository(url: String): Result<Int> = runCatching {
        val clean = url.trim()
        val parsed = clean.toHttpUrlOrNull() ?: throw SourceException("That is not a web address")
        if (_repositories.value.any { it.url == parsed.toString() }) throw SourceException("This repository is already added")
        val plugins = fetchIndex(parsed.toString())
        val repo = PluginRepository(parsed.toString(), plugins, refreshedAt = System.currentTimeMillis())
        lock.withLock {
            _repositories.update { it + repo }
            writeRepositories()
        }
        plugins.size
    }

    suspend fun removeRepository(url: String) = lock.withLock {
        _repositories.update { list -> list.filterNot { it.url == url } }
        writeRepositories()
    }

    /** Reads every repository's list again (a failed one keeps its last list). */
    suspend fun refreshRepositories() = coroutineScope {
        val fresh = _repositories.value.map { repo ->
            async {
                runCatching { fetchIndex(repo.url) }.fold(
                    { repo.copy(plugins = it, error = null, refreshedAt = System.currentTimeMillis()) },
                    { repo.copy(error = it.message ?: "The repository can't be read") },
                )
            }
        }.awaitAll().associateBy { it.url }
        lock.withLock {
            _repositories.update { list -> list.map { fresh[it.url] ?: it } }
            writeRepositories()
        }
    }

    private suspend fun fetchIndex(url: String): List<AvailablePlugin> {
        val text = get(url, MAX_INDEX).decodeToString()
        val array = runCatching { JSONArray(text.trim()) }.getOrNull()
            ?: throw SourceException("This address doesn't list LNReader plugins (it should end in plugins.min.json)")
        val plugins = (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { parseEntry(it, url) } }
        if (plugins.isEmpty() && array.length() > 0) throw SourceException("This address doesn't list LNReader plugins")
        return plugins
    }

    private fun parseEntry(o: JSONObject, repository: String): AvailablePlugin? {
        val id = o.optString("id").trim()
        val url = o.optString("url").trim()
        if (!validId(id) || url.toHttpUrlOrNull() == null) return null
        return AvailablePlugin(
            id = id,
            name = o.optString("name").trim().ifBlank { id },
            site = o.optString("site").trim(),
            lang = cleanLanguage(o.optString("lang")),
            version = o.optString("version").trim().ifBlank { "0" },
            url = url,
            iconUrl = o.optString("iconUrl").trim().takeIf { it.toHttpUrlOrNull() != null },
            repository = repository,
        )
    }

    // ------------------------------------------------------------------ plugins

    /** Downloads [plugin] (installing it or updating it) after checking that it loads. */
    suspend fun install(plugin: AvailablePlugin): Result<InstalledPlugin> = runCatching {
        val code = get(plugin.url, MAX_PLUGIN).decodeToString()
        // Loading it is the check: it must be an LNReader plugin, and the one it claims to be.
        val info = runtime.load(code, MemoryStore(), plugin.name).use { it.info }
        if (info.id != plugin.id) throw SourceException("The file is a different plugin (${info.id}) than ${plugin.name}")
        val installed = InstalledPlugin(
            id = plugin.id,
            name = info.name.ifBlank { plugin.name },
            site = info.site.ifBlank { plugin.site },
            lang = plugin.lang,
            version = info.version.ifBlank { plugin.version },
            iconUrl = plugin.iconUrl,
            repository = plugin.repository,
            installedAt = System.currentTimeMillis(),
        )
        lock.withLock {
            withContext(Dispatchers.IO) {
                val folder = File(pluginsDir, plugin.id).apply { mkdirs() }
                writeAtomically(File(folder, CODE), code)
                writeAtomically(File(folder, META), metaJson(installed, sha256(code)).toString())
            }
            unload(plugin.id)
            _installed.update { list -> (list.filterNot { it.id == plugin.id } + installed).sortedBy { it.name.lowercase() } }
        }
        installed
    }

    /** Removes the plugin and what it stored. Novels added from it stay in the library. */
    suspend fun uninstall(id: String) = lock.withLock {
        unload(id)
        withContext(Dispatchers.IO) { File(pluginsDir, id).deleteRecursively() }
        synchronized(stores) { stores.remove(id) }
        _installed.update { list -> list.filterNot { it.id == id } }
    }

    /**
     * The loaded plugin [id]; the last few used stay loaded. Loading others may unload it, so
     * for calls that must not fail that way (several sources at once), use [using].
     */
    suspend fun plugin(id: String): LnPlugin = loadLock.withLock { load(id) }

    /**
     * Runs [block] with plugin [id], which stays loaded until the block ends, however many
     * other plugins are loaded meanwhile (searching several sources at once).
     */
    suspend fun <T> using(id: String, block: suspend (LnPlugin) -> T): T {
        val plugin = loadLock.withLock { load(id).also { inUse[id] = (inUse[id] ?: 0) + 1 } }
        try {
            return block(plugin)
        } finally {
            withContext(NonCancellable) {
                loadLock.withLock {
                    val left = (inUse[id] ?: 1) - 1
                    if (left > 0) inUse[id] = left else inUse.remove(id)
                    trim()
                }
            }
        }
    }

    /** Under [loadLock]. */
    private suspend fun load(id: String): LnPlugin {
        loaded[id]?.let { return it }
        val meta = _installed.value.firstOrNull { it.id == id }
            ?: throw SourceException("The source \"$id\" isn't installed. Install it again in Browse › Extensions.")
        val folder = File(pluginsDir, id)
        val code = withContext(Dispatchers.IO) { File(folder, CODE).takeIf { it.exists() }?.readText() }
            ?: throw SourceException("${meta.name} is damaged. Install it again in Browse › Extensions.")
        val plugin = runtime.load(code, storeOf(id), meta.name)
        loaded[id] = plugin
        trim(keep = id)
        return plugin
    }

    /** Unloads the least recently used plugins beyond [MAX_LOADED] that nothing holds. Under [loadLock]. */
    private fun trim(keep: String? = null) {
        var excess = loaded.size - MAX_LOADED
        val entries = loaded.entries.iterator()
        while (excess > 0 && entries.hasNext()) {
            val (id, plugin) = entries.next()
            if (id == keep || id in inUse) continue
            entries.remove()
            plugin.close()
            excess--
        }
    }

    /** Plugins loaded now (for tests). */
    internal suspend fun loadedIds(): List<String> = loadLock.withLock { loaded.keys.toList() }

    fun nameOf(id: String): String? = _installed.value.firstOrNull { it.id == id }?.name

    /** Each plugin's storage: one instance, so its settings screen and the plugin never overwrite each other. */
    private val stores = HashMap<String, FileStore>()

    private fun storeOf(id: String): FileStore = synchronized(stores) {
        stores.getOrPut(id) { FileStore(File(File(pluginsDir, id), STORAGE)) }
    }

    /**
     * What the user chose for [setting] of plugin [id], or the plugin's default: a Boolean for a
     * switch, a set of values for checkboxes, otherwise a String.
     */
    suspend fun settingValue(id: String, setting: SourceSetting): Any = withContext(Dispatchers.IO) {
        // Stored as LNReader's storage does it: {"created": …, "value": …}.
        val value = storeOf(id).get(setting.key)
            ?.let { runCatching { JSONObject(it).opt("value") }.getOrNull() }
            ?.takeUnless { it == JSONObject.NULL }
        when (setting) {
            is SourceSetting.Switch -> value as? Boolean ?: value?.toString()?.toBooleanStrictOrNull() ?: setting.default
            is SourceSetting.Checkboxes -> (value as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
                ?: setting.default
            is SourceSetting.Text -> value?.toString() ?: setting.default
            is SourceSetting.Select -> value?.toString() ?: setting.default
        }
    }

    /** Saves [value] (as [settingValue] gives it) for [setting] of plugin [id], and reloads the plugin. */
    suspend fun setSetting(id: String, setting: SourceSetting, value: Any) {
        val json: Any = if (value is Set<*>) JSONArray(value.map { it.toString() }) else value
        withContext(Dispatchers.IO) {
            storeOf(id).set(setting.key, JSONObject().put("created", System.currentTimeMillis()).put("value", json).toString())
        }
        // Most plugins read their settings once, when they load.
        unload(id)
    }

    private suspend fun unload(id: String) = loadLock.withLock { loaded.remove(id)?.close() }

    // ------------------------------------------------------------------ files

    private suspend fun get(url: String, limit: Long): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("The server answered HTTP ${r.code}")
            val length = r.body.contentLength()
            if (length > limit) throw IOException("The file is too large")
            r.body.bytes().also { if (it.size > limit) throw IOException("The file is too large") }
        }
    }

    private fun readRepositories(): List<PluginRepository> = runCatching {
        if (!reposFile.exists()) return emptyList()
        val array = JSONArray(reposFile.readText())
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val plugins = o.optJSONArray("plugins")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { e -> parseEntry(e, url) } } }
            PluginRepository(url, plugins.orEmpty(), o.optString("error").takeIf { it.isNotBlank() }, o.optLong("refreshedAt"))
        }
    }.getOrDefault(emptyList())

    private fun writeRepositories() {
        val array = JSONArray()
        for (repo in _repositories.value) {
            array.put(
                JSONObject()
                    .put("url", repo.url)
                    .put("refreshedAt", repo.refreshedAt)
                    .put("error", repo.error ?: "")
                    .put("plugins", JSONArray(repo.plugins.map { p ->
                        JSONObject().put("id", p.id).put("name", p.name).put("site", p.site).put("lang", p.lang)
                            .put("version", p.version).put("url", p.url).put("iconUrl", p.iconUrl ?: "")
                    })),
            )
        }
        dir.mkdirs()
        writeAtomically(reposFile, array.toString())
    }

    private fun readInstalled(): List<InstalledPlugin> =
        pluginsDir.listFiles().orEmpty().mapNotNull { folder ->
            runCatching {
                val o = JSONObject(File(folder, META).readText())
                if (!File(folder, CODE).exists()) return@runCatching null
                InstalledPlugin(
                    id = o.getString("id"),
                    name = o.optString("name"),
                    site = o.optString("site"),
                    lang = o.optString("lang"),
                    version = o.optString("version"),
                    iconUrl = o.optString("iconUrl").takeIf { it.isNotBlank() },
                    repository = o.optString("repository"),
                    installedAt = o.optLong("installedAt"),
                )
            }.getOrNull()
        }.sortedBy { it.name.lowercase() }

    private fun metaJson(p: InstalledPlugin, sha256: String) = JSONObject()
        .put("id", p.id).put("name", p.name).put("site", p.site).put("lang", p.lang).put("version", p.version)
        .put("iconUrl", p.iconUrl ?: "").put("repository", p.repository).put("installedAt", p.installedAt).put("sha256", sha256)

    private class MemoryStore : KeyValueStore {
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

    companion object {
        private const val CODE = "plugin.js"
        private const val META = "meta.json"
        private const val STORAGE = "storage.json"
        private const val MAX_LOADED = 3
        private const val MAX_INDEX = 20L * 1024 * 1024
        private const val MAX_PLUGIN = 5L * 1024 * 1024

        /** Ids become folder names. */
        internal fun validId(id: String) = id.isNotEmpty() && id.length <= 100 && id.all { it.isLetterOrDigit() || it in "._-" } && id != "." && id != ".."

        /** Repositories write some language names with direction marks around them. */
        internal fun cleanLanguage(lang: String) = lang.filterNot { it == '‎' || it == '‏' || it == '‪' || it == '‬' }.trim()

        /** Compares "2.3.5"-style versions part by part (numbers as numbers). */
        fun compareVersions(a: String, b: String): Int {
            val x = a.split('.', '-', '+')
            val y = b.split('.', '-', '+')
            for (i in 0 until maxOf(x.size, y.size)) {
                val p = x.getOrNull(i).orEmpty()
                val q = y.getOrNull(i).orEmpty()
                val c = when {
                    p.toIntOrNull() != null && q.toIntOrNull() != null -> p.toInt().compareTo(q.toInt())
                    else -> p.compareTo(q)
                }
                if (c != 0) return c
            }
            return 0
        }

        private fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** A plugin's storage in one JSON file, written on every change (plugins store little). */
internal class FileStore(private val file: File) : KeyValueStore {
    private var map: MutableMap<String, String>? = null

    @Synchronized
    private fun values(): MutableMap<String, String> = map ?: runCatching {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associateWithTo(LinkedHashMap()) { o.getString(it) }
    }.getOrElse { LinkedHashMap() }.also { map = it }

    @Synchronized
    override fun get(key: String): String? = values()[key]

    @Synchronized
    override fun set(key: String, value: String) {
        values()[key] = value
        save()
    }

    @Synchronized
    override fun delete(key: String) {
        if (values().remove(key) != null) save()
    }

    @Synchronized
    override fun keys(): List<String> = values().keys.toList()

    @Synchronized
    override fun clear() {
        values().clear()
        save()
    }

    private fun save() {
        file.parentFile?.mkdirs()
        writeAtomically(file, JSONObject(values() as Map<*, *>).toString())
    }
}

/** Writes through a temporary file, so a crash never leaves half a file. */
internal fun writeAtomically(file: File, text: String) {
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) {
        file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }
}
