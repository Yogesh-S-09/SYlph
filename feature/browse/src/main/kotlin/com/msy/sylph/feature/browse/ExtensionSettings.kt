@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.preference.DialogPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.TwoStatePreference
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.preferenceKey

/**
 * A Mihon extension's settings, as Mihon shows them: the extension fills an androidx
 * `PreferenceScreen` (stored in its own `source_<id>` preferences), drawn here with Compose.
 * Each change is offered to the extension first (`callChangeListener`), then saved.
 */
@Composable
fun ExtensionSettingsScreen(extensions: TachiyomiExtensions, sourceId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val source = remember(sourceId) { extensions.source(sourceId) as? ConfigurableSource }
    val screen = remember(source) { source?.let { runCatching { buildScreen(context, it) } } }
    var version by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<DialogPreference?>(null) }
    val changed: () -> Unit = { version++ }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Column {
                        Text(source?.name ?: "Settings", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        source?.let { Text(sourceLanguageName(it.language), style = MaterialTheme.typography.labelMedium) }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
            )
            val built = screen?.getOrNull()
            when {
                source == null -> Message("This source has no settings, or its extension isn't installed.")
                built == null -> Message("The extension's settings couldn't be opened: ${screen?.exceptionOrNull()?.message}")
                else -> {
                    val items = remember(built, version) { visible(built) }
                    if (items.isEmpty()) Message("This source has no settings.")
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(items) { p -> PreferenceRow(p, changed, onDialog = { dialog = it }) }
                    }
                }
            }
        }
    }
    dialog?.let { p -> PreferenceDialog(p, onDone = { dialog = null; changed() }) }
}

// PreferenceManager's constructor is marked library-internal, but it is the only way to make a
// PreferenceScreen outside a fragment; Mihon builds extension settings the same way.
@SuppressLint("RestrictedApi")
private fun buildScreen(context: Context, source: ConfigurableSource): PreferenceScreen {
    val manager = PreferenceManager(context)
    manager.sharedPreferencesName = source.preferenceKey()
    manager.sharedPreferencesMode = Context.MODE_PRIVATE
    val screen = manager.createPreferenceScreen(context)
    source.setupPreferenceScreen(screen)
    return screen
}

/** Visible preferences in order; categories become headers with their children after them. */
private fun visible(group: PreferenceGroup): List<Preference> = buildList {
    for (i in 0 until group.preferenceCount) {
        val p = group.getPreference(i)
        if (!p.isVisible) continue
        add(p)
        if (p is PreferenceGroup) addAll(visible(p))
    }
}

@SuppressLint("RestrictedApi")
@Composable
private fun PreferenceRow(p: Preference, changed: () -> Unit, onDialog: (DialogPreference) -> Unit) {
    if (p is PreferenceCategory) {
        Text(
            p.title?.toString().orEmpty(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        )
        return
    }
    val enabled = p.isEnabled
    val summary = runCatching { p.summary?.toString() }.getOrNull()
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) {
                when (p) {
                    is TwoStatePreference -> {
                        val next = !p.isChecked
                        if (p.callChangeListener(next)) p.isChecked = next
                        changed()
                    }
                    is DialogPreference -> onDialog(p)
                    else -> {
                        p.onPreferenceClickListener?.onPreferenceClick(p)
                        changed()
                    }
                }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                p.title?.toString().orEmpty(),
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            )
            if (!summary.isNullOrBlank()) {
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (p is TwoStatePreference) {
            Switch(checked = p.isChecked, enabled = enabled, onCheckedChange = { next ->
                if (p.callChangeListener(next)) p.isChecked = next
                changed()
            }, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun PreferenceDialog(p: DialogPreference, onDone: () -> Unit) {
    val title = (p.dialogTitle ?: p.title)?.toString().orEmpty()
    when (p) {
        is ListPreference -> {
            val entries = p.entries.orEmpty()
            val values = p.entryValues.orEmpty()
            AlertDialog(
                onDismissRequest = onDone,
                title = { Text(title) },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        entries.forEachIndexed { i, label ->
                            val value = values.getOrNull(i)?.toString() ?: return@forEachIndexed
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (p.callChangeListener(value)) p.value = value
                                    onDone()
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = p.value == value, onClick = {
                                    if (p.callChangeListener(value)) p.value = value
                                    onDone()
                                })
                                Text(label.toString())
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
            )
        }
        is MultiSelectListPreference -> {
            val entries = p.entries.orEmpty()
            val values = p.entryValues.orEmpty().map { it.toString() }
            var chosen by remember { mutableStateOf(p.values.toSet()) }
            AlertDialog(
                onDismissRequest = onDone,
                title = { Text(title) },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        entries.forEachIndexed { i, label ->
                            val value = values.getOrNull(i) ?: return@forEachIndexed
                            Row(
                                Modifier.fillMaxWidth().clickable { chosen = if (value in chosen) chosen - value else chosen + value },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = value in chosen, onCheckedChange = { chosen = if (it) chosen + value else chosen - value })
                                Text(label.toString())
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (p.callChangeListener(chosen)) p.values = chosen
                        onDone()
                    }) { Text("OK") }
                },
                dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
            )
        }
        is EditTextPreference -> {
            var text by remember { mutableStateOf(p.text.orEmpty()) }
            AlertDialog(
                onDismissRequest = onDone,
                title = { Text(title) },
                text = {
                    Column {
                        p.dialogMessage?.let { Text(it.toString(), modifier = Modifier.padding(bottom = 8.dp)) }
                        OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (p.callChangeListener(text)) p.text = text
                        onDone()
                    }) { Text("OK") }
                },
                dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
            )
        }
        else -> onDone()
    }
}

@Composable
private fun Message(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
}
