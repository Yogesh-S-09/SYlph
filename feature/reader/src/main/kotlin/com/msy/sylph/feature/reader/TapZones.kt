package com.msy.sylph.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp

/** What a tap on the page does. */
enum class TapAction { PREVIOUS, NEXT, MENU }

/** A rectangle of the page in 0..1 fractions and the action it triggers. */
data class TapRegion(val left: Float, val top: Float, val right: Float, val bottom: Float, val action: TapAction)

private fun r(l: Float, t: Float, rt: Float, b: Float, a: TapAction) = TapRegion(l, t, rt, b, a)

/**
 * Tap-zone layouts, the same set as Mihon's reader. Anywhere outside the regions opens
 * the menu.
 */
enum class TapZones(val label: String, val regions: List<TapRegion>) {
    L_SHAPED(
        "L shaped",
        listOf(
            r(0f, 0.33f, 0.33f, 0.66f, TapAction.PREVIOUS),
            r(0f, 0f, 1f, 0.33f, TapAction.PREVIOUS),
            r(0.66f, 0.33f, 1f, 0.66f, TapAction.NEXT),
            r(0f, 0.66f, 1f, 1f, TapAction.NEXT),
        ),
    ),
    KINDLE(
        "Kindle-ish",
        listOf(
            r(0.33f, 0.33f, 1f, 1f, TapAction.NEXT),
            r(0f, 0.33f, 0.33f, 1f, TapAction.PREVIOUS),
        ),
    ),
    EDGE(
        "Edge",
        listOf(
            r(0f, 0f, 0.33f, 1f, TapAction.NEXT),
            r(0.66f, 0f, 1f, 1f, TapAction.NEXT),
            r(0.33f, 0.66f, 0.66f, 1f, TapAction.PREVIOUS),
        ),
    ),
    RIGHT_AND_LEFT(
        "Right and left",
        listOf(
            r(0f, 0f, 0.33f, 1f, TapAction.PREVIOUS),
            r(0.66f, 0f, 1f, 1f, TapAction.NEXT),
        ),
    ),
    DISABLED("Disabled", emptyList()),
}

enum class TapInvert(val label: String, val horizontal: Boolean, val vertical: Boolean) {
    NONE("None", false, false),
    HORIZONTAL("Horizontal", true, false),
    VERTICAL("Vertical", false, true),
    BOTH("Both", true, true),
}

/** Regions with [invert] applied (mirrored left↔right and/or top↔bottom). */
fun TapZones.regions(invert: TapInvert): List<TapRegion> = regions.map { reg ->
    var (l, t, rt, b) = listOf(reg.left, reg.top, reg.right, reg.bottom)
    if (invert.horizontal) l = (1f - reg.right).also { rt = 1f - reg.left }
    if (invert.vertical) t = (1f - reg.bottom).also { b = 1f - reg.top }
    TapRegion(l, t, rt, b, reg.action)
}

/** The action for a tap at fractional position ([fx], [fy]) of the page. */
fun TapZones.actionAt(fx: Float, fy: Float, invert: TapInvert): TapAction =
    regions(invert).firstOrNull { fx >= it.left && fx < it.right && fy >= it.top && fy < it.bottom }?.action
        ?: TapAction.MENU

private val PreviousColor = Color(0xFFFF7733)
private val NextColor = Color(0xFF84E296)
private val MenuColor = Color(0xFF95818D)

/** Coloured map of the tap zones, shown briefly when they change (like Mihon). */
@Composable
fun TapZonesOverlay(visible: Boolean, zones: TapZones, invert: TapInvert, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val label = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            fun area(l: Float, t: Float, rt: Float, b: Float, color: Color, text: String) {
                val topLeft = Offset(l * size.width, t * size.height)
                val areaSize = Size((rt - l) * size.width, (b - t) * size.height)
                drawRect(color.copy(alpha = 0.55f), topLeft, areaSize)
                val layout = measurer.measure(text, label)
                drawText(
                    layout,
                    topLeft = Offset(
                        topLeft.x + (areaSize.width - layout.size.width) / 2f,
                        topLeft.y + (areaSize.height - layout.size.height) / 2f,
                    ),
                )
            }
            area(0f, 0f, 1f, 1f, MenuColor, if (zones == TapZones.DISABLED) "MENU" else "")
            zones.regions(invert).forEach { reg ->
                when (reg.action) {
                    TapAction.PREVIOUS -> area(reg.left, reg.top, reg.right, reg.bottom, PreviousColor, "PREVIOUS")
                    TapAction.NEXT -> area(reg.left, reg.top, reg.right, reg.bottom, NextColor, "NEXT")
                    TapAction.MENU -> Unit
                }
            }
            if (zones != TapZones.DISABLED) {
                // Label the menu area at the first candidate point that is actually "menu".
                val spot = listOf(0.5f to 0.5f, 0.5f to 0.16f, 0.5f to 0.33f, 0.5f to 0.84f)
                    .firstOrNull { (x, y) -> zones.actionAt(x, y, invert) == TapAction.MENU }
                if (spot != null) {
                    val layout = measurer.measure("MENU", label)
                    drawText(
                        layout,
                        topLeft = Offset(
                            spot.first * size.width - layout.size.width / 2f,
                            spot.second * size.height - layout.size.height / 2f,
                        ),
                    )
                }
            }
        }
    }
}
