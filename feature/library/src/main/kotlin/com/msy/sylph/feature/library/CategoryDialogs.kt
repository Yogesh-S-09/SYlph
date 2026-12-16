package com.msy.sylph.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.data.Category
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.launch

/** Add, rename, reorder and delete library categories. */
@Composable
internal fun CategoriesDialog(
    categories: List<Category>,
    onCreate: (String) -> Unit,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onMove: (Long, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf<Category?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Category?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Categories") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (categories.isEmpty()) {
                    Text(
                        "No categories yet. Books without a category stay in \"Default\".",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(categories, key = { _, c -> c.id }) { i, c ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onMove(c.id, -1) }, enabled = i > 0) { Icon(SylphIcons.ArrowUp, "Move up") }
                            IconButton(onClick = { onMove(c.id, 1) }, enabled = i < categories.lastIndex) {
                                Icon(SylphIcons.ArrowDown, "Move down")
                            }
                            IconButton(onClick = { editing = c }) { Icon(SylphIcons.Edit, "Rename") }
                            IconButton(onClick = { deleting = c }) { Icon(SylphIcons.Delete, "Delete") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )

    if (creating) {
        NameDialog("New category", "", existing = categories.map { it.name }, onDismiss = { creating = false }) {
            onCreate(it)
            creating = false
        }
    }
    editing?.let { c ->
        NameDialog("Rename category", c.name, existing = categories.filter { it.id != c.id }.map { it.name }, onDismiss = { editing = null }) {
            onRename(c.id, it)
            editing = null
        }
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${c.name}\"?") },
            text = { Text("Its books are not removed; books left without a category go back to \"Default\".") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(c.id)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, existing: List<String>, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val trimmed = name.trim()
    val duplicate = existing.any { it.equals(trimmed, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Name") },
                singleLine = true,
                isError = duplicate,
                supportingText = if (duplicate) { { Text("A category with this name already exists") } } else null,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(trimmed) }, enabled = trimmed.isNotEmpty() && !duplicate) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Categories as a page (More → Categories): add, rename, reorder, delete. */
@Composable
fun CategoriesScreen(repo: LibraryRepository, shelf: Shelf) {
    val categories by remember(shelf) { repo.categories(shelf) }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Category?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    Box(Modifier.fillMaxSize()) {
        if (categories.isEmpty()) {
            Text(
                "No categories yet. Books without a category stay in \"Default\". Tap Add to create one.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            itemsIndexed(categories, key = { _, c -> c.id }) { i, c ->
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(SylphIcons.Label, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        c.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 16.dp),
                    )
                    IconButton(onClick = { scope.launch { repo.moveCategory(shelf, c.id, -1) } }, enabled = i > 0) { Icon(SylphIcons.ArrowUp, "Move up") }
                    IconButton(onClick = { scope.launch { repo.moveCategory(shelf, c.id, 1) } }, enabled = i < categories.lastIndex) {
                        Icon(SylphIcons.ArrowDown, "Move down")
                    }
                    IconButton(onClick = { editing = c }) { Icon(SylphIcons.Edit, "Rename") }
                    IconButton(onClick = { deleting = c }) { Icon(SylphIcons.Delete, "Delete") }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { creating = true },
            icon = { Icon(SylphIcons.Add, contentDescription = null) },
            text = { Text("Add") },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp),
        )
    }
    if (creating) {
        NameDialog("New category", "", existing = categories.map { it.name }, onDismiss = { creating = false }) {
            scope.launch { repo.createCategory(shelf, it) }
            creating = false
        }
    }
    editing?.let { c ->
        NameDialog("Rename category", c.name, existing = categories.filter { it.id != c.id }.map { it.name }, onDismiss = { editing = null }) {
            scope.launch { repo.renameCategory(shelf, c.id, it) }
            editing = null
        }
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${c.name}\"?") },
            text = { Text("Its books are not removed; books left without a category go back to \"Default\".") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repo.deleteCategory(shelf, c.id) }
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Choose the categories of the selected books (none = "Default"). */
@Composable
internal fun MoveToCategoriesDialog(
    categories: List<Category>,
    initial: Set<Long>,
    onEditCategories: () -> Unit,
    onConfirm: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var checked by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set categories") },
        text = {
            if (categories.isEmpty()) {
                Text("You have no categories yet.")
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(categories, key = { _, c -> c.id }) { _, c ->
                        CheckRow(c.name, c.id in checked) { on -> checked = if (on) checked + c.id else checked - c.id }
                    }
                }
            }
        },
        confirmButton = {
            if (categories.isEmpty()) {
                TextButton(onClick = onEditCategories) { Text("Add categories") }
            } else {
                TextButton(onClick = { onConfirm(checked) }) { Text("OK") }
            }
        },
        dismissButton = {
            Row {
                if (categories.isNotEmpty()) TextButton(onClick = onEditCategories) { Text("Edit") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
