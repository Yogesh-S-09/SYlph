package com.msy.sylph

import android.app.Application
import com.msy.sylph.playback.ListenHub
import com.msy.sylph.playback.PlaybackHost
import com.msy.sylph.reader.epub.EpubLibrary
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.tts.android.AndroidTtsEngine
import com.msy.sylph.tts.api.FileTtsEngine

class SylphApplication : Application(), PlaybackHost {
    /** Manual wiring until Hilt is introduced (Phase 1). */
    val appearanceStore: AppearanceStore by lazy { AppearanceStore(this) }
    val epubLibrary: EpubLibrary by lazy { EpubLibrary(this) }

    override val listenHub: ListenHub by lazy { ListenHub() }
    override fun createTtsEngine(): FileTtsEngine = AndroidTtsEngine(this)
}
