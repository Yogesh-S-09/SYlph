package com.msy.sylph.feature.manga

import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import androidx.compose.ui.graphics.BlendMode

/** Where taps turn pages (TachiyomiSY's "Tap zones"). */
enum class TapZones(val label: String) {
    DEFAULT("Default"),
    L_SHAPED("L shaped"),
    KINDLE("Kindle-ish"),
    EDGE("Edge"),
    RIGHT_LEFT("Right and Left"),
    DISABLED("Disabled"),
}

/** Screen rotation while reading. */
enum class ReaderRotation(val label: String, val orientation: Int) {
    DEFAULT("Default", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED),
    FREE("Free", ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR),
    PORTRAIT("Portrait", ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT),
    LANDSCAPE("Landscape", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE),
    LOCKED_PORTRAIT("Locked portrait", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
    LOCKED_LANDSCAPE("Locked landscape", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE),
    REVERSE_PORTRAIT("Reverse portrait", ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT),
}

enum class ReaderBackground(val label: String) { BLACK("Black"), GRAY("Gray"), WHITE("White"), AUTO("Auto") }

/** How the custom color filter is laid over pages. */
enum class FilterBlend(val label: String, val mode: BlendMode) {
    DEFAULT("Default", BlendMode.SrcOver),
    MULTIPLY("Multiply", BlendMode.Multiply),
    SCREEN("Screen", BlendMode.Screen),
    OVERLAY("Overlay", BlendMode.Overlay),
    LIGHTEN("Lighten", BlendMode.Lighten),
    DARKEN("Darken", BlendMode.Darken),
}

/** The page reader's settings (TachiyomiSY's reader sheet), for every book. */
data class ReaderPrefs(
    // Paged
    val pagedTapZones: TapZones = TapZones.DEFAULT,
    val pagedCropBorders: Boolean = false,
    val animatePages: Boolean = true,
    val splitWidePages: Boolean = false,
    val rotateWidePages: Boolean = false,
    val doubleTapZoom: Boolean = true,
    // Long strip
    val stripTapZones: TapZones = TapZones.DEFAULT,
    /** Side padding of the long strip, percent of the screen's width. */
    val sidePadding: Int = 0,
    val stripCropBorders: Boolean = false,
    val smoothAutoScroll: Boolean = true,
    val stripDoubleTapZoom: Boolean = true,
    val disableZoomOut: Boolean = false,
    /** Rotation for series without their own. */
    val defaultRotation: ReaderRotation = ReaderRotation.DEFAULT,
    // General
    val background: ReaderBackground = ReaderBackground.BLACK,
    val showPageNumber: Boolean = true,
    /** Reading modes whose chapter navigator stands on the side of the screen. */
    val verticalNavigator: Set<PageMode> = emptySet(),
    val verticalNavigatorLeft: Boolean = false,
    /** The vertical navigator's height, percent of the screen. */
    val verticalNavigatorHeight: Int = 65,
    val fullscreen: Boolean = true,
    val keepScreenOn: Boolean = true,
    val longTapActions: Boolean = true,
    val alwaysShowTransition: Boolean = true,
    val flashOnPageChange: Boolean = false,
    val autoWebtoon: Boolean = true,
    // Auto scroll (the reader's menu)
    val autoScroll: Boolean = false,
    val autoScrollSeconds: Float = 10f,
    // Custom filter
    val customBrightness: Boolean = false,
    /** -75 (darker) to 100 (the screen at full brightness). */
    val brightness: Int = 0,
    val customColorFilter: Boolean = false,
    /** ARGB. */
    val filterColor: Int = 0x00000000,
    val filterBlend: FilterBlend = FilterBlend.DEFAULT,
    val grayscale: Boolean = false,
    val inverted: Boolean = false,
) {
    fun tapZones(mode: PageMode) = if (mode.isStrip) stripTapZones else pagedTapZones
    fun cropBorders(mode: PageMode) = if (mode.isStrip) stripCropBorders else pagedCropBorders

    internal fun write(e: SharedPreferences.Editor) {
        e.putString("pagedTapZones", pagedTapZones.name)
        e.putBoolean("pagedCropBorders", pagedCropBorders)
        e.putBoolean("animatePages", animatePages)
        e.putBoolean("splitWidePages", splitWidePages)
        e.putBoolean("rotateWidePages", rotateWidePages)
        e.putBoolean("doubleTapZoom", doubleTapZoom)
        e.putString("stripTapZones", stripTapZones.name)
        e.putInt("sidePadding", sidePadding)
        e.putBoolean("stripCropBorders", stripCropBorders)
        e.putBoolean("smoothAutoScroll", smoothAutoScroll)
        e.putBoolean("stripDoubleTapZoom", stripDoubleTapZoom)
        e.putBoolean("disableZoomOut", disableZoomOut)
        e.putString("defaultRotation", defaultRotation.name)
        e.putString("background", background.name)
        e.putBoolean("showPageNumber", showPageNumber)
        e.putStringSet("verticalNavigator", verticalNavigator.map { it.name }.toSet())
        e.putBoolean("verticalNavigatorLeft", verticalNavigatorLeft)
        e.putInt("verticalNavigatorHeight", verticalNavigatorHeight)
        e.putBoolean("fullscreen", fullscreen)
        e.putBoolean("keepScreenOn", keepScreenOn)
        e.putBoolean("longTapActions", longTapActions)
        e.putBoolean("alwaysShowTransition", alwaysShowTransition)
        e.putBoolean("flashOnPageChange", flashOnPageChange)
        e.putBoolean("autoWebtoon", autoWebtoon)
        e.putBoolean("autoScroll", autoScroll)
        e.putFloat("autoScrollSeconds", autoScrollSeconds)
        e.putBoolean("customBrightness", customBrightness)
        e.putInt("brightness", brightness)
        e.putBoolean("customColorFilter", customColorFilter)
        e.putInt("filterColor", filterColor)
        e.putString("filterBlend", filterBlend.name)
        e.putBoolean("grayscale", grayscale)
        e.putBoolean("inverted", inverted)
    }

    companion object {
        private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
            getString(key, null)?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

        internal fun read(p: SharedPreferences): ReaderPrefs {
            val d = ReaderPrefs()
            return ReaderPrefs(
                pagedTapZones = p.enum("pagedTapZones", d.pagedTapZones),
                pagedCropBorders = p.getBoolean("pagedCropBorders", d.pagedCropBorders),
                animatePages = p.getBoolean("animatePages", d.animatePages),
                splitWidePages = p.getBoolean("splitWidePages", d.splitWidePages),
                rotateWidePages = p.getBoolean("rotateWidePages", d.rotateWidePages),
                doubleTapZoom = p.getBoolean("doubleTapZoom", d.doubleTapZoom),
                stripTapZones = p.enum("stripTapZones", d.stripTapZones),
                sidePadding = p.getInt("sidePadding", d.sidePadding),
                stripCropBorders = p.getBoolean("stripCropBorders", d.stripCropBorders),
                smoothAutoScroll = p.getBoolean("smoothAutoScroll", d.smoothAutoScroll),
                stripDoubleTapZoom = p.getBoolean("stripDoubleTapZoom", d.stripDoubleTapZoom),
                disableZoomOut = p.getBoolean("disableZoomOut", d.disableZoomOut),
                defaultRotation = p.enum("defaultRotation", d.defaultRotation),
                background = p.enum("background", d.background),
                showPageNumber = p.getBoolean("showPageNumber", d.showPageNumber),
                verticalNavigator = p.getStringSet("verticalNavigator", null)
                    ?.mapNotNull { n -> PageMode.entries.firstOrNull { it.name == n } }?.toSet() ?: d.verticalNavigator,
                verticalNavigatorLeft = p.getBoolean("verticalNavigatorLeft", d.verticalNavigatorLeft),
                verticalNavigatorHeight = p.getInt("verticalNavigatorHeight", d.verticalNavigatorHeight),
                fullscreen = p.getBoolean("fullscreen", d.fullscreen),
                keepScreenOn = p.getBoolean("keepScreenOn", d.keepScreenOn),
                longTapActions = p.getBoolean("longTapActions", d.longTapActions),
                alwaysShowTransition = p.getBoolean("alwaysShowTransition", d.alwaysShowTransition),
                flashOnPageChange = p.getBoolean("flashOnPageChange", d.flashOnPageChange),
                autoWebtoon = p.getBoolean("autoWebtoon", d.autoWebtoon),
                autoScroll = p.getBoolean("autoScroll", d.autoScroll),
                autoScrollSeconds = p.getFloat("autoScrollSeconds", d.autoScrollSeconds),
                customBrightness = p.getBoolean("customBrightness", d.customBrightness),
                brightness = p.getInt("brightness", d.brightness),
                customColorFilter = p.getBoolean("customColorFilter", d.customColorFilter),
                filterColor = p.getInt("filterColor", d.filterColor),
                filterBlend = p.enum("filterBlend", d.filterBlend),
                grayscale = p.getBoolean("grayscale", d.grayscale),
                inverted = p.getBoolean("inverted", d.inverted),
            )
        }
    }
}

/** Which way a tap at ([x], [y]) (fractions of the screen) goes, by [zones]. */
internal enum class TapAction { PREVIOUS, NEXT, MENU }

internal fun tapAction(zones: TapZones, mode: PageMode, x: Float, y: Float): TapAction {
    val zone = if (zones == TapZones.DEFAULT) {
        // As Mihon: long strip and vertical pages use the L, sideways pages the sides.
        if (mode.isStrip || mode == PageMode.VERTICAL) TapZones.L_SHAPED else TapZones.RIGHT_LEFT
    } else {
        zones
    }
    val third = 1f / 3
    return when (zone) {
        TapZones.DISABLED -> TapAction.MENU
        TapZones.RIGHT_LEFT -> when {
            x < third -> TapAction.PREVIOUS
            x > 2 * third -> TapAction.NEXT
            else -> TapAction.MENU
        }
        TapZones.L_SHAPED -> when {
            y < third || (x < third && y < 2 * third) -> TapAction.PREVIOUS
            y > 2 * third || (x > 2 * third && y > third) -> TapAction.NEXT
            else -> TapAction.MENU
        }
        TapZones.KINDLE -> when {
            y < third -> TapAction.MENU
            x < third -> TapAction.PREVIOUS
            else -> TapAction.NEXT
        }
        TapZones.EDGE -> when {
            (x < third || x > 2 * third) && y < 2 * third -> TapAction.NEXT
            y > 2 * third -> TapAction.PREVIOUS
            else -> TapAction.MENU
        }
        TapZones.DEFAULT -> TapAction.MENU
    }
}
