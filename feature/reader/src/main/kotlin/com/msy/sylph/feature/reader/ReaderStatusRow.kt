package com.msy.sylph.feature.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

/**
 * The reader's own top line. In fullscreen with clock and battery on (the e-reader look):
 * time on the left, chapter title in the middle, battery on the right. Otherwise just
 * the chapter title.
 */
@Composable
internal fun ReaderStatusRow(title: String, showClockAndBattery: Boolean, colors: ReaderColors) {
    val style = MaterialTheme.typography.labelMedium
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showClockAndBattery) {
            val time by rememberClock()
            Text(time, style = style, color = colors.secondary, modifier = Modifier.width(64.dp))
        }
        Text(
            title,
            style = style,
            color = colors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        if (showClockAndBattery) {
            val battery by rememberBattery()
            Row(
                Modifier.width(64.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                battery?.let { b ->
                    BatteryGlyph(b, colors.secondary)
                    Text("${b.percent}%", style = style, color = colors.secondary)
                }
            }
        }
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
