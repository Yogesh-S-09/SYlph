package com.msy.sylph.source.tachiyomi

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.Enumeration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.fullType

/** An extension a repository offers. */
data class AvailableExtension(
    val name: String,
    val pkg: String,
    val apkUrl: String,
    val iconUrl: String?,
    val lang: String,
    val code: Long,
    val version: String,
    val nsfw: Boolean,
    val repository: String,
    val sources: List<String>,
    /** Its sources by id (to name the source of a series whose extension isn't installed). */
    val sourceIds: Map<Long, String> = emptyMap(),
)

/**
 * A repository: its address (ending in `/`), name and extensions, or why it couldn't be read.
 * [signingKey] (SHA-256 of the certificate its extensions are signed with) when it says.
 */
data class ExtensionRepository(
    val url: String,
    val extensions: List<AvailableExtension> = emptyList(),
    val error: String? = null,
    val refreshedAt: Long = 0,
    val name: String? = null,
    val signingKey: String? = null,
)

/** An extension installed in Sylph, with the sources it gave (none if it failed to load). */
data class InstalledExtension(
    val pkg: String,
    val name: String,
    val version: String,
    val code: Long,
    val lang: String,
    val nsfw: Boolean,
    /** SHA-256 of its signing certificate. */
    val signature: String,
    val sources: List<CatalogueSource>,
    val error: String? = null,
    /** The extension's own logo, taken from its APK (null if it has none). */
    val icon: File? = null,
) {
    /** The logo as an address images load from. */
    val iconUrl: String? get() = icon?.let { android.net.Uri.fromFile(it).toString() }
}

/**
 * Mihon extensions (APKs built against Mihon's source API, `tachiyomi.extension`), installed
 * privately: the APK is kept in Sylph's files, read-only, and loaded from there with its own
 * class loader. There is no system install and no permission to install apps. Repositories
 * (`index.min.json`) are added by the user; Sylph ships none.
 *
 * Extensions run as code inside Sylph, unlike LNReader plugins in their JavaScript sandbox:
 * install only what you trust. An update signed by another key is refused.
 */
