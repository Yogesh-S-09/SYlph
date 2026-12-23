@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.msy.sylph.feature.browse

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.source.tachiyomi.ExtensionRepository
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import kotlinx.coroutines.launch

/** Browse › Extensions › ⋮ › Repositories, as Mihon's extension repos: add, check again, remove. */
@Composable
fun ComicRepositoriesScreen(ext: TachiyomiExtensions, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repositories by ext.repositories.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<ExtensionRepository?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("Comic repositories") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SylphIcons.ArrowBack, contentDescription = "Back") } },
                actions = {
                    if (refreshing) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    } else if (repositories.isNotEmpty()) {
                        IconButton(onClick = {
                            refreshing = true
                            scope.launch {
                                ext.refreshRepositories()
                                refreshing = false
                            }
                        }) { Icon(SylphIcons.Refresh, contentDescription = "Check the repositories again") }
                    }
                },
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 96.dp)) {
                if (repositories.isEmpty()) {
                    item {
                        Text(
                            if (ext.flavor == com.msy.sylph.source.tachiyomi.ExtensionFlavor.ANIYOMI) {
                                "No repositories yet. Add the address of an Aniyomi extension repository you trust (it ends in index.min.json)."
                            } else {
                                "No repositories yet. Add the address of a Mihon extension repository you trust (it ends in index.min.json or repo.json), or of a Paperback 0.8 one (versioning.json)."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(repositories, key = { it.url }) { r ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(SylphIcons.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(r.name ?: hostOf(r.url), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                r.error?.let { "Couldn't be read: $it" } ?: "${r.extensions.size} extensions" + if (r.signingKey != null) " · signed" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { removing = r }) { Icon(SylphIcons.Delete, contentDescription = "Remove ${r.name ?: r.url}") }
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(SylphIcons.Add, contentDescription = null) },
                text = { Text("Add") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp),
            )
        }
    }
    if (adding) {
        RepositoryDialog(
            onDismiss = { adding = false },
            onAdd = { url, failed ->
                scope.launch {
                    ext.addRepository(url)
                        .onSuccess { n ->
                            Toast.makeText(context, "Added: $n extensions", Toast.LENGTH_SHORT).show()
                            adding = false
                        }
                        .onFailure { failed(it.message ?: "Couldn't add the repository") }
                }
            },
        )
    }
    removing?.let { r ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove this repository?") },
            text = { Text("${r.url}\n\nExtensions installed from it stay installed, but won't be updated.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { ext.removeRepository(r.url) }
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** The ⋮ menu's Languages: which languages' comic extensions and sources show. */
@Composable
internal fun ComicLanguagesDialog(ext: TachiyomiExtensions, prefs: SourcePreferences, onDismiss: () -> Unit) {
    val shown by prefs.comicLanguages.collectAsStateWithLifecycle()
    val repositories by ext.repositories.collectAsStateWithLifecycle()
    val installed by ext.installed.collectAsStateWithLifecycle()
    val languages = remember(repositories, installed) {
        (ext.available().map { SourcePreferences.languageKey(it.lang) } + installed.flatMap { e -> e.sources.map { SourcePreferences.languageKey(it.language) } })
            .distinct()
            .sortedWith(compareBy<String> { it != SourcePreferences.ALL_LANGUAGES }.thenBy { sourceLanguageName(it) })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Extension languages") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(languages, key = { it }) { lang ->
                    Row(
                        Modifier.fillMaxWidth().clickable { prefs.setComicLanguage(lang, lang !in shown) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(sourceLanguageName(lang), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Switch(checked = lang in shown, onCheckedChange = { prefs.setComicLanguage(lang, it) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
