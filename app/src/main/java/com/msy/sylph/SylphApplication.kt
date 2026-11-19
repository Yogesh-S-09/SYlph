package com.msy.sylph

import android.app.Application
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.feature.reader.ReaderSettingsStore
import com.msy.sylph.playback.ListenHub
import com.msy.sylph.playback.PlaybackHost
import com.msy.sylph.reader.epub.EpubLibrary
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.tts.android.AndroidTtsEngine
import com.msy.sylph.tts.api.FileTtsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The app's object graph, wired by hand (small enough that a DI framework isn't needed yet). */
class SylphApplication : Application(), PlaybackHost {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val appearanceStore: AppearanceStore by lazy { AppearanceStore(this) }
    val readerSettings: ReaderSettingsStore by lazy { ReaderSettingsStore(this) }

    private val database: SylphDatabase by lazy { SylphDatabase.create(this) }
    val library: LibraryRepository by lazy { LibraryRepository(database, EpubLibrary(this)) }
    val listening: ListeningSession by lazy { ListeningSession(this, library, listenHub, appScope) }

    override val listenHub: ListenHub by lazy { ListenHub() }
    override fun createTtsEngine(): FileTtsEngine = AndroidTtsEngine(this)

    override fun onCreate() {
        super.onCreate()
        // Books imported before the library database existed.
        appScope.launch { library.syncImportedFiles() }
    }
}
