package com.msy.sylph.feature.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import kotlin.math.roundToInt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

/** A camera cutout inside the status band, as a horizontal range in dp from the left edge. */
internal data class CutoutSpan(val start: Dp, val end: Dp)

/** Values the info items show. */
internal data class InfoValues(
    val chapterTitle: String,
    val bookTitle: String,
    /** Page shown (0-based) and pages in the chapter. */
    val page: Int,
    val pageCount: Int,
    val chapterIndex: Int,
    val chapterCount: Int,
)

/**
 * A line of info items above or below the text: [left], [center] and [right] slots. In
 * fullscreen the top line sits in the band beside the camera cutout: items are moved out
 * of the [cutouts], and the middle is dropped when a cutout is there.
 */
@Composable
internal fun ReaderStatusRow(
    left: List<InfoItem>,
    center: List<InfoItem>,
    right: List<InfoItem>,
    values: InfoValues,
    colors: ReaderColors,
    marginStart: Dp,
    marginEnd: Dp,
    height: Dp? = null,
    cutouts: List<CutoutSpan> = emptyList(),
) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .then(if (height != null) Modifier.height(height) else Modifier.padding(vertical = 8.dp)),
    ) {
        val width = maxWidth
        val gap = 8.dp
        var start = marginStart
        var end = marginEnd
        var centreBlocked = false
        for (c in cutouts) {
            val mid = (c.start + c.end) / 2
            when {
                mid < width / 3 -> start = maxOf(start, c.end + gap)
                mid > width * 2 / 3 -> end = maxOf(end, width - c.start + gap)
                else -> centreBlocked = true
            }
        }
        val showCenter = center.isNotEmpty() && !centreBlocked
        // Sides get a third of the width when the middle is used, else nearly half.
        val sideMax = if (showCenter) width / 3 else width / 2 - gap
        if (left.isNotEmpty()) {
            InfoGroup(left, values, colors, Modifier.align(Alignment.CenterStart).padding(start = start).widthIn(max = sideMax - start / 2))
        }
        if (right.isNotEmpty()) {
            InfoGroup(right, values, colors, Modifier.align(Alignment.CenterEnd).padding(end = end).widthIn(max = sideMax - end / 2))
        }
        if (showCenter) {
            val inset = if (left.isNotEmpty() || right.isNotEmpty()) width / 3 - maxOf(start, end) else 0.dp
            InfoGroup(
                center, values, colors,
                Modifier.align(Alignment.Center).padding(start = start + inset.coerceAtLeast(0.dp), end = end + inset.coerceAtLeast(0.dp)),
                centered = true,
            )
        }
    }
}

/** Items of one slot, separated by dots. */
@Composable
private fun InfoGroup(items: List<InfoItem>, v: InfoValues, colors: ReaderColors, modifier: Modifier, centered: Boolean = false) {
    val style = MaterialTheme.typography.labelMedium
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, item ->
            if (i > 0) Text("·", style = style, color = colors.secondary)
            when (item) {
                InfoItem.BATTERY -> {
                    val battery by rememberBattery()
                    battery?.let { b ->
                        BatteryGlyph(b, colors.secondary)
                        Text("${b.percent}%", style = style, color = colors.secondary, maxLines = 1)
                    }
                }
                InfoItem.CLOCK -> {
                    val time by rememberClock()
                    Text(time, style = style, color = colors.secondary, maxLines = 1)
                }
                else -> Text(
                    infoText(item, v),
                    style = style,
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                    modifier = if (item == InfoItem.CHAPTER_TITLE || item == InfoItem.BOOK_TITLE) Modifier.weight(1f, fill = false) else Modifier,
                )
            }
        }
    }
}

private fun infoText(item: InfoItem, v: InfoValues): String {
    val count = v.pageCount.coerceAtLeast(1)
    val chapters = v.chapterCount.coerceAtLeast(1)
    return when (item) {
        InfoItem.CHAPTER_TITLE -> v.chapterTitle
        InfoItem.BOOK_TITLE -> v.bookTitle
        InfoItem.PAGE -> "${v.page + 1} / $count"
        InfoItem.CHAPTER -> "Ch ${v.chapterIndex + 1} / $chapters"
        InfoItem.CHAPTER_PERCENT -> "${((v.page + 1) * 100f / count).roundToInt().coerceIn(0, 100)}%"
        InfoItem.BOOK_PERCENT -> "${(((v.chapterIndex + (v.page + 1f) / count) / chapters) * 100).roundToInt().coerceIn(0, 100)}%"
        InfoItem.CLOCK, InfoItem.BATTERY -> ""
    }
}

internal data class BatteryInfo(val percent: Int, val charging: Boolean)

/** Current time, refreshed on each minute boundary, in the user's 12/24-hour format. */
@Composable
private fun rememberClock(): State<String> {
    val context = LocalContext.current
    return produceState(DateFormat.getTimeFormat(context).format(System.currentTimeMillis())) {
        while (true) {
            val now = System.currentTimeMillis()
            value = DateFormat.getTimeFormat(context).format(now)
            delay(60_000 - now % 60_000 + 50)
        }
    }
}

/** Battery level from the sticky ACTION_BATTERY_CHANGED broadcast (no permission needed). */
@Composable
private fun rememberBattery(): State<BatteryInfo?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<BatteryInfo?>(null) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                state.value = intent.toBatteryInfo()
            }
        }
        val sticky = ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sticky?.toBatteryInfo()?.let { state.value = it }
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state
}

private fun Intent.toBatteryInfo(): BatteryInfo? {
    val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    val status = getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    return BatteryInfo(level * 100 / scale, charging)
}

@Composable
private fun BatteryGlyph(info: BatteryInfo, color: Color) {
    Canvas(Modifier.size(width = 20.dp, height = 10.dp)) {
        val stroke = 1.2.dp.toPx()
        val nub = 2.dp.toPx()
        val body = Size(size.width - nub - stroke, size.height - stroke)
        val origin = Offset(stroke / 2, stroke / 2)
        drawRoundRect(color, origin, body, CornerRadius(2.dp.toPx()), style = Stroke(stroke))
        drawRect(color, Offset(size.width - nub, size.height * 0.3f), Size(nub, size.height * 0.4f))
        val inset = stroke * 1.6f
        val fill = (body.width - inset * 2) * info.percent / 100f
        val fillColor = if (info.percent <= 15 && !info.charging) Color(0xFFD9443A) else color
        drawRect(fillColor, Offset(origin.x + inset, origin.y + inset), Size(fill, body.height - inset * 2))
        if (info.charging) {
            // Small lightning bolt over the cells.
            val w = body.width
            val h = body.height
            val bolt = Path().apply {
                moveTo(origin.x + w * 0.55f, origin.y + h * 0.05f)
                lineTo(origin.x + w * 0.35f, origin.y + h * 0.55f)
                lineTo(origin.x + w * 0.5f, origin.y + h * 0.55f)
                lineTo(origin.x + w * 0.42f, origin.y + h * 0.95f)
                lineTo(origin.x + w * 0.66f, origin.y + h * 0.42f)
                lineTo(origin.x + w * 0.5f, origin.y + h * 0.42f)
                close()
            }
            drawPath(bolt, Color.White)
        }
    }
}
