@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.designsystem.icon.SylphIcons
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The Browse tab: the OPDS catalogues, with add, edit and remove. */
@Composable
fun BrowseScreen(browse: Browse, onOpen: (Catalogue) -> Unit) {
    val store = browse.catalogues
    val catalogues by store.catalogues.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Catalogue?>(null) }
    var removing by remember { mutableStateOf<Catalogue?>(null) }
    val addNew = { editing = Catalogue(id = store.newId(), title = "", url = "") }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Browse") },
            // The home Scaffold already pads for the status bar and cutout.
            windowInsets = WindowInsets(0),
            actions = { IconButton(onClick = addNew) { Icon(SylphIcons.Add, contentDescription = "Add catalogue") } },
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { SectionTitle("Catalogues") }
            items(catalogues, key = { it.id }) { c ->
                CatalogueRow(c, onClick = { onOpen(c) }, onEdit = { editing = c }, onRemove = { removing = c })
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = addNew).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SylphIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(24.dp))
                    Text("Add a catalogue", color = MaterialTheme.colorScheme.primary)
                }
            }
            if (store.missingPresets) {
                item {
                    TextButton(onClick = store::restorePresets, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text("Add Project Gutenberg again")
                    }
                }
            }
            item { AboutCatalogues() }
        }
    }

    editing?.let { c ->
        CatalogueDialog(
            initial = c,
            isNew = catalogues.none { it.id == c.id },
            onDismiss = { editing = null },
            onSave = {
                store.save(it)
                editing = null
            },
        )
    }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${c.title}?") },
            text = { Text("Books you downloaded from it stay in your library.") },
            confirmButton = {
                TextButton(onClick = {
                    store.remove(c.id)
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CatalogueRow(c: Catalogue, onClick: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                c.title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                c.host + if (c.hasSignIn) " · signed in as ${c.username}" else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More for ${c.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Edit") },
                    leadingIcon = { Icon(SylphIcons.Edit, contentDescription = null) },
                    onClick = {
                        menu = false
                        onEdit()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Remove") },
                    leadingIcon = { Icon(SylphIcons.Delete, contentDescription = null) },
                    onClick = {
                        menu = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun AboutCatalogues() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("OPDS catalogues", style = MaterialTheme.typography.titleSmall)
            Text(
                "Browse and search online libraries, then download books straight into your library. Add your own server too:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Calibre, Calibre-Web: http://server:port/opds\n" +
                    "Komga: http://server:port/opds/v1.2/catalog\n" +
                    "Kavita: the OPDS address from your user settings (it includes your key)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Sylph opens EPUB books. Manga, anime and extensions come in later versions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** Add or edit a catalogue: name, OPDS address, and an optional user name and password. */
@Composable
internal fun CatalogueDialog(initial: Catalogue, isNew: Boolean, onDismiss: () -> Unit, onSave: (Catalogue) -> Unit) {
    var title by remember { mutableStateOf(initial.title) }
    var url by remember { mutableStateOf(initial.url) }
    var user by remember { mutableStateOf(initial.username.orEmpty()) }
    var password by remember { mutableStateOf(initial.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }

    val address = url.trim().let { if (it.isEmpty() || "://" in it) it else "https://$it" }
    val parsed = address.toHttpUrlOrNull()
    val error = when {
        url.isBlank() -> null
        parsed == null -> "Enter a web address, e.g. http://192.168.1.20:8080/opds"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add catalogue" else "Edit catalogue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("OPDS address") },
                    placeholder = { Text("https://example.org/opds") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    placeholder = { Text(parsed?.host ?: "My library") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Sign-in, only if the server asks for one:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("User name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) { Text(if (showPassword) "Hide" else "Show") }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (parsed?.isHttps == false && user.isNotBlank()) {
                    Text(
                        "Without https the password travels unencrypted. Use this only on your home network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = {
                    val sameAddress = address == initial.url
                    onSave(
                        initial.copy(
                            title = title.trim().ifEmpty { parsed!!.host },
                            url = address,
                            // A preset's search address only fits its own server.
                            searchTemplate = initial.searchTemplate.takeIf { sameAddress },
                            username = user.trim().ifEmpty { null },
                            password = password.takeIf { user.isNotBlank() },
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
