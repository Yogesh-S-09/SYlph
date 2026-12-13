package com.msy.sylph.feature.browse

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.lnreader.AvailablePlugin
import com.msy.sylph.source.lnreader.InstalledPlugin
import com.msy.sylph.source.lnreader.PluginRepository
import java.util.Locale
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Browse › Extensions: updates, the installed sources, those the repositories offer, and the
 * repositories. [refreshing] and [onRefresh] are the top bar's "check again".
 */
@Composable
internal fun ExtensionsTab(web: WebNovels, refreshing: Boolean, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = web.extensions
    val repositories by ext.repositories.collectAsStateWithLifecycle()
    val installed by ext.installed.collectAsStateWithLifecycle()
    val available = remember(repositories) { ext.available() }
    val busy = remember { mutableStateListOf<String>() }
    var adding by remember { mutableStateOf(false) }
    var removingRepo by remember { mutableStateOf<PluginRepository?>(null) }
    var removingPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    // Languages to list: the phone's and English at first, as Mihon does.
    val languages = remember(available) { available.map { it.lang }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER) }
    var chosen by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val shown = chosen ?: remember(languages) { defaultLanguages(languages) }

    fun install(p: AvailablePlugin) {
        if (p.id in busy) return
        busy += p.id
        scope.launch {
            ext.install(p)
                .onSuccess { Toast.makeText(context, "${it.name} ${if (installed.any { i -> i.id == p.id }) "updated" else "installed"}", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, it.message ?: "Couldn't install ${p.name}", Toast.LENGTH_LONG).show() }
            busy -= p.id
        }
    }

    // The lists are read again once per visit (they change when plugins are updated).
    LaunchedEffect(Unit) {
        if (ext.repositories.value.any { System.currentTimeMillis() - it.refreshedAt > REFRESH_MS }) onRefresh()
    }

    val updates = remember(installed, repositories) { installed.mapNotNull { ext.updateFor(it) } }
    Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (repositories.isEmpty()) {
                    item { SectionTitle("Repositories") }
                    item { NoRepositories() }
                    item { AddRow("Add a repository") { adding = true } }
                }

                if (updates.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle("Updates pending (${updates.size})", Modifier.weight(1f))
                            TextButton(onClick = { updates.forEach(::install) }) { Text("Update all") }
                        }
                    }
                }
                if (installed.isNotEmpty()) {
                    item { SectionTitle("Installed") }
                    items(installed, key = { "installed:" + it.id }) { p ->
                        val update = remember(p, repositories) { ext.updateFor(p) }
                        PluginRow(
                            name = p.name,
                            detail = listOf(p.lang, "v" + p.version, hostOf(p.site)).filter { it.isNotBlank() }.joinToString(" · "),
                            iconUrl = p.iconUrl,
                        ) {
                            when {
                                p.id in busy -> CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                                update != null -> FilledTonalButton(onClick = { install(update) }) { Text("Update") }
                            }
                            PluginMenu(onRemove = { removingPlugin = p })
                        }
                    }
                }

                if (available.isNotEmpty()) {
                    item { SectionTitle("Available") }
                    item {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Find a source") },
                            leadingIcon = { Icon(SylphIcons.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (lang in languages) {
                                val on = lang in shown
                                FilterChip(
                                    selected = on,
                                    onClick = { chosen = if (on) shown - lang else shown + lang },
                                    label = { Text(lang) },
                                )
                            }
                        }
                    }
                    val q = query.trim()
                    val list = available.filter { p ->
                        installed.none { it.id == p.id } &&
                            (q.isNotEmpty() || p.lang in shown) &&
                            (q.isEmpty() || p.name.contains(q, ignoreCase = true) || p.site.contains(q, ignoreCase = true))
                    }
                    if (list.isEmpty()) {
                        item {
                            Text(
                                if (q.isNotEmpty()) "No source matches \"$q\"" else "Choose a language above to see its sources",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    items(list, key = { "available:" + it.id }) { p ->
                        PluginRow(
                            name = p.name,
                            detail = listOf(p.lang, "v" + p.version, hostOf(p.site)).filter { it.isNotBlank() }.joinToString(" · "),
                            iconUrl = p.iconUrl,
                        ) {
                            if (p.id in busy) {
                                CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                            } else {
                                OutlinedButton(onClick = { install(p) }) { Text("Install") }
                            }
                        }
                    }
                }

                if (repositories.isNotEmpty()) {
                    item { SectionTitle("Repositories") }
                    items(repositories, key = { "repo:" + it.url }) { repo -> RepositoryRow(repo, onRemove = { removingRepo = repo }) }
                    item { AddRow("Add a repository") { adding = true } }
                }
            }
    }

    if (adding) {
        AddRepositoryDialog(
            onDismiss = { adding = false },
            onAdd = { url, done ->
                scope.launch {
                    ext.addRepository(url)
                        .onSuccess { n ->
                            Toast.makeText(context, "Added: $n source${if (n == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
                            adding = false
                        }
                        .onFailure { done(it.message ?: "Couldn't add the repository") }
                }
            },
        )
    }
    removingRepo?.let { repo ->
        AlertDialog(
            onDismissRequest = { removingRepo = null },
            title = { Text("Remove this repository?") },
            text = { Text("${repo.url}\n\nSources installed from it stay installed, but won't be updated.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { ext.removeRepository(repo.url) }
                    removingRepo = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removingRepo = null }) { Text("Cancel") } },
        )
    }
    removingPlugin?.let { p ->
        AlertDialog(
            onDismissRequest = { removingPlugin = null },
            title = { Text("Remove ${p.name}?") },
            text = { Text("Novels you added from it stay in your library, with their downloaded chapters. New chapters can't be fetched until you install it again.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { ext.uninstall(p.id) }
                    removingPlugin = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removingPlugin = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NoRepositories() {
    Text(
        "Sylph comes with no sources. Sources are LNReader plugins: add the address of a plugin " +
            "repository you trust (it ends in plugins.min.json), then install the sources you want from its list.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun RepositoryRow(repo: PluginRepository, onRemove: () -> Unit) {
    val url = repo.url.toHttpUrlOrNull()
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SylphIcons.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(url?.host ?: repo.url, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                repo.error?.let { "Couldn't be read: $it" }
                    ?: "${repo.plugins.size} source${if (repo.plugins.size == 1) "" else "s"} · ${url?.encodedPath ?: ""}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (repo.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove) { Icon(SylphIcons.Delete, contentDescription = "Remove the repository") }
    }
}

@Composable
private fun PluginRow(name: String, detail: String, iconUrl: String?, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceIcon(iconUrl, name)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun PluginMenu(onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(SylphIcons.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Remove") },
                leadingIcon = { Icon(SylphIcons.Delete, contentDescription = null) },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
    }
}

/** A source's icon, or its first letter while (or if never) it loads. */
@Composable
internal fun SourceIcon(url: String?, name: String, size: androidx.compose.ui.unit.Dp = 40.dp) {
    var loaded by remember(url) { mutableStateOf(false) }
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(if (loaded) Color.Transparent else MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun AddRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SylphIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(24.dp))
        Text(label, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AddRepositoryDialog(onDismiss: () -> Unit, onAdd: (url: String, failed: (String) -> Unit) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Add a repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        error = null
                    },
                    label = { Text("Address of plugins.min.json") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Its sources are programs written by others. They run inside Sylph, fetch pages from " +
                        "their sites and see what you search for there. Sylph doesn't check them: add only " +
                        "repositories you trust, and respect the sites' terms and copyright.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && url.isNotBlank(),
                onClick = {
                    working = true
                    onAdd(url.trim()) {
                        error = it
                        working = false
                    }
                },
            ) { Text(if (working) "Adding…" else "Add") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text("Cancel") } },
    )
}

internal fun hostOf(site: String): String = site.toHttpUrlOrNull()?.host?.removePrefix("www.") ?: site

/** The phone's language and English, among those the repositories list. */
private fun defaultLanguages(all: List<String>): List<String> {
    val phone = Locale.getDefault().let { it.getDisplayLanguage(it) }
    val wanted = listOf(phone, "English")
    return all.filter { lang -> wanted.any { it.equals(lang, ignoreCase = true) } }.ifEmpty { all.take(1) }
}

private const val REFRESH_MS = 6 * 60 * 60 * 1000L