class TachiyomiExtensions(
    context: Context,
    http: OkHttpClient,
    userAgent: () -> String,
    /** Mihon's comics extensions, or Aniyomi's anime ones (kept apart, with their own repositories). */
    val flavor: ExtensionFlavor = ExtensionFlavor.MIHON,
) {
    private val app = context.applicationContext as Application
    private val dir = File(app.filesDir, flavor.folder).apply { mkdirs() }
    private val apkDir = File(dir, "extensions").apply { mkdirs() }
    private val iconDir = File(dir, "icons").apply { mkdirs() }
    private val reposFile = File(dir, "repositories.json")
    private val http = http.newBuilder().build()
    private val lock = Mutex()

    /** The client extensions get (`network.client`). */
    val network = NetworkHelper(http, userAgent)

    /** Paperback 0.8 sources (JavaScript), installed and listed beside Mihon's. */
    private val paperback by lazy { PaperbackExtensions(app.filesDir, network.client, userAgent) }

    private val _repositories = MutableStateFlow(readRepositories())
    val repositories: StateFlow<List<ExtensionRepository>> = _repositories.asStateFlow()

    private val _installed = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val installed: StateFlow<List<InstalledExtension>> = _installed.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** Installed extensions have been loaded (sources can be looked up). */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        setUpInjekt(app, network)
    }

    /** Loads the installed extensions (once, at start, off the main thread). */
    suspend fun loadInstalled() = lock.withLock {
        val list = withContext(Dispatchers.IO) {
            // Installs cut short (the app closed while one downloaded) leave a .tmp behind.
            dir.listFiles { f -> f.name.endsWith(".apk.tmp") }?.forEach { it.delete() }
            apkDir.listFiles { f -> f.extension == "apk" }.orEmpty().sortedBy { it.name }.map { load(it) }
        }
        val scripts = if (flavor == ExtensionFlavor.MIHON) runCatching { paperback.loadAll() }.getOrDefault(emptyList()) else emptyList()
        _installed.value = (list + scripts).sortedBy { it.name.lowercase() }
        _loaded.value = true
    }

    /** Every source of the installed extensions. */
    fun sources(): List<CatalogueSource> = _installed.value.flatMap { it.sources }

    fun source(id: Long): CatalogueSource? = _installed.value.firstNotNullOfOrNull { e -> e.sources.firstOrNull { it.id == id } }

    /**
     * The headers of the installed source whose site [url] is on (its User-Agent above all),
     * for a WebView opened there: a check passed in WebView sets cookies the source's own
     * requests only keep when they come from the same browser, as in Mihon's WebView.
     */
    fun webHeaders(url: String): Map<String, String>? {
        val host = url.toHttpUrlOrNull()?.host ?: return null
        fun matches(base: String?) = base?.toHttpUrlOrNull()?.host?.let { b -> b == host || host.endsWith(".$b") || b.endsWith(".$host") } == true
        for (s in sources()) {
            val headers = when {
                s is eu.kanade.tachiyomi.source.online.HttpSource && matches(runCatching { s.baseUrl }.getOrNull()) -> runCatching { s.headers }.getOrNull()
                s is AnimeCatalogueAdapter && matches(s.baseUrl) -> s.headers
                else -> null
            } ?: continue
            return headers.names().associateWith { headers[it].orEmpty() }
        }
        return null
    }

    fun extensionOf(sourceId: Long): InstalledExtension? = _installed.value.firstOrNull { e -> e.sources.any { it.id == sourceId } }

    /** Every extension the repositories list, the newest when several do. */
    fun available(): List<AvailableExtension> =
        _repositories.value.flatMap { it.extensions }
            .groupBy { it.pkg }
            .map { (_, same) -> same.maxBy { it.code } }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    fun updateFor(e: InstalledExtension): AvailableExtension? = available().firstOrNull { it.pkg == e.pkg && it.code > e.code }

    // ------------------------------------------------------------------ repositories

    suspend fun addRepository(address: String): Result<Int> = runCatching {
        val url = normalize(address)
        if (_repositories.value.any { it.url == url }) throw IOException("This repository is already added")
        val index = fetchIndex(url)
        lock.withLock {
            _repositories.update { it + index.copy(refreshedAt = System.currentTimeMillis()) }
            saveRepositories()
        }
        index.extensions.size
    }

    suspend fun removeRepository(url: String) = lock.withLock {
        _repositories.update { list -> list.filterNot { it.url == url } }
        saveRepositories()
    }

    suspend fun refreshRepositories() {
        val fresh = _repositories.value.map { repo ->
            runCatching { fetchIndex(repo.url) }.fold(
                { it.copy(refreshedAt = System.currentTimeMillis()) },
                { repo.copy(error = it.message ?: "couldn't be read") },
            )
        }
        lock.withLock {
            _repositories.update { old -> old.map { r -> fresh.firstOrNull { it.url == r.url } ?: r } }
            saveRepositories()
        }
    }

    /**
     * The repository's list: `index.json` (Mihon 0.20+), else the older `index.min.json`, else
     * a Paperback repository's `versioning.json`.
     */
    private suspend fun fetchIndex(base: String): ExtensionRepository = withContext(Dispatchers.IO) {
        val supported = flavor::supports
        runCatching { JSONObject(get(base + "index.json").toString(Charsets.UTF_8)) }.getOrNull()
            ?.takeIf { it.has("extensionList") }
            ?.let { return@withContext RepositoryIndex.parseV2(it, base, supported) }
        val mihon = runCatching { get(base + "index.min.json").toString(Charsets.UTF_8) }
        mihon.getOrNull()?.let { body -> runCatching { JSONArray(body) }.getOrNull() }
            ?.let { return@withContext ExtensionRepository(base, RepositoryIndex.parse(it, base, supported)) }
        if (flavor != ExtensionFlavor.MIHON) {
            throw mihon.exceptionOrNull()?.takeIf { it is IOException && "answered" !in it.message.orEmpty() }
                ?: IOException("That address isn't an Aniyomi extension repository")
        }
        val versioning = runCatching { get(base + "versioning.json").toString(Charsets.UTF_8) }.getOrNull()
            ?: throw mihon.exceptionOrNull()?.takeIf { it is IOException && "answered" !in it.message.orEmpty() }
                ?: IOException("That address isn't a Mihon or Paperback extension repository")
        paperback.index(base, versioning)
    }

    // ------------------------------------------------------------------ install

    /** Downloads, checks and loads [extension]; an update must be signed like the installed one. */
    suspend fun install(extension: AvailableExtension): Result<InstalledExtension> = runCatching {
        if (flavor == ExtensionFlavor.MIHON && paperback.owns(extension.pkg)) {
            return@runCatching lock.withLock {
                val final = paperback.install(extension, ::get)
                _installed.value.firstOrNull { it.pkg == extension.pkg }?.sources?.forEach { (it as? PaperbackCatalogueSource)?.close() }
                _installed.update { list -> (list.filterNot { it.pkg == extension.pkg } + final).sortedBy { it.name.lowercase() } }
                final
            }
        }
        val bytes = withContext(Dispatchers.IO) { get(extension.apkUrl) }
        lock.withLock {
            withContext(Dispatchers.IO) {
                val target = File(apkDir, extension.pkg + ".apk")
                val tmp = File(dir, extension.pkg + ".apk.tmp")
                tmp.writeBytes(bytes)
                tmp.setReadOnly()
                val loaded = load(tmp)
                if (loaded.error != null) {
                    tmp.delete()
                    throw IOException(loaded.error)
                }
                if (loaded.pkg != extension.pkg) {
                    tmp.delete()
                    throw IOException("The file is a different extension (${loaded.pkg})")
                }
                val key = _repositories.value.firstOrNull { it.url == extension.repository }?.signingKey
                if (key != null && !key.equals(loaded.signature, ignoreCase = true)) {
                    tmp.delete()
                    throw IOException("${extension.name} isn't signed with its repository's key, so it wasn't installed")
                }
                val old = _installed.value.firstOrNull { it.pkg == extension.pkg }
                if (old != null && old.signature != loaded.signature) {
                    tmp.delete()
                    throw IOException("This update is signed by someone else. Remove the extension first if you trust it.")
                }
                target.setWritable(true)
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("The extension couldn't be saved")
                target.setReadOnly()
                // Loaded again from where it now lives.
                val final = load(target)
                _installed.update { list -> (list.filterNot { it.pkg == extension.pkg } + final).sortedBy { it.name.lowercase() } }
                final
            }
        }
    }

    suspend fun uninstall(pkg: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            if (flavor == ExtensionFlavor.MIHON && paperback.owns(pkg)) {
                _installed.value.firstOrNull { it.pkg == pkg }?.sources?.forEach { (it as? PaperbackCatalogueSource)?.close() }
                paperback.uninstall(pkg)
            } else {
                File(apkDir, "$pkg.apk").apply { setWritable(true) }.delete()
            }
        }
        _installed.update { list -> list.filterNot { it.pkg == pkg } }
    }

    // ------------------------------------------------------------------ loading

    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    private fun load(apk: File): InstalledExtension {
        val pm = app.packageManager
        val flags = PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info: PackageInfo = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: return broken(apk, "Not an Android package")
        val appInfo = info.applicationInfo ?: return broken(apk, "Not an extension")
        appInfo.sourceDir = apk.absolutePath
        appInfo.publicSourceDir = apk.absolutePath
        val meta = appInfo.metaData
        val name = meta?.getString(META_ANIYOMI_NAME)?.takeIf { flavor == ExtensionFlavor.ANIYOMI }
            ?: pm.getApplicationLabel(appInfo).toString().removePrefix("Tachiyomi: ").removePrefix("Mihon: ").removePrefix("Aniyomi: ")
        val version = info.versionName.orEmpty()
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        val nsfw = meta?.getInt(flavor.metaNsfw, 0) == 1 || (flavor == ExtensionFlavor.ANIYOMI && (meta?.getInt(META_ANIYOMI_WARNING, 0) ?: 0) > 0)
        val signature = signatureOf(info)
        val lang = info.packageName.split(".").getOrNull(4) ?: ""
        val icon = iconOf(info.packageName, appInfo, code)
        fun result(sources: List<CatalogueSource>, error: String?) =
            InstalledExtension(info.packageName, name, version, code, lang, nsfw, signature, sources, error, icon)

        if (info.reqFeatures.orEmpty().none { it.name == flavor.feature }) return result(emptyList(), "$name isn't ${flavor.article} extension")
        val lib = (meta?.getInt(META_ANIYOMI_LIB, 0)?.takeIf { it > 0 && flavor == ExtensionFlavor.ANIYOMI }?.toDouble())
            ?: flavor.libraryOf(version) ?: return result(emptyList(), "$name has no extension library version ($version)")
        if (lib !in flavor.libraries) {
            return result(emptyList(), "$name needs extension library $lib; Sylph supports ${flavor.libraries.start}–${flavor.libraries.endInclusive}")
        }
        val classes = meta?.getString(flavor.metaClass)?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.map { if (it.startsWith('.')) info.packageName + it else it }
            ?: return result(emptyList(), "$name names no source")
        return try {
            val loader = ChildFirstPathClassLoader(apk.absolutePath, null, app.classLoader)
            val sources = classes.flatMap { className ->
                when (val instance = Class.forName(className, false, loader).getDeclaredConstructor().newInstance()) {
                    is Source -> listOf(instance)
                    is SourceFactory -> instance.createSources()
                    // Aniyomi's anime sources, seen through Mihon's API.
                    is AnimeSource -> listOf(instance).filterIsInstance<AnimeCatalogueSource>().map(AnimeCatalogueAdapter::of)
                    is AnimeSourceFactory -> instance.createSources().filterIsInstance<AnimeCatalogueSource>().map(AnimeCatalogueAdapter::of)
                    else -> throw IOException("$className isn't a source")
                }
            }.filterIsInstance<CatalogueSource>()
            result(sources, if (sources.isEmpty()) "$name has no sources Sylph can browse" else null)
        } catch (e: LinkageError) {
            result(emptyList(), "$name needs parts of ${flavor.app} that Sylph doesn't have: ${e.message}")
        } catch (e: Exception) {
            result(emptyList(), "$name couldn't be loaded: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** The APK's launcher icon, saved once per version as `icons/<package>.png`. */
    private fun iconOf(pkg: String, appInfo: android.content.pm.ApplicationInfo, code: Long): File? = runCatching {
        val file = File(iconDir, "$pkg-$code.png")
        if (!file.exists()) {
            iconDir.listFiles { f -> f.name.startsWith("$pkg-") }?.forEach { it.delete() }
            val drawable = app.packageManager.getApplicationIcon(appInfo)
            val size = 96
            val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        file
    }.getOrNull()

    /**
     * A source that isn't installed, named from the repositories: its name and the extension
     * that has it; null if no repository lists it.
     */
    fun sourceInRepositories(id: Long): Pair<String, AvailableExtension>? =
        available().firstNotNullOfOrNull { e -> e.sourceIds[id]?.let { it to e } }

    /** Whether some repository's list predates source ids (Sylph 0.6.5): it needs checking again. */
    fun repositoriesLackIds(): Boolean = _repositories.value.any { r -> r.extensions.isNotEmpty() && r.extensions.all { it.sourceIds.isEmpty() } && r.extensions.none { it.pkg.startsWith("paperback.") } }

    /** A source's extension logo, for lists of sources. */
    fun iconUrlFor(sourceId: Long): String? = extensionOf(sourceId)?.iconUrl

    private fun broken(apk: File, why: String) = InstalledExtension(apk.nameWithoutExtension, apk.nameWithoutExtension, "", 0, "", false, "", emptyList(), why)

    @Suppress("DEPRECATION")
    private fun signatureOf(info: PackageInfo): String {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            info.signatures
        }
        val first = signatures?.firstOrNull() ?: return ""
        return MessageDigest.getInstance("SHA-256").digest(first.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    // ------------------------------------------------------------------ files

    private fun get(url: String): ByteArray {
        val request = Request.Builder().url(url).header("User-Agent", network.defaultUserAgentProvider()).build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("The server answered ${r.code} for $url")
            return r.body.bytes()
        }
    }

    private fun readRepositories(): List<ExtensionRepository> = runCatching {
        val array = JSONArray(reposFile.readText())
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val url = o.getString("url")
            ExtensionRepository(
                url = url,
                extensions = o.optJSONArray("index")?.let { RepositoryIndex.fromJson(it, url) }.orEmpty(),
                refreshedAt = o.optLong("refreshedAt"),
                name = o.optString("name").ifEmpty { null },
                signingKey = o.optString("signingKey").ifEmpty { null },
            )
        }
    }.getOrDefault(emptyList())

    private fun saveRepositories() {
        val array = JSONArray()
        for (r in _repositories.value) {
            array.put(
                JSONObject().put("url", r.url).put("refreshedAt", r.refreshedAt).put("index", RepositoryIndex.toJson(r.extensions))
                    .apply {
                        r.name?.let { put("name", it) }
                        r.signingKey?.let { put("signingKey", it) }
                    },
            )
        }
        reposFile.writeText(array.toString())
    }

    companion object {
        const val FEATURE = "tachiyomi.extension"
        private const val META_ANIYOMI_NAME = "aniyomix.name"
        private const val META_ANIYOMI_LIB = "aniyomix.extensionLib"
        private const val META_ANIYOMI_WARNING = "aniyomix.contentWarning"

        /** The repository's base address, from the `index.min.json` address or the folder's. */
        fun normalize(address: String): String {
            val a = address.trim().let { if ("://" in it) it else "https://$it" }
            return when {
                a.endsWith("index.min.json") -> a.removeSuffix("index.min.json")
                a.endsWith("index.json") -> a.removeSuffix("index.json")
                a.endsWith("repo.json") -> a.removeSuffix("repo.json")
                a.endsWith("versioning.json") -> a.removeSuffix("versioning.json")
                else -> a.trimEnd('/') + "/"
            }
        }

        private var injektReady = false

        /** What extensions ask Injekt for: the application, the network and a JSON parser. */
        @Synchronized
        private fun setUpInjekt(app: Application, network: NetworkHelper) {
            if (injektReady) return
            injektReady = true
            Injekt.addSingleton(app)
            // Mihon's ConfigurableSource reads its preferences through Injekt.get<Context>().
            Injekt.addSingleton(fullType<Context>(), app)
            Injekt.addSingleton(network)
            Injekt.addSingletonFactory {
                Json {
                    ignoreUnknownKeys = true
                    explicitNulls = false
                }
            }
        }
    }
}

/** Mihon's comics extensions or Aniyomi's anime ones: where they're kept and how they're told apart. */
enum class ExtensionFlavor(
    val folder: String,
    val feature: String,
    val metaClass: String,
    val metaNsfw: String,
    val libraries: ClosedFloatingPointRange<Double>,
    val app: String,
    val article: String,
) {
    MIHON("tachiyomi", "tachiyomi.extension", "tachiyomi.extension.class", "tachiyomi.extension.nsfw", LibraryVersion.SUPPORTED, "Mihon", "a Mihon"),

    /** extensions-lib 14 to 17 (`16.12` is library 16, extension version 12), as Aniyomi runs. */
    ANIYOMI("aniyomi", "tachiyomi.animeextension", "tachiyomi.animeextension.class", "tachiyomi.animeextension.nsfw", 14.0..17.0, "Aniyomi", "an Aniyomi"),
    ;

    fun libraryOf(versionName: String): Double? = LibraryVersion.of(versionName)

    fun supports(versionName: String): Boolean = libraryOf(versionName)?.let { it in libraries } ?: false
}

/** Extension library versions: `1.4.2` is library 1.4, extension version 2. */
object LibraryVersion {
    val SUPPORTED = 1.4..1.7

    fun of(versionName: String): Double? = versionName.substringBeforeLast('.').toDoubleOrNull()
}

/** Repositories' lists of extensions. */
object RepositoryIndex {
    private fun validPackage(pkg: String) = pkg.isNotBlank() && '/' !in pkg && ".." !in pkg

    private fun cleanName(name: String, pkg: String) = name.removePrefix("Tachiyomi: ").removePrefix("Mihon: ").removePrefix("Aniyomi: ").ifBlank { pkg }

    private fun mihon(version: String) = ExtensionFlavor.MIHON.supports(version)

    /** The older `index.min.json`: an array, APKs and icons in the repository's own folders. */
    fun parse(array: JSONArray, base: String, supported: (String) -> Boolean = ::mihon): List<AvailableExtension> = (0 until array.length()).mapNotNull { i ->
        val o = array.optJSONObject(i) ?: return@mapNotNull null
        val pkg = o.optString("pkg").takeIf(::validPackage) ?: return@mapNotNull null
        val apk = o.optString("apk").takeIf { it.endsWith(".apk") && '/' !in it } ?: return@mapNotNull null
        val sources = o.optJSONArray("sources")
        AvailableExtension(
            name = cleanName(o.optString("name"), pkg),
            pkg = pkg,
            apkUrl = base + "apk/" + apk,
            iconUrl = base + "icon/" + pkg + ".png",
            lang = o.optString("lang"),
            code = o.optLong("code"),
            version = o.optString("version"),
            nsfw = o.optInt("nsfw") == 1,
            repository = base,
            sources = (0 until (sources?.length() ?: 0)).mapNotNull { sources?.optJSONObject(it)?.optString("name") },
            sourceIds = idsOf(sources),
        )
    }.filter { supported(it.version) }

    private fun idsOf(sources: JSONArray?): Map<Long, String> = (0 until (sources?.length() ?: 0)).mapNotNull { i ->
        val s = sources?.optJSONObject(i) ?: return@mapNotNull null
        val id = s.optString("id").toLongOrNull() ?: return@mapNotNull null
        id to s.optString("name")
    }.toMap()

    /** Mihon 0.20's `index.json`: the repository's name and signing key, and full addresses. */
    fun parseV2(o: JSONObject, base: String, supported: (String) -> Boolean = ::mihon): ExtensionRepository {
        val list = o.optJSONObject("extensionList")?.optJSONArray("extensions") ?: JSONArray()
        val extensions = (0 until list.length()).mapNotNull { i ->
            val e = list.optJSONObject(i) ?: return@mapNotNull null
            val pkg = e.optString("packageName").takeIf(::validPackage) ?: return@mapNotNull null
            val resources = e.optJSONObject("resources") ?: return@mapNotNull null
            val apkUrl = resources.optString("apkUrl").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val sources = e.optJSONArray("sources")
            val languages = (0 until (sources?.length() ?: 0)).mapNotNull { sources?.optJSONObject(it)?.optString("language") }.distinct()
            AvailableExtension(
                name = cleanName(e.optString("name"), pkg),
                pkg = pkg,
                apkUrl = apkUrl,
                iconUrl = resources.optString("iconUrl").ifBlank { null },
                lang = if (languages.size == 1) languages[0] else "all",
                code = e.optString("versionCode").toLongOrNull() ?: e.optLong("versionCode"),
                version = e.optString("versionName"),
                nsfw = e.optString("contentWarning") == "CONTENT_WARNING_NSFW",
                repository = base,
                sources = (0 until (sources?.length() ?: 0)).mapNotNull { sources?.optJSONObject(it)?.optString("name") }.distinct(),
                sourceIds = idsOf(sources),
            )
        }.filter { supported(it.version) }
        return ExtensionRepository(
            url = base,
            extensions = extensions,
            name = o.optString("name").ifBlank { null },
            signingKey = o.optString("signingKey").ifBlank { null },
        )
    }

    /** As Sylph keeps them. */
    fun fromJson(array: JSONArray, base: String): List<AvailableExtension> = (0 until array.length()).mapNotNull { i ->
        val o = array.optJSONObject(i) ?: return@mapNotNull null
        AvailableExtension(
            name = o.optString("name"),
            pkg = o.optString("pkg").takeIf(::validPackage) ?: return@mapNotNull null,
            apkUrl = o.optString("apkUrl").ifBlank { return@mapNotNull null },
            iconUrl = o.optString("iconUrl").ifBlank { null },
            lang = o.optString("lang"),
            code = o.optLong("code"),
            version = o.optString("version"),
            nsfw = o.optBoolean("nsfw"),
            repository = base,
            sources = o.optJSONArray("sources")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            sourceIds = o.optJSONObject("sourceIds")?.let { ids -> ids.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { it to ids.optString(k) } }.toMap() }.orEmpty(),
        )
    }

    fun toJson(list: List<AvailableExtension>): JSONArray = JSONArray().apply {
        for (e in list) {
            put(
                JSONObject().put("name", e.name).put("pkg", e.pkg).put("apkUrl", e.apkUrl).put("iconUrl", e.iconUrl ?: "")
                    .put("lang", e.lang).put("code", e.code).put("version", e.version).put("nsfw", e.nsfw)
                    .put("sources", JSONArray(e.sources))
                    .put("sourceIds", JSONObject().apply { e.sourceIds.forEach { (id, name) -> put(id.toString(), name) } }),
            )
        }
    }
}

/**
 * Loads an extension's own classes before the app's, as Mihon does; the source API, OkHttp,
 * jsoup, RxJava and Kotlin come from Sylph (extensions don't ship them).
 */
private class ChildFirstPathClassLoader(dexPath: String, librarySearchPath: String?, parent: ClassLoader) :
    PathClassLoader(dexPath, librarySearchPath, parent) {
    private val systemClassLoader: ClassLoader? = getSystemClassLoader()

    override fun loadClass(name: String?, resolve: Boolean): Class<*> {
        var c = findLoadedClass(name)
        if (c == null && systemClassLoader != null) {
            c = try {
                systemClassLoader.loadClass(name)
            } catch (_: ClassNotFoundException) {
                null
            }
        }
        if (c == null) {
            c = try {
                findClass(name)
            } catch (_: ClassNotFoundException) {
                super.loadClass(name, resolve)
            }
        }
        if (resolve) resolveClass(c)
        return c!!
    }

    override fun getResource(name: String?): URL? = systemClassLoader?.getResource(name) ?: findResource(name) ?: super.getResource(name)

    override fun getResources(name: String?): Enumeration<URL> {
        val system = systemClassLoader?.getResources(name)
        val local = findResources(name)
        val parent = parent?.getResources(name)
        return java.util.Collections.enumeration(listOfNotNull(system, local, parent).flatMap { it.toList() })
    }
}
