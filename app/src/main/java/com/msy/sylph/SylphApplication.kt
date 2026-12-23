package com.msy.sylph

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebSettings
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.msy.sylph.core.data.ComicBackups
import com.msy.sylph.core.data.LibraryDatabases
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.LibraryUpdater
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.data.ReadingModes
import com.msy.sylph.core.data.WebLibrary
import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.core.model.Page
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.data.AppComicBackupHost
import com.msy.sylph.data.BackupManager
import com.msy.sylph.data.DownloadService
import com.msy.sylph.data.LibraryUpdateService
import com.msy.sylph.data.StorageFolder
import com.msy.sylph.data.StorageSettings
import com.msy.sylph.feature.browse.Browse
import com.msy.sylph.feature.browse.CatalogueStore
import com.msy.sylph.feature.browse.OnlineSources
import com.msy.sylph.feature.browse.PluginNovels
import com.msy.sylph.feature.browse.SourcePreferences
import com.msy.sylph.feature.browse.TachiyomiNovels
import com.msy.sylph.feature.browse.WebNovels
import com.msy.sylph.feature.browse.WebViewCookieJar
import com.msy.sylph.feature.library.LibraryPreferences
import com.msy.sylph.feature.manga.PageImages
import com.msy.sylph.feature.manga.PageReaderSettings
import com.msy.sylph.feature.manga.decodePage
import com.msy.sylph.feature.manga.decodePageParts
import com.msy.sylph.feature.player.AudiobookHost
import com.msy.sylph.feature.player.Audiobooks
import com.msy.sylph.feature.reader.ReaderSettingsStore
import com.msy.sylph.playback.ListenHub
import com.msy.sylph.playback.PlaybackHost
import com.msy.sylph.playback.SpeechSettingsStore
import com.msy.sylph.reader.epub.EpubLibrary
import com.msy.sylph.reader.local.LocalMedia
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.source.lnreader.LnReaderExtensions
import com.msy.sylph.source.tachiyomi.ExtensionFlavor
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import com.msy.sylph.tts.android.AndroidTtsEngine
import com.msy.sylph.tts.api.FileTtsEngine
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The app's object graph, wired by hand (small enough that a DI framework isn't needed yet). */
class SylphApplication : Application(), PlaybackHost, AudiobookHost, SingletonImageLoader.Factory {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val appearanceStore: AppearanceStore by lazy { AppearanceStore(this) }
    val readerSettings: ReaderSettingsStore by lazy { ReaderSettingsStore(this) }
    val libraryPrefs: LibraryPreferences by lazy { LibraryPreferences(this) }

    /** Each library's own database (novels, comics, anime). */
    private val databases: LibraryDatabases by lazy {
        LibraryDatabases(
            SylphDatabase.create(this, LibraryDatabases.fileName(Shelf.NOVELS)),
            SylphDatabase.create(this, LibraryDatabases.fileName(Shelf.COMICS)),
            SylphDatabase.create(this, LibraryDatabases.fileName(Shelf.ANIME)),
        )
    }
    val storageSettings: StorageSettings by lazy { StorageSettings(this) }
    val storage: StorageFolder by lazy { StorageFolder(this, storageSettings) }
    val backups: BackupManager by lazy {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        BackupManager(this, databases, storage, storageSettings, version, sourceName = { key -> webLibrary.sourceName(key) })
    }
    /** Library updates (pull to refresh), shown in a notification while they run. */
    val libraryUpdater: LibraryUpdater by lazy {
        LibraryUpdater(library, appScope, java.io.File(filesDir, "update-errors.json"),
            extensionsReady = kotlinx.coroutines.flow.combine(tachiyomi.loaded, aniyomi.loaded) { comics, anime -> comics && anime },
            repositoriesChanged = kotlinx.coroutines.flow.combine(tachiyomi.repositories, aniyomi.repositories) { a, b -> a to b },
            repositoryName = { source ->
                val (ext, novels) = if (source.startsWith(TachiyomiNovels.ANIME_PREFIX)) aniyomi to aniyomiNovels else tachiyomi to tachiyomiNovels
                novels.id(source)?.let(ext::sourceInRepositories)?.let { (name, e) ->
                    if (name.equals(e.name, ignoreCase = true)) name else "$name (${e.name} extension)"
                }
            },
        ) {
            LibraryUpdateService.start(this)
        }
    }

