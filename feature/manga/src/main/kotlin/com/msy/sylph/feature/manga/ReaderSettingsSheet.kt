package com.msy.sylph.feature.manga

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.model.MediaKind
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The reader's settings, as TachiyomiSY's sheet: Reading mode (this series' mode and rotation,
 * then the paged or long strip options), General, and Custom filter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSettingsSheet(
    prefs: ReaderPrefs,
    onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit,
    /** This series' own mode; null follows the default. */
    seriesMode: PageMode?,
    mode: PageMode,
    onSeriesMode: (PageMode?) -> Unit,
    rotation: ReaderRotation,
    onRotation: (ReaderRotation) -> Unit,
    tapZones: TapZones?,
    onTapZones: (TapZones?) -> Unit,
    crop: Boolean?,
    onCrop: (Boolean?) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf("Reading mode", "General", "Custom filter").forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp),
        ) {
            when (tab) {
                0 -> ReadingModeTab(prefs, onChange, seriesMode, mode, onSeriesMode, rotation, onRotation, tapZones, onTapZones, crop, onCrop)
                1 -> GeneralTab(prefs, onChange)
                else -> FilterTab(prefs, onChange)
            }
        }
    }
}

@Composable
private fun ReadingModeTab(
    prefs: ReaderPrefs,
    onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit,
    seriesMode: PageMode?,
    mode: PageMode,
    onSeriesMode: (PageMode?) -> Unit,
    rotation: ReaderRotation,
    onRotation: (ReaderRotation) -> Unit,
    tapZones: TapZones?,
    onTapZones: (TapZones?) -> Unit,
    crop: Boolean?,
    onCrop: (Boolean?) -> Unit,
) {
    // "Default" follows More › Settings › Comic reader; anything else is for this series only.
    Header("For this series")
    Label("Reading mode")
    Chips(listOf<PageMode?>(null) + PageMode.entries, seriesMode, { it?.label ?: "Default" }, onSeriesMode)
    Label("Rotation")
    Chips(ReaderRotation.entries, rotation, { it.label }, onRotation)
    Label("Tap zones")
    Chips(listOf<TapZones?>(null) + TapZones.entries.filter { it != TapZones.DEFAULT }, tapZones, { it?.label ?: "Default" }, onTapZones)
    Label("Crop borders")
    Chips(listOf(null, true, false), crop, { when (it) { null -> "Default"; true -> "On"; false -> "Off" } }, onCrop)
    if (mode.isStrip) {
        Header(mode.label)
        SliderRow("Side padding", prefs.sidePadding.toFloat(), 0f..25f, 4, "${prefs.sidePadding}%") { v -> onChange { it.copy(sidePadding = (v / 5).roundToInt() * 5) } }
        Check("Smooth auto scroll", prefs.smoothAutoScroll) { v -> onChange { it.copy(smoothAutoScroll = v) } }
        Check("Double tap to zoom", prefs.stripDoubleTapZoom) { v -> onChange { it.copy(stripDoubleTapZoom = v) } }
        Check("Disable zoom out", prefs.disableZoomOut) { v -> onChange { it.copy(disableZoomOut = v) } }
    } else {
        Header("Paged")
        Check("Animate page transitions", prefs.animatePages) { v -> onChange { it.copy(animatePages = v) } }
        Check("Split wide pages", prefs.splitWidePages) { v -> onChange { it.copy(splitWidePages = v, rotateWidePages = it.rotateWidePages && !v) } }
        Check("Rotate wide pages to fit", prefs.rotateWidePages) { v -> onChange { it.copy(rotateWidePages = v, splitWidePages = it.splitWidePages && !v) } }
        Check("Double tap to zoom", prefs.doubleTapZoom) { v -> onChange { it.copy(doubleTapZoom = v) } }
    }
}

