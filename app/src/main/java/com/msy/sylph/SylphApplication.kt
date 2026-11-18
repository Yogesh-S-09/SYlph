package com.msy.sylph

import android.app.Application
import com.msy.sylph.settings.AppearanceStore

class SylphApplication : Application() {
    /** Manual wiring until Hilt is introduced (Phase 1). */
    val appearanceStore: AppearanceStore by lazy { AppearanceStore(this) }
}