    /** The Comics library as Mihon / TachiyomiSY backups, and theirs (and Aniyomi's) restored into it. */
    val comicBackups: ComicBackups by lazy { ComicBackups(library, AppComicBackupHost(this, tachiyomi, aniyomi)) }

    /** Anime episodes downloaded for watching offline (Media3, in [com.msy.sylph.data.VideoDownloadService]). */
    val videoDownloads: com.msy.sylph.feature.player.VideoDownloader by lazy {
        com.msy.sylph.feature.player.VideoDownloader(this, library, appScope, com.msy.sylph.data.VideoDownloadService::class.java)
    }

    /** Incognito mode and Downloaded only (More). */
    val modes: ReadingModes by lazy { ReadingModes(this) }
    val library: LibraryRepository by lazy {
        LibraryRepository(
            databases, EpubLibrary(this), java.io.File(filesDir, "covers"), webLibrary,
            incognito = { modes.incognito.value },
            local = localMedia,
        ).also { it.episodeDownloadsSource = { videoDownloads } }
    }
    val listening: ListeningSession by lazy { ListeningSession(this, library, listenHub, speechSettings, appScope) }

    private val versionName: String by lazy {
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
    }

    /** OPDS catalogues in Browse; their sign-in is added to requests for their servers. */
    val catalogues: CatalogueStore by lazy { CatalogueStore(this) }

    /** The one HTTP client: catalogues, downloads and cover images. */
    val http: OkHttpClient by lazy {
        val agent = "Sylph/$versionName (Android ${Build.VERSION.RELEASE})"
        OkHttpClient.Builder()
            // Sylph's own, unless the request has one (web novel covers ask as a browser).
            .addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(if (request.header("User-Agent") != null) request else request.newBuilder().header("User-Agent", agent).build())
            }
            .addInterceptor(catalogues.signIn)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
    /** Audiobooks' player; read-aloud stops when one plays. */
    override val audiobooks: Audiobooks by lazy { Audiobooks(this, library, appScope, beforePlay = { listening.stop() }) }

    /** Comics, PDFs, audiobooks and videos from the phone. */
    val localMedia: LocalMedia by lazy { LocalMedia(this) }
    val pageSettings: PageReaderSettings by lazy { PageReaderSettings(this) }

    /** Pictures for the page reader: comic archives and PDFs here, web pages through [http]. */
    val pageImages: PageImages by lazy {
        object : PageImages {
            override suspend fun bitmap(page: Page, maxWidth: Int): Bitmap? =
                if (isRemote(page)) pageBytes(page)?.let { decodePage(it, maxWidth) } else localMedia.pageBitmap(page.imageUrl, maxWidth)

            override suspend fun parts(page: Page, maxWidth: Int): List<Bitmap>? =
                if (isRemote(page)) pageBytes(page)?.let { decodePageParts(it, maxWidth) } else bitmap(page, maxWidth)?.let(::listOf)
        }
    }

    /** Pages from sources, downloads and the web (not CBZ / PDF files on the phone). */
    private fun isRemote(page: Page) =
        page.imageUrl.startsWith(TachiyomiNovels.IMAGE) || page.imageUrl.startsWith("file:") || page.imageUrl.startsWith("http")

