package com.msy.sylph.feature.reader

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Page colours, independent of the app theme (like an e-reader's paper modes). */
enum class ReaderTheme(val label: String, private val bg: Long?, private val fg: Long?, private val dim: Long?) {
    APP("App", null, null, null),
    PAPER("Paper", 0xFFFBF8F1, 0xFF2B2824, 0xFF8A8278),
    SEPIA("Sepia", 0xFFF3E6CF, 0xFF4E3D2C, 0xFF8C7660),
    NIGHT("Night", 0xFF111214, 0xFFC9C5BD, 0xFF6E6A64),
    ;

    @Composable
    fun colors(): ReaderColors {
        val scheme = MaterialTheme.colorScheme
        return if (bg == null || fg == null || dim == null) {
            ReaderColors(scheme.surface, scheme.onSurface, scheme.onSurfaceVariant, scheme.primary)
        } else {
            ReaderColors(Color(bg), Color(fg), Color(dim), scheme.primary)
        }
    }
}

data class ReaderColors(val background: Color, val text: Color, val secondary: Color, val accent: Color)

data class ReaderSettings(
    // Text
    val fontSize: Float = 19f,
    val lineSpacing: Float = 1.5f,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val serif: Boolean = true,
    val justify: Boolean = true,
    /** Turn pages to follow the voice while listening. */
    val followSpeech: Boolean = true,
    // Display
    val fullscreen: Boolean = true,
    /** In fullscreen: clock top-left, battery top-right. */
    val showClockAndBattery: Boolean = true,
    val showPageNumber: Boolean = true,
    val keepScreenOn: Boolean = true,
    val animatePageTurns: Boolean = true,
    // Navigation
    val tapZones: TapZones = TapZones.L_SHAPED,
    val tapInvert: TapInvert = TapInvert.NONE,
    val showTapZonesOnOpen: Boolean = false,
    val volumeKeys: Boolean = false,
    val invertVolumeKeys: Boolean = false,
) {
    companion object {
        val FontSizes = 14f..32f
        val LineSpacings = 1.1f..2.2f
    }
}

/** Reader preferences, persisted in SharedPreferences (moves to DataStore with core/preferences). */
class ReaderSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reader", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    fun update(transform: (ReaderSettings) -> ReaderSettings) {
        val next = transform(_settings.value).let {
            it.copy(
                fontSize = it.fontSize.coerceIn(ReaderSettings.FontSizes),
                lineSpacing = it.lineSpacing.coerceIn(ReaderSettings.LineSpacings),
            )
        }
        _settings.value = next
        prefs.edit()
            .putFloat("fontSize", next.fontSize)
            .putFloat("lineSpacing", next.lineSpacing)
            .putString("theme", next.theme.name)
            .putBoolean("serif", next.serif)
            .putBoolean("justify", next.justify)
            .putBoolean("followSpeech", next.followSpeech)
            .putBoolean("fullscreen", next.fullscreen)
            .putBoolean("showClockAndBattery", next.showClockAndBattery)
            .putBoolean("showPageNumber", next.showPageNumber)
            .putBoolean("keepScreenOn", next.keepScreenOn)
            .putBoolean("animatePageTurns", next.animatePageTurns)
            .putString("tapZones", next.tapZones.name)
            .putString("tapInvert", next.tapInvert.name)
            .putBoolean("showTapZonesOnOpen", next.showTapZonesOnOpen)
            .putBoolean("volumeKeys", next.volumeKeys)
            .putBoolean("invertVolumeKeys", next.invertVolumeKeys)
            .apply()
    }

    private fun read(): ReaderSettings {
        val d = ReaderSettings()
        return ReaderSettings(
            fontSize = prefs.getFloat("fontSize", d.fontSize),
            lineSpacing = prefs.getFloat("lineSpacing", d.lineSpacing),
            theme = prefs.enum("theme", d.theme),
            serif = prefs.getBoolean("serif", d.serif),
            justify = prefs.getBoolean("justify", d.justify),
            followSpeech = prefs.getBoolean("followSpeech", d.followSpeech),
            fullscreen = prefs.getBoolean("fullscreen", d.fullscreen),
            showClockAndBattery = prefs.getBoolean("showClockAndBattery", d.showClockAndBattery),
            showPageNumber = prefs.getBoolean("showPageNumber", d.showPageNumber),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            animatePageTurns = prefs.getBoolean("animatePageTurns", d.animatePageTurns),
            tapZones = prefs.enum("tapZones", d.tapZones),
            tapInvert = prefs.enum("tapInvert", d.tapInvert),
            showTapZonesOnOpen = prefs.getBoolean("showTapZonesOnOpen", d.showTapZonesOnOpen),
            volumeKeys = prefs.getBoolean("volumeKeys", d.volumeKeys),
            invertVolumeKeys = prefs.getBoolean("invertVolumeKeys", d.invertVolumeKeys),
        )
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}