@Composable
private fun GeneralTab(prefs: ReaderPrefs, onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit) {
    Label("Background color")
    Chips(ReaderBackground.entries, prefs.background, { it.label }) { b -> onChange { it.copy(background = b) } }
    Check("Show page number", prefs.showPageNumber) { v -> onChange { it.copy(showPageNumber = v) } }
    Label("Use vertical chapter navigator in")
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in PageMode.entries) {
            val on = m in prefs.verticalNavigator
            FilterChip(selected = on, onClick = { onChange { it.copy(verticalNavigator = if (on) it.verticalNavigator - m else it.verticalNavigator + m) } }, label = { Text(m.label) })
        }
    }
    // Placing and sizing the navigator only matters once a mode uses it.
    val navigator = prefs.verticalNavigator.isNotEmpty()
    Check("Place vertical navigator on the left side", prefs.verticalNavigatorLeft, enabled = navigator) { v -> onChange { it.copy(verticalNavigatorLeft = v) } }
    SliderRow("Vertical navigator height", prefs.verticalNavigatorHeight.toFloat(), 30f..90f, 11, "${prefs.verticalNavigatorHeight}", enabled = navigator) { v ->
        onChange { it.copy(verticalNavigatorHeight = (v / 5).roundToInt() * 5) }
    }
    Check("Fullscreen", prefs.fullscreen) { v -> onChange { it.copy(fullscreen = v) } }
    Check("Keep screen on", prefs.keepScreenOn) { v -> onChange { it.copy(keepScreenOn = v) } }
    Check("Show actions on long tap", prefs.longTapActions) { v -> onChange { it.copy(longTapActions = v) } }
    Check("Always show chapter transition", prefs.alwaysShowTransition) { v -> onChange { it.copy(alwaysShowTransition = v) } }
    Check("Flash on page change", prefs.flashOnPageChange) { v -> onChange { it.copy(flashOnPageChange = v) } }
    Check("Auto webtoon mode", prefs.autoWebtoon) { v -> onChange { it.copy(autoWebtoon = v) } }
}

@Composable
private fun FilterTab(prefs: ReaderPrefs, onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit) {
    Check("Custom brightness", prefs.customBrightness) { v -> onChange { it.copy(customBrightness = v) } }
    if (prefs.customBrightness) {
        SliderRow("Brightness", prefs.brightness.toFloat(), -75f..100f, 0, "${prefs.brightness}") { v -> onChange { it.copy(brightness = v.roundToInt()) } }
    }
    Check("Custom color filter", prefs.customColorFilter) { v -> onChange { it.copy(customColorFilter = v) } }
    if (prefs.customColorFilter) {
        val c = prefs.filterColor
        fun channel(shift: Int) = (c ushr shift) and 0xff
        fun with(shift: Int, value: Float): Int = (c and (0xff shl shift).inv()) or (value.roundToInt().coerceIn(0, 255) shl shift)
        SliderRow("Red", channel(16).toFloat(), 0f..255f, 0, "${channel(16)}") { v -> onChange { it.copy(filterColor = with(16, v)) } }
        SliderRow("Green", channel(8).toFloat(), 0f..255f, 0, "${channel(8)}") { v -> onChange { it.copy(filterColor = with(8, v)) } }
        SliderRow("Blue", channel(0).toFloat(), 0f..255f, 0, "${channel(0)}") { v -> onChange { it.copy(filterColor = with(0, v)) } }
        SliderRow("Alpha", channel(24).toFloat(), 0f..255f, 0, "${channel(24)}") { v -> onChange { it.copy(filterColor = with(24, v)) } }
        Label("Color filter blend mode")
        Chips(FilterBlend.entries, prefs.filterBlend, { it.label }) { b -> onChange { it.copy(filterBlend = b) } }
    }
    Check("Grayscale", prefs.grayscale) { v -> onChange { it.copy(grayscale = v) } }
    Check("Inverted", prefs.inverted) { v -> onChange { it.copy(inverted = v) } }
}

@Composable
internal fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))
}

@Composable
internal fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in options) FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) })
    }
}

@Composable
internal fun Check(text: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Checkbox) { onChange(!checked) }.padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}

@Composable
internal fun SliderRow(
    text: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    shown: String,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.bodyMedium, color = color)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, enabled = enabled)
    }
}

/**
 * More › Settings › Comic reader: what every series starts with. A series can change any of
 * these for itself in the reader (Settings › Reading mode › For this series).
 */
@Composable
fun ComicReaderSettingsScreen(settings: PageReaderSettings) {
    val prefs by settings.reader.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(settings.defaultFor(MediaKind.MANGA)) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            "These are the defaults. In the reader, Settings › Reading mode › For this series changes them for one series.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Label("Default reading mode")
        Chips(PageMode.entries, mode, { it.label }) { m ->
            mode = m
            settings.setDefault(MediaKind.MANGA, m)
        }
        Label("Default rotation")
        Chips(ReaderRotation.entries, prefs.defaultRotation, { if (it == ReaderRotation.DEFAULT) "Follow system" else it.label }) { r ->
            settings.updateReader { it.copy(defaultRotation = r) }
        }
        Label("Tap zones, paged")
        Chips(TapZones.entries, prefs.pagedTapZones, { it.label }) { z -> settings.updateReader { it.copy(pagedTapZones = z) } }
        Label("Tap zones, long strip")
        Chips(TapZones.entries, prefs.stripTapZones, { it.label }) { z -> settings.updateReader { it.copy(stripTapZones = z) } }
        Header("Crop borders")
        Check("Paged", prefs.pagedCropBorders) { v -> settings.updateReader { it.copy(pagedCropBorders = v) } }
        Check("Long strip", prefs.stripCropBorders) { v -> settings.updateReader { it.copy(stripCropBorders = v) } }
    }
}