    /** A page's picture as it is stored or served. */
    private suspend fun pageBytes(page: Page): ByteArray? {
        if (page.imageUrl.startsWith(TachiyomiNovels.IMAGE)) return tachiyomiNovels.image(page.imageUrl)
        // A downloaded comic chapter's page.
        if (page.imageUrl.startsWith("file:")) return withContext(Dispatchers.IO) { Uri.parse(page.imageUrl).path?.let { java.io.File(it).readBytes() } }
        return withContext(Dispatchers.IO) {
            val url = page.imageUrl.toHttpUrlOrNull() ?: return@withContext null
            val request = Request.Builder().url(url).apply { page.headers.forEach { (k, v) -> header(k, v) } }.build()
            http.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.bytes() else throw IOException("The site answered ${r.code}") }
        }
    }

    val browse: Browse by lazy { Browse(this, catalogues, library, http, appScope) }

    /**
     * A browser's user agent for web novel sources and Sylph's web pages alike: sites tie the
     * cookie of a passed bot check to it. Android's WebView's own, if it can be had.
     */
    val webUserAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"
    }

    private val debuggable: Boolean
        get() = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Requests of web novel sources: cookies shared with Sylph's web pages, no Sylph user agent. */
    private val sourcesHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(WebViewCookieJar())
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** Web novel sources: LNReader plugins from repositories the user adds (Sylph ships none). */
    val extensions: LnReaderExtensions by lazy {
        LnReaderExtensions(java.io.File(filesDir, "lnreader"), sourcesHttp, userAgent = { webUserAgent }) { id, level, message ->
            if (level == "error" || level == "warn") android.util.Log.w("SylphSource", "$id: $message")
            else if (debuggable) android.util.Log.d("SylphSource", "$id: $message")
        }
    }
    private val pluginNovels: PluginNovels by lazy { PluginNovels({ extensions }, sourcesHttp, userAgent = { webUserAgent }) }
    /** Mihon extensions (comics), installed privately. */
    val tachiyomi: TachiyomiExtensions by lazy { TachiyomiExtensions(this, sourcesHttp, userAgent = { webUserAgent }) }
    val tachiyomiNovels: TachiyomiNovels by lazy { TachiyomiNovels(tachiyomi) }
    /** Aniyomi extensions (anime), installed privately, apart from the comics ones. */
    val aniyomi: TachiyomiExtensions by lazy { TachiyomiExtensions(this, sourcesHttp, userAgent = { webUserAgent }, flavor = ExtensionFlavor.ANIYOMI) }
    val aniyomiNovels: TachiyomiNovels by lazy { TachiyomiNovels(aniyomi) }
    /** The Anime library's Browse choices (pins, feed, languages), apart from the comics ones. */
    val animeSourcePrefs: SourcePreferences by lazy { SourcePreferences(this, "browse-anime") }

    private val webLibrary: WebLibrary by lazy {
        WebLibrary(
            java.io.File(filesDir, "web"), java.io.File(filesDir, "web-chapters"), OnlineSources(pluginNovels, tachiyomiNovels, aniyomiNovels), appScope,
            downloadedOnly = { modes.downloadedOnly.value },
        )
    }
    val sourcePrefs: SourcePreferences by lazy { SourcePreferences(this) }
    val webNovels: WebNovels by lazy { WebNovels(extensions, pluginNovels, library, appScope, userAgent = { webUserAgent }, tachiyomi = tachiyomiNovels, aniyomi = aniyomiNovels) }

    /** Covers from catalogues load through [http], so they get the same sign-in. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        .crossfade(true)
        .build()

    override val listenHub: ListenHub by lazy { ListenHub() }
    override val speechSettings: SpeechSettingsStore by lazy { SpeechSettingsStore(this) }
    override fun createTtsEngine(enginePackage: String?): FileTtsEngine = AndroidTtsEngine(this, enginePackage)

    override fun onPlaybackServiceCreated() = listening.resumeIfInterrupted()
    // Also when the service starts with no screen visible (a headset or car play button after
    // Android stopped the app): Android 15 would deny audio focus there and pause speech.
    override val deferAudioFocus: Boolean get() = listening.resumingAfterKill || !listenHub.appVisible.value
    override fun onAudioFocusHandled() {
        listening.resumingAfterKill = false
    }

    override fun onCreate() {
        super.onCreate()
        // The small process that restarts the app after a restore needs none of this.
        if (!isMainProcess()) return
        // A restore picked last time is applied before the database or settings are opened.
        BackupManager.applyPendingRestore(this)
        // Tell playback when a screen is visible (audio focus may only be requested then).
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) {
                if (started++ == 0) checkBackupSoon()
                listenHub.appVisible.value = true
            }
            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                listenHub.appVisible.value = started > 0
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // Mihon extensions load first, on their own: comic sources and series pages need them.
        appScope.launch { withContext(Dispatchers.IO) { runCatching { tachiyomi.loadInstalled() } } }
        appScope.launch { withContext(Dispatchers.IO) { runCatching { aniyomi.loadInstalled() } } }
        // Episode downloads left unfinished carry on (Media3 starts its service while some are left).
        if (java.io.File(filesDir, "video-downloads").exists()) {
            appScope.launch {
                withContext(Dispatchers.IO) { videoDownloads }.carryOn()
            }
        }
        // Books imported before the library database existed.
        appScope.launch {
            // Comics and anime move to their own databases (once, from 0.6.2 on).
            runCatching { library.splitLibraries() }.onFailure { android.util.Log.e("Sylph", "Splitting the libraries failed", it) }
            library.syncImportedFiles()
            runCatching { library.backfillOnlineInfo() }
            runCatching { library.forgetStaleBrowsed() }
        }
        // While chapters download, a foreground service keeps them going in the background.
        appScope.launch {
            library.downloads.map { it.isNotEmpty() }.distinctUntilChanged().collect { busy ->
                if (busy) DownloadService.start(this@SylphApplication)
            }
        }
        // A copy of every imported book goes to the storage folder, if one is chosen.
        library.onImported = { key, title -> storage.copyBook(java.io.File(key), title) }
        checkBackupSoon()
    }

    private var backupCheck: Job? = null

    /**
     * Copies new books to the storage folder and makes the daily (or weekly) backup if it is
     * due: shortly after the start, and whenever the app comes back to the front, since the
     * process may live for days while speech plays.
     */
    private fun checkBackupSoon() {
        if (backupCheck?.isActive == true) return
        backupCheck = appScope.launch {
            delay(15_000)
            runCatching {
                restoreMissingBooks()
                copyBooksToFolder()
                backups.autoBackupIfDue()
            }.onFailure { android.util.Log.w("Sylph", "Backup check failed", it) }
        }
    }

    /**
     * Books in the library whose file is gone (Android's own backup brings back the library but
     * not the book files) are copied back from the storage folder, which has a copy of every
     * book. Returns how many came back.
     */
    suspend fun restoreMissingBooks(): Int {
        if (!storage.isSet) return 0
        val missing = library.library.first().filterNot { library.isOnline(it.key) }.map { java.io.File(it.key) }.filter { !it.exists() }
        if (missing.isEmpty()) return 0
        val restored = storage.restoreBooks(missing)
        restored.forEach { library.refreshFile(it.absolutePath) }
        return restored.size
    }

    /** Copies books that are not in the storage folder yet; returns how many were copied. */
    suspend fun copyBooksToFolder(): Int {
        if (!storage.isSet) return 0
        var copied = 0
        for (book in library.library.first()) {
            if (library.isOnline(book.key)) continue // no file: its chapters come from the source
            val file = java.io.File(book.key)
            if (storageSettings.mirroredName(file.nameWithoutExtension) == null && storage.copyBook(file, book.title)) copied++
        }
        return copied
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) {
            getProcessName()
        } else {
            runCatching { java.io.File("/proc/self/cmdline").readText().trimEnd(Char(0)) }.getOrNull()
        }
        return name == null || name == packageName
    }
}
