@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

/**
 * A Mihon source's search filters, as Mihon and TachiyomiSY show them: headers, separators,
 * drop-downs, text fields, check boxes, include / exclude boxes, groups and sort orders. The
 * filters are the source's own objects; the sheet changes them and [version] redraws it.
 */
@Composable
internal fun ComicFilterSheet(
    filters: FilterList,
    version: Int,
    onChanged: () -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onReset) { Text("Reset") }
            Spacer(Modifier.weight(1f))
            Button(onClick = onApply) { Text("Filter") }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 8.dp)) {
            // Drawn again whenever a filter changes (the filters themselves aren't observable).
            key(version) {
                for (filter in filters) FilterItem(filter, onChanged)
            }
        }
    }
}

@Composable
private fun FilterItem(filter: Filter<*>, onChanged: () -> Unit, nested: Boolean = false) {
    val start = if (nested) 32.dp else 16.dp
    when (filter) {
        is Filter.Header -> Text(
            filter.name,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = start, end = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        is Filter.Separator -> HorizontalDivider(Modifier.padding(vertical = 8.dp))
        is Filter.CheckBox -> Row(
            Modifier.fillMaxWidth().clickable {
                filter.state = !filter.state
                onChanged()
            }.padding(start = start - 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = filter.state, onCheckedChange = {
                filter.state = it
                onChanged()
            })
            Text(filter.name, style = MaterialTheme.typography.bodyLarge)
        }
        is Filter.TriState -> Row(
            Modifier.fillMaxWidth().clickable {
                filter.state = (filter.state + 1) % 3
                onChanged()
            }.padding(start = start - 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TriStateCheckbox(
                state = when (filter.state) {
                    Filter.TriState.STATE_INCLUDE -> ToggleableState.On
                    Filter.TriState.STATE_EXCLUDE -> ToggleableState.Indeterminate
                    else -> ToggleableState.Off
                },
                onClick = {
                    filter.state = (filter.state + 1) % 3
                    onChanged()
                },
            )
            Text(
                filter.name + when (filter.state) {
                    Filter.TriState.STATE_INCLUDE -> "  (only)"
                    Filter.TriState.STATE_EXCLUDE -> "  (hidden)"
                    else -> ""
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        is Filter.Text -> OutlinedTextField(
            value = filter.state,
            onValueChange = {
                filter.state = it
                onChanged()
            },
            label = { Text(filter.name) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(start = start, end = 16.dp, top = 4.dp, bottom = 4.dp),
        )
        is Filter.Select<*> -> SelectItem(filter, onChanged, start)
        is Filter.Sort -> SortItem(filter, onChanged, start)
        is Filter.Group<*> -> GroupItem(filter, onChanged, start)
        else -> Unit
    }
}

@Composable
private fun SelectItem(filter: Filter.Select<*>, onChanged: () -> Unit, start: androidx.compose.ui.unit.Dp) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(start = start, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(filter.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Box {
            Text(
                filter.values.getOrNull(filter.state)?.toString().orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                filter.values.forEachIndexed { i, v ->
                    DropdownMenuItem(
                        text = { Text(v.toString()) },
                        leadingIcon = { if (i == filter.state) Icon(SylphIcons.Check, contentDescription = null) },
                        onClick = {
                            filter.state = i
                            open = false
                            onChanged()
                        },
                    )
                }
            }
        }
        Icon(SylphIcons.ArrowDown, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(18.dp))
    }
}

@Composable
private fun SortItem(filter: Filter.Sort, onChanged: () -> Unit, start: androidx.compose.ui.unit.Dp) {
    var expanded by remember { mutableStateOf(false) }
    ExpandableHeader(filter.name, expanded, start) { expanded = !expanded }
    if (!expanded) return
    filter.values.forEachIndexed { i, label ->
        val selected = filter.state?.index == i
        Row(
            Modifier.fillMaxWidth().clickable {
                // Again on the chosen order reverses it, as in Mihon.
                filter.state = Filter.Sort.Selection(i, if (selected) !(filter.state?.ascending ?: false) else false)
                onChanged()
            }.padding(start = start + 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(if (filter.state?.ascending == true) SylphIcons.ArrowUp else SylphIcons.ArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            } else {
                Spacer(Modifier.width(24.dp))
            }
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun GroupItem(filter: Filter.Group<*>, onChanged: () -> Unit, start: androidx.compose.ui.unit.Dp) {
    var expanded by remember { mutableStateOf(false) }
    val active = filter.state.count { item ->
        when (item) {
            is Filter.CheckBox -> item.state
            is Filter.TriState -> item.state != Filter.TriState.STATE_IGNORE
            else -> false
        }
    }
    ExpandableHeader(filter.name + if (active > 0) "  ($active)" else "", expanded, start) { expanded = !expanded }
    if (!expanded) return
    for (item in filter.state) {
        if (item is Filter<*>) FilterItem(item, onChanged, nested = true)
    }
}

@Composable
private fun ExpandableHeader(title: String, expanded: Boolean, start: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = start, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(if (expanded) SylphIcons.ArrowUp else SylphIcons.ArrowDown, contentDescription = if (expanded) "Collapse" else "Expand")
    }
}
