package com.msy.sylph.settings

import android.content.Context
import androidx.core.content.edit
import com.msy.sylph.core.designsystem.theme.AppTheme
import com.msy.sylph.core.designsystem.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class Appearance(
    val theme: AppTheme = AppTheme.Default,
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val amoled: Boolean = false,
)

/**
 * Persists appearance settings. Reads synchronously at startup so the first frame is
 * already in the right theme (no flicker). Will move to DataStore with the settings
 * module; the [appearance] flow API stays the same.
 */
class AppearanceStore(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(
        Appearance(
            theme = AppTheme.fromName(prefs.getString(KEY_THEME, null)).takeIf { it.isAvailable } ?: AppTheme.Default,
            mode = ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_MODE, null) } ?: ThemeMode.SYSTEM,
            amoled = prefs.getBoolean(KEY_AMOLED, false),
        ),
    )
    val appearance: StateFlow<Appearance> = state.asStateFlow()

    fun setTheme(theme: AppTheme) = save { it.copy(theme = theme) }
    fun setMode(mode: ThemeMode) = save { it.copy(mode = mode) }
    fun setAmoled(amoled: Boolean) = save { it.copy(amoled = amoled) }

    private fun save(transform: (Appearance) -> Appearance) {
        state.update(transform)
        val a = state.value
        prefs.edit {
            putString(KEY_THEME, a.theme.name)
            putString(KEY_MODE, a.mode.name)
            putBoolean(KEY_AMOLED, a.amoled)
        }
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_MODE = "theme_mode"
        const val KEY_AMOLED = "amoled"
    }
}
