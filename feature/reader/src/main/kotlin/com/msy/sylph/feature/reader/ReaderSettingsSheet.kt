package com.msy.sylph.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import kotlin.math.roundToInt

private val Tabs = listOf("Text", "Display", "Navigation")

/** Reader settings, laid out like Mihon's reader sheet: one tab per group. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSettingsSheet(
    settings: ReaderSettings,
    onChange: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onDismiss: () -> Unit,
    initialTab: Int = 0,
) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, Tabs.lastIndex)) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        PrimaryTabRow(selectedTabIndex = tab) {
            Tabs.forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (tab) {
                0 -> TextTab(settings, onChange)
                1 -> DisplayTab(settings, onChange)
                else -> NavigationTab(settings, onChange)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextTab(s: ReaderSettings, onChange: ((ReaderSettings) -> ReaderSettings) -> Unit) {
    Stepper("Font size", "${s.fontSize.roundToInt()}", { onChange { it.copy(fontSize = it.fontSize - 1) } }) {
        onChange { it.copy(fontSize = it.fontSize + 1) }
    }
    Stepper("Line spacing", "%.1f".format(s.lineSpacing), { onChange { it.copy(lineSpacing = it.lineSpacing - 0.1f) } }) {
        onChange { it.copy(lineSpacing = it.lineSpacing + 0.1f) }
    }
    Heading("Page colour")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReaderTheme.entries.forEach { theme ->
            FilterChip(s.theme == theme, onClick = { onChange { it.copy(theme = theme) } }, label = { Text(theme.label) })
        }
    }
    Heading("Font")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReaderFont.entries.forEach { font ->
            FilterChip(
                s.font == font,
                onClick = { onChange { it.copy(font = font) } },
                label = { Text(font.label, fontFamily = font.family) },
            )
        }
    }
    SwitchRow("Justify text", s.justify) { v -> onChange { it.copy(justify = v) } }
    SwitchRow("Turn pages with the voice", s.followSpeech) { v -> onChange { it.copy(followSpeech = v) } }
}

@Composable
private fun DisplayTab(s: ReaderSettings, onChange: ((ReaderSettings) -> ReaderSettings) -> Unit) {
    SwitchRow("Fullscreen", s.fullscreen, "Hide the status and navigation bars while reading") { v ->
        onChange { it.copy(fullscreen = v) }
    }
    SwitchRow("Keep screen on", s.keepScreenOn) { v -> onChange { it.copy(keepScreenOn = v) } }
    SwitchRow("Animate page turns", s.animatePageTurns) { v -> onChange { it.copy(animatePageTurns = v) } }
    Heading("Info above and below the text")
    InfoItem.entries.forEach { item ->
        InfoPlacement(item, s.info[item]) { slot ->
            onChange { st -> st.copy(info = if (slot == null) st.info - item else st.info + (item to slot)) }
        }
    }
    TextButton(onClick = { onChange { it.copy(info = DefaultInfo) } }) { Text("Reset layout") }
    Heading("Margins")
    val step = ReaderSettings.MARGIN_STEP
    Stepper("Top", "${s.marginTop}", { onChange { it.copy(marginTop = it.marginTop - step) } }) {
        onChange { it.copy(marginTop = it.marginTop + step) }
    }
    Stepper("Bottom", "${s.marginBottom}", { onChange { it.copy(marginBottom = it.marginBottom - step) } }) {
        onChange { it.copy(marginBottom = it.marginBottom + step) }
    }
    Stepper("Left", "${s.marginLeft}", { onChange { it.copy(marginLeft = it.marginLeft - step) } }) {
        onChange { it.copy(marginLeft = it.marginLeft + step) }
    }
    Stepper("Right", "${s.marginRight}", { onChange { it.copy(marginRight = it.marginRight - step) } }) {
        onChange { it.copy(marginRight = it.marginRight + step) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NavigationTab(s: ReaderSettings, onChange: ((ReaderSettings) -> ReaderSettings) -> Unit) {
    Heading("Tap zones")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TapZones.entries.forEach { zones ->
            FilterChip(s.tapZones == zones, onClick = { onChange { it.copy(tapZones = zones) } }, label = { Text(zones.label) })
        }
    }
    Heading("Invert tap zones")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TapInvert.entries.forEach { invert ->
            FilterChip(
                s.tapInvert == invert,
                onClick = { onChange { it.copy(tapInvert = invert) } },
                label = { Text(invert.label) },
                enabled = s.tapZones != TapZones.DISABLED,
            )
        }
    }
    SwitchRow("Show tap zones when opening a book", s.showTapZonesOnOpen) { v ->
        onChange { it.copy(showTapZonesOnOpen = v) }
    }
    SwitchRow("Volume keys turn pages", s.volumeKeys) { v -> onChange { it.copy(volumeKeys = v) } }
    SwitchRow("Invert volume keys", s.invertVolumeKeys, enabled = s.volumeKeys) { v ->
        onChange { it.copy(invertVolumeKeys = v) }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    summary: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            summary?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onMinus) { Icon(SylphIcons.Remove, contentDescription = "Decrease $label") }
        Text(value, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.width(40.dp))
        IconButton(onClick = onPlus) { Icon(SylphIcons.Add, contentDescription = "Increase $label") }
    }
}

/** One info item and a menu to place it (or hide it). */
@Composable
private fun InfoPlacement(item: InfoItem, slot: InfoSlot?, onPlace: (InfoSlot?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(item.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Box {
            Text(
                slot?.label ?: "Hidden",
                style = MaterialTheme.typography.labelLarge,
                color = if (slot != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                (listOf<InfoSlot?>(null) + InfoSlot.entries).forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option?.label ?: "Hidden") },
                        leadingIcon = { RadioButton(selected = option == slot, onClick = null) },
                        onClick = {
                            open = false
                            onPlace(option)
                        },
                    )
                }
            }
        }
    }
}
