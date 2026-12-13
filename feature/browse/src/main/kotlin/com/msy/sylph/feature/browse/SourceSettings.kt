package com.msy.sylph.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.msy.sylph.source.lnreader.SourceSetting

/**
 * A source's own settings (an LNReader plugin's settings, such as "Hide locked chapters"),
 * saved as they change. [onClose] says whether anything changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourceSettingsSheet(
    web: WebNovels,
    sourceId: String,
    name: String,
    settings: List<SourceSetting>,
    onClose: (changed: Boolean) -> Unit,
) {
    val values = remember { mutableStateMapOf<String, Any>() }
    var loaded by remember { mutableStateOf(false) }
    // Typed text is saved on Done or when the sheet closes, not letter by letter.
    val typed = remember { mutableStateMapOf<String, String>() }
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(sourceId) {
        settings.forEach { values[it.key] = web.extensions.settingValue(sourceId, it) }
        loaded = true
    }

    fun set(setting: SourceSetting, value: Any) {
        if (values[setting.key] == value) return
        values[setting.key] = value
        changed = true
        web.saveSetting(sourceId, setting, value)
    }

    fun saveTyped() {
        for ((key, text) in typed.toMap()) {
            settings.firstOrNull { it.key == key }?.let { set(it, text) }
        }
        typed.clear()
    }

    val focus = LocalFocusManager.current
    ModalBottomSheet(
        onDismissRequest = {
            saveTyped()
            onClose(changed)
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Text(
            "$name settings",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
        )
        if (!loaded) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().navigationBarsPadding().imePadding(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(settings, key = { it.key }) { s ->
                    when (s) {
                        is SourceSetting.Switch -> {
                            val on = values[s.key] as? Boolean ?: s.default
                            Row(
                                Modifier.fillMaxWidth()
                                    .toggleable(value = on, role = Role.Switch, onValueChange = { set(s, it) })
                                    .padding(horizontal = 24.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(s.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 16.dp))
                                Switch(checked = on, onCheckedChange = null)
                            }
                        }
                        is SourceSetting.Text -> OutlinedTextField(
                            value = typed[s.key] ?: values[s.key] as? String ?: s.default,
                            onValueChange = { typed[s.key] = it },
                            label = { Text(s.label) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                saveTyped()
                                focus.clearFocus()
                            }),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                        is SourceSetting.Select -> Column(Modifier.padding(vertical = 8.dp)) {
                            SettingTitle(s.label)
                            val chosen = values[s.key] as? String ?: s.default
                            s.options.forEach { option ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .selectable(selected = option.value == chosen, role = Role.RadioButton, onClick = { set(s, option.value) })
                                        .padding(horizontal = 24.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = option.value == chosen, onClick = null)
                                    Text(option.label, modifier = Modifier.padding(start = 16.dp))
                                }
                            }
                        }
                        is SourceSetting.Checkboxes -> Column(Modifier.padding(vertical = 8.dp)) {
                            SettingTitle(s.label)
                            @Suppress("UNCHECKED_CAST")
                            val chosen = values[s.key] as? Set<String> ?: s.default
                            s.options.forEach { option ->
                                val on = option.value in chosen
                                Row(
                                    Modifier.fillMaxWidth()
                                        .toggleable(
                                            value = on,
                                            role = Role.Checkbox,
                                            onValueChange = { set(s, if (it) chosen + option.value else chosen - option.value) },
                                        )
                                        .padding(horizontal = 24.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = on, onCheckedChange = null)
                                    Text(option.label, modifier = Modifier.padding(start = 16.dp))
                                }
                            }
                        }
                    }
                }
                item {
                    Text(
                        "Changes apply from the next list or chapter the source reads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}
