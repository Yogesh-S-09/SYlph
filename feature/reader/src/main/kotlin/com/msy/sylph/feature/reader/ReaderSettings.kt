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

/** Something the reader can show above or below the text. */
enum class InfoItem(val label: String) {
    CLOCK("Time"),
    BATTERY("Battery"),
    CHAPTER_TITLE("Chapter title"),
    BOOK_TITLE("Book title"),
    PAGE("Page in chapter (3 / 12)"),
    CHAPTER("Chapter number (Ch 4 / 120)"),
    CHAPTER_PERCENT("Chapter progress %"),
    BOOK_PERCENT("Book progress %"),
}

/** Where an [InfoItem] goes; null in [ReaderSettings.info] = hidden. */
enum class InfoSlot(val label: String, val top: Boolean) {
    TOP_LEFT("Top left", true),
    TOP_CENTER("Top middle", true),
    TOP_RIGHT("Top right", true),
    BOTTOM_LEFT("Bottom left", false),
    BOTTOM_CENTER("Bottom middle", false),
    BOTTOM_RIGHT("Bottom right", false),
}

val DefaultInfo: Map<InfoItem, InfoSlot> = mapOf(
    InfoItem.CLOCK to InfoSlot.TOP_LEFT,
    InfoItem.CHAPTER_TITLE to InfoSlot.TOP_CENTER,
    InfoItem.BATTERY to InfoSlot.TOP_RIGHT,
    InfoItem.PAGE to InfoSlot.BOTTOM_LEFT,
    InfoItem.CHAPTER to InfoSlot.BOTTOM_RIGHT,
    InfoItem.BOOK_PERCENT to InfoSlot.BOTTOM_RIGHT,
)

data class ReaderColors(val background: Color, val text: Color, val secondary: Color, val accent: Color)

data class ReaderSettings(
    // Text
    val fontSize: Float = 19f,
    val lineSpacing: Float = 1.5f,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val font: ReaderFont = ReaderFont.NOTO_SERIF,
    val justify: Boolean = true,
    /** Turn pages to follow the voice while listening. */
    val followSpeech: Boolean = true,
    // Display
    val fullscreen: Boolean = true,
    /** Time, battery, titles, page and progress: which ones show, and where. */
    val info: Map<InfoItem, InfoSlot> = DefaultInfo,
    val keepScreenOn: Boolean = true,
    val animatePageTurns: Boolean = true,
    /** Page margins in dp. */
    val marginTop: Int = 0,
    val marginBottom: Int = 0,
    val marginLeft: Int = 24,
    val marginRight: Int = 24,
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
        val Margins = 0..96
        const val MARGIN_STEP = 4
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
                marginTop = it.marginTop.coerceIn(ReaderSettings.Margins),
                marginBottom = it.marginBottom.coerceIn(ReaderSettings.Margins),
                marginLeft = it.marginLeft.coerceIn(ReaderSettings.Margins),
                marginRight = it.marginRight.coerceIn(ReaderSettings.Margins),
            )
        }
        _settings.value = next
        prefs.edit()
            .putFloat("fontSize", next.fontSize)
            .putFloat("lineSpacing", next.lineSpacing)
            .putString("theme", next.theme.name)
            .putString("font", next.font.name)
            .putInt("marginTop", next.marginTop)
            .putInt("marginBottom", next.marginBottom)
            .putInt("marginLeft", next.marginLeft)
            .putInt("marginRight", next.marginRight)
            .putBoolean("justify", next.justify)
            .putBoolean("followSpeech", next.followSpeech)
            .putBoolean("fullscreen", next.fullscreen)
            .putString("info", next.info.entries.joinToString(",") { "${it.key.name}:${it.value.name}" })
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
            font = if (prefs.contains("font")) {
                prefs.enum("font", d.font)
            } else if (prefs.contains("serif")) {
                if (prefs.getBoolean("serif", true)) ReaderFont.NOTO_SERIF else ReaderFont.DROID_SANS
            } else {
                d.font
            },
            marginTop = prefs.getInt("marginTop", d.marginTop),
            marginBottom = prefs.getInt("marginBottom", d.marginBottom),
            marginLeft = prefs.getInt("marginLeft", d.marginLeft),
            marginRight = prefs.getInt("marginRight", d.marginRight),
            justify = prefs.getBoolean("justify", d.justify),
            followSpeech = prefs.getBoolean("followSpeech", d.followSpeech),
            fullscreen = prefs.getBoolean("fullscreen", d.fullscreen),
            info = readInfo(),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            animatePageTurns = prefs.getBoolean("animatePageTurns", d.animatePageTurns),
            tapZones = prefs.enum("tapZones", d.tapZones),
            tapInvert = prefs.enum("tapInvert", d.tapInvert),
            showTapZonesOnOpen = prefs.getBoolean("showTapZonesOnOpen", d.showTapZonesOnOpen),
            volumeKeys = prefs.getBoolean("volumeKeys", d.volumeKeys),
            invertVolumeKeys = prefs.getBoolean("invertVolumeKeys", d.invertVolumeKeys),
        )
    }

    /** The info layout; older versions had two switches (time and battery, page number). */
    private fun readInfo(): Map<InfoItem, InfoSlot> {
        val saved = prefs.getString("info", null)
        if (saved != null) {
            return saved.split(',').mapNotNull { pair ->
                val (item, slot) = pair.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
                val i = InfoItem.entries.firstOrNull { it.name == item } ?: return@mapNotNull null
                val sl = InfoSlot.entries.firstOrNull { it.name == slot } ?: return@mapNotNull null
                i to sl
            }.toMap()
        }
        var info = DefaultInfo
        if (!prefs.getBoolean("showClockAndBattery", true)) info = info - InfoItem.CLOCK - InfoItem.BATTERY
        if (!prefs.getBoolean("showPageNumber", true)) info = info - InfoItem.PAGE - InfoItem.CHAPTER - InfoItem.BOOK_PERCENT
        return info
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}
