package com.msy.sylph

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Build
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.data.BackupManager
import com.msy.sylph.data.StorageFolder
import com.msy.sylph.data.StorageSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.feature.browse.Browse
import com.msy.sylph.feature.browse.CatalogueStore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import com.msy.sylph.feature.library.LibraryPreferences
import com.msy.sylph.feature.reader.ReaderSettingsStore
import com.msy.sylph.playback.ListenHub
import com.msy.sylph.playback.PlaybackHost
import com.msy.sylph.playback.SpeechSettingsStore
import com.msy.sylph.reader.epub.EpubLibrary
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.tts.android.AndroidTtsEngine
import com.msy.sylph.tts.api.FileTtsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The app's object graph, wired by hand (small enough that a DI framework isn't needed yet). */
class SylphApplication : Application(), PlaybackHost, SingletonImageLoader.Factory {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val appearanceStore: AppearanceStore by lazy { AppearanceStore(this) }
    val readerSettings: ReaderSettingsStore by lazy { ReaderSettingsStore(this) }
    val libraryPrefs: LibraryPreferences by lazy { LibraryPreferences(this) }

    private val database: SylphDatabase by lazy { SylphDatabase.create(this) }
    val storageSettings: StorageSettings by lazy { StorageSettings(this) }
    val storage: StorageFolder by lazy { StorageFolder(this, storageSettings) }
    val backups: BackupManager by lazy {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        BackupManager(this, database, storage, storageSettings, version)
    }
    val library: LibraryRepository by lazy { LibraryRepository(database, EpubLibrary(this), java.io.File(filesDir, "covers")) }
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
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", agent).build()) }
            .addInterceptor(catalogues.signIn)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
    val browse: Browse by lazy { Browse(this, catalogues, library, http, appScope) }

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
                started++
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
        // Books imported before the library database existed.
        appScope.launch { library.syncImportedFiles() }
        // A copy of every imported book goes to the storage folder, if one is chosen.
        library.onImported = { key, title -> storage.copyBook(java.io.File(key), title) }
        appScope.launch {
            delay(15_000)
            copyBooksToFolder()
            backups.autoBackupIfDue()
        }
    }

    /** Copies books that are not in the storage folder yet; returns how many were copied. */
    suspend fun copyBooksToFolder(): Int {
        if (!storage.isSet) return 0
        var copied = 0
        for (book in library.library.first()) {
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
