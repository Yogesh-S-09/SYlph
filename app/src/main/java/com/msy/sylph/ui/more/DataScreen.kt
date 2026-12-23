package com.msy.sylph.ui.more

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.backup.TachiBackupCodec
import com.msy.sylph.core.data.TachiPreview
import com.msy.sylph.core.data.TachiRestoreResult
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.model.Shelf
import com.msy.sylph.data.BackupInfo
import com.msy.sylph.data.RestartActivity
import com.msy.sylph.data.StagedRestore
import com.msy.sylph.data.StorageFolder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens a backup file, starting in the storage folder's `backups/` when there is one. */
private class OpenBackup(private val start: () -> Uri?) : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).apply {
            start()?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
}

// Sylph's zips, and the `.tachibk` files of Mihon, TachiyomiSY, Aniyomi and Anikku (gzip).
private val BackupTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "application/gzip", "application/x-gzip")

/** The restore flow (pick a file → confirm → unpack → restart), shared by the first-run screen. */
private class RestoreFlow {
    var inspecting by mutableStateOf<Pair<Uri, BackupInfo>?>(null)
    var staged by mutableStateOf<StagedRestore?>(null)
    var busy by mutableStateOf<String?>(null)
    /** A Mihon / TachiyomiSY / Aniyomi / Anikku backup to merge into Comics. */
    var tachi by mutableStateOf<Pair<Uri, TachiPreview>?>(null)
    var tachiResult by mutableStateOf<TachiRestoreResult?>(null)
}

/** Whether the file starts like a gzip file (a `.tachibk`), not a zip. */
private fun isTachiBackup(context: Context, uri: Uri): Boolean = runCatching {
    context.contentResolver.openInputStream(uri)?.use { i -> val head = ByteArray(2); i.read(head) == 2 && TachiBackupCodec.isGzip(head) } ?: false
}.getOrDefault(false)

@Composable
private fun rememberRestore(app: SylphApplication): Pair<RestoreFlow, () -> Unit> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow = remember { RestoreFlow() }
    val pick = rememberLauncherForActivityResult(OpenBackup { app.storage.subdir(StorageFolder.BACKUPS)?.uri }) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            flow.busy = "Reading the backup…"
            if (withContext(Dispatchers.IO) { isTachiBackup(context, uri) }) {
                val preview = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { app.comicBackups.inspect(it) } ?: error("Cannot open the file")
                }
                flow.busy = null
                preview.onSuccess { flow.tachi = uri to it }
                    .onFailure { Toast.makeText(context, it.message ?: "Not a backup Sylph can read", Toast.LENGTH_LONG).show() }
                return@launch
            }
            app.backups.inspect(uri)
                .onSuccess { flow.inspecting = uri to it }
                .onFailure { Toast.makeText(context, it.message ?: "Not a Sylph backup", Toast.LENGTH_LONG).show() }
            flow.busy = null
        }
    }

    flow.inspecting?.let { (uri, info) ->
        AlertDialog(
            onDismissRequest = { flow.inspecting = null },
            title = { Text("Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Made ${formatDate(info.created)}" + if (info.appVersion.isNotEmpty()) " with Sylph ${info.appVersion}" else "")
                    Text("${info.books.size} book${if (info.books.size == 1) "" else "s"}" + if (info.includesBooks) ", with the book files" else "")
                    Text("Libraries: " + Shelf.entries.filter { it in info.libraries }.joinToString(", ") { it.label })
                    Text(
                        "These libraries' progress, bookmarks and categories, and your settings, will be replaced by the backup's. Other libraries stay as they are. Books added since stay, without their progress. Sylph restarts to finish.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    flow.inspecting = null
                    scope.launch {
                        flow.busy = "Preparing the restore…"
                        app.backups.stageRestore(uri)
                            .onSuccess { flow.staged = it }
                            .onFailure { Toast.makeText(context, it.message ?: "Restore failed", Toast.LENGTH_LONG).show() }
                        flow.busy = null
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { flow.inspecting = null }) { Text("Cancel") } },
        )
    }

    flow.staged?.let { staged ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Ready to restore") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (staged.missing.isEmpty()) {
                        Text("Sylph will restart and open the restored library.")
                    } else {
                        Text("These books' files were not in the backup or the storage folder. Their progress is kept; import the same EPUB again to read them:")
                        Text(
                            staged.missing.take(12).joinToString("\n") { "• $it" } + if (staged.missing.size > 12) "\n…and ${staged.missing.size - 12} more" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!app.backups.commitStagedRestore()) {
                        Toast.makeText(context, "The restore was lost. Choose the backup again.", Toast.LENGTH_LONG).show()
                        flow.staged = null
                        return@TextButton
                    }
                    app.listening.stop()
                    RestartActivity.restart(context)
                }) { Text("Restart now") }
            },
            dismissButton = {
                TextButton(onClick = {
                    app.backups.cancelStagedRestore()
                    flow.staged = null
                }) { Text("Cancel") }
            },
        )
    }

    flow.tachi?.let { (uri, preview) ->
        AlertDialog(
            onDismissRequest = { flow.tachi = null },
            title = {
                Text(
                    when {
                        preview.anime > 0 && preview.series + preview.local > 0 -> "Restore into Comics and Anime?"
                        preview.anime > 0 -> "Restore into Anime?"
                        else -> "Restore into Comics?"
                    },
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        listOfNotNull(
                            "${preview.series} series".takeIf { preview.series > 0 || preview.anime == 0 },
                            preview.anime.takeIf { it > 0 }?.let { "$it anime" },
                            preview.categories.takeIf { it > 0 }?.let { "$it categor${if (it == 1) "y" else "ies"}" },
                            preview.repositories.takeIf { it > 0 }?.let { "$it extension repositor${if (it == 1) "y" else "ies"}" },
                        ).joinToString(", "),
                    )
                    if (preview.local > 0) Text("${preview.local} local series stay behind: their files are in the other app.", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "A Mihon, TachiyomiSY, Aniyomi or Anikku backup: its series, chapters read, history, categories, repositories and extension settings join the Comics library, and its anime (episodes watched, seasons) the Anime library; what is already there stays. Series whose extension isn't installed come too: Library update errors lists them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    flow.tachi = null
                    scope.launch {
                        flow.busy = "Restoring…"
                        val result = runCatching {
                            context.contentResolver.openInputStream(uri)?.use { app.comicBackups.restore(it) } ?: error("Cannot open the file")
                        }
                        flow.busy = null
                        result.onSuccess { r ->
                            flow.tachiResult = r
                            app.libraryUpdater.rememberSourceNames(r.sourceNames)
                            app.appScope.launch { app.library.fetchMissingCovers(r.needCovers) }
                        }.onFailure { Toast.makeText(context, it.message ?: "Not a backup Sylph can read", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { flow.tachi = null }) { Text("Cancel") } },
        )
    }

    flow.tachiResult?.let { r ->
        AlertDialog(
            onDismissRequest = { flow.tachiResult = null },
            title = { Text("Restored") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.added + r.merged > 0 || r.animeAdded + r.animeMerged == 0) Text("${r.added} series added, ${r.merged} merged with the library.")
                    if (r.animeAdded + r.animeMerged > 0) Text("${r.animeAdded} anime added, ${r.animeMerged} merged with the Anime library.")
                    if (r.repositories > 0) Text("${r.repositories} extension repositor${if (r.repositories == 1) "y" else "ies"} added.")
                    if (r.missingSources.isNotEmpty()) {
                        val n = r.missingSources.size
                        Text("$n source${if (n == 1) " isn't" else "s aren't"} installed. More › Library update errors lists their series.")
                    }
                    if (r.skippedLocal > 0) Text("${r.skippedLocal} local series skipped: their files are in the other app.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { flow.tachiResult = null }) { Text("OK") } },
        )
    }

    flow.busy?.let { message -> BusyDialog(message) }

    return flow to { pick.launch(BackupTypes) }
}

/** Storage folder, backups and restore (More → Data and storage). */
@Composable
fun DataScreen(app: SylphApplication) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by app.storageSettings.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var frequencyDialog by remember { mutableStateOf(false) }
    var keepDialog by remember { mutableStateOf(false) }
    var librariesDialog by remember { mutableStateOf(false) }
    var exportLibraries by remember { mutableStateOf(Shelf.entries.toSet()) }
    val (_, startRestore) = rememberRestore(app)
    // Recomposes the folder row after a pick (the folder's access is checked, not just stored).
    val folderPath = remember(state.folder) { app.storage.displayPath() }
    val folderUsable = remember(state.folder) { app.storage.isSet }

    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { app.storage.choose(uri) }
            .onSuccess {
                scope.launch {
                    // A folder chosen again (after a reinstall, or Android's backup was restored):
                    // books the library has lost come back from it first.
                    busy = "Looking for missing books…"
                    val back = app.restoreMissingBooks()
                    busy = "Copying books to the folder…"
                    val n = app.copyBooksToFolder()
                    busy = null
                    val message = listOfNotNull(
                        back.takeIf { it > 0 }?.let { "Brought back $it book${if (it == 1) "" else "s"}" },
                        n.takeIf { it > 0 }?.let { "Copied $it book${if (it == 1) "" else "s"}" },
                    ).joinToString(". ").ifEmpty { "Storage folder set" }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
            .onFailure { Toast.makeText(context, "Sylph can't use that folder", Toast.LENGTH_LONG).show() }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Creating the backup…"
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { app.backups.write(it, state.backupIncludesBooks, exportLibraries) } ?: error("Cannot write there")
            }
            busy = null
            Toast.makeText(context, result.fold({ "Backup saved" }, { it.message ?: "Backup failed" }), Toast.LENGTH_SHORT).show()
        }
    }
    val exportTachi = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Creating the backup…"
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { app.comicBackups.export(it) } ?: error("Cannot write there")
            }
            busy = null
            val message = result.fold(
                { r -> "Saved ${r.series} series" + (if (r.anime > 0) " and ${r.anime} anime" else "") + if (r.skippedLocal > 0) " (${r.skippedLocal} local files left out)" else "" },
                { it.message ?: "Backup failed" },
            )
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Section("Storage folder")
        SettingRow(
            SylphIcons.Folder,
            "Storage folder",
            when {
                folderPath == null -> "Not set. Choose a folder for book copies and backups"
                !folderUsable -> "$folderPath (access lost: choose it again)"
                else -> folderPath
            },
        ) { chooseFolder.launch(state.folder) }
        SettingRow(
            SylphIcons.Library,
            "Copy books to the folder",
            "Every book you import is copied to books/ there, so it survives a reinstall",
            enabled = folderUsable,
        ) {
            scope.launch {
                busy = "Copying books…"
                val n = app.copyBooksToFolder()
                busy = null
                Toast.makeText(context, if (n == 0) "All books are already there" else "Copied $n book${if (n == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
            }
        }

        Section("Backup and restore")
        SettingRow(SylphIcons.Backup, "Back up now", "Saves a backup in the folder's backups/", enabled = folderUsable) {
            scope.launch {
                busy = "Creating the backup…"
                val result = app.backups.backUpToFolder(auto = false)
                busy = null
                Toast.makeText(context, result.fold({ "Saved $it" }, { it.message ?: "Backup failed" }), Toast.LENGTH_SHORT).show()
            }
        }
        SettingRow(SylphIcons.Download, "Export a backup", "Choose the libraries and where to save the file") { librariesDialog = true }
        SettingRow(SylphIcons.Download, "Export comics and anime for Mihon / Aniyomi", "A .tachibk backup: Mihon and TachiyomiSY restore its comics, Aniyomi and Anikku its anime") {
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
            exportTachi.launch("sylph-comics_$stamp.tachibk")
        }
        SettingRow(SylphIcons.Restore, "Restore a backup", "A Sylph backup, or a Mihon, TachiyomiSY, Aniyomi or Anikku one (into Comics and Anime)", onClick = startRestore)
        SwitchRow(
            "Include book files",
            "Manual backups also hold the EPUBs: bigger, but complete without the storage folder",
            state.backupIncludesBooks,
        ) { on -> app.storageSettings.update { it.copy(backupIncludesBooks = on) } }

        Section("Automatic backups")
        SettingRow(SylphIcons.Timer, "Frequency", frequencyLabel(state.autoBackupDays), enabled = folderUsable) { frequencyDialog = true }
        SettingRow(SylphIcons.History, "Keep", "The last ${state.keepBackups} automatic backups", enabled = folderUsable) { keepDialog = true }
        Text(
            when {
                !folderUsable -> "Automatic backups need a storage folder."
                state.lastAutoBackup == 0L -> "No automatic backup yet."
                else -> "Last automatic backup: ${formatDate(state.lastAutoBackup)}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Spacer(Modifier.height(24.dp))
    }

    if (librariesDialog) {
        AlertDialog(
            onDismissRequest = { librariesDialog = false },
            title = { Text("Back up which libraries?") },
            text = {
                Column {
                    for (shelf in Shelf.entries) {
                        val on = shelf in exportLibraries
                        Row(
                            Modifier.fillMaxWidth().clickable { exportLibraries = if (on) exportLibraries - shelf else exportLibraries + shelf }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Text(shelf.label, Modifier.padding(start = 12.dp))
                        }
                    }
                    Text(
                        "Each library has its own database; restoring the file replaces only these. Settings always come along.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = exportLibraries.isNotEmpty(),
                    onClick = {
                        librariesDialog = false
                        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
                        val which = if (exportLibraries.size == Shelf.entries.size) "" else "-" + Shelf.entries.filter { it in exportLibraries }.joinToString("-") { it.name.lowercase() }
                        export.launch("sylph$which-$stamp.zip")
                    },
                ) { Text("Export") }
            },
            dismissButton = { TextButton(onClick = { librariesDialog = false }) { Text("Cancel") } },
        )
    }

    if (frequencyDialog) {
        ChoiceDialog(
            title = "Automatic backups",
            options = listOf(0, 1, 2, 7),
            selected = state.autoBackupDays,
            label = ::frequencyLabel,
            onDismiss = { frequencyDialog = false },
        ) { days -> app.storageSettings.update { it.copy(autoBackupDays = days) } }
    }
    if (keepDialog) {
        ChoiceDialog(
            title = "Keep automatic backups",
            options = listOf(1, 2, 3, 5, 10),
            selected = state.keepBackups,
            label = { "The last $it" },
            onDismiss = { keepDialog = false },
        ) { n -> app.storageSettings.update { it.copy(keepBackups = n) } }
    }
    busy?.let { BusyDialog(it) }
}

/**
 * Shown once, on the first start: like Mihon, Sylph asks for a folder to keep book copies
 * and backups in. It can be skipped and set later in More → Data and storage.
 */
@Composable
fun StorageOnboarding(app: SylphApplication) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    val (_, startRestore) = rememberRestore(app)
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { app.storage.choose(uri) }
            .onSuccess {
                scope.launch {
                    busy = "Looking for missing books…"
                    app.restoreMissingBooks()
                    busy = "Copying books to the folder…"
                    app.copyBooksToFolder()
                    busy = null
                    app.storageSettings.update { it.copy(onboarded = true) }
                }
            }
            .onFailure { Toast.makeText(context, "Sylph can't use that folder", Toast.LENGTH_LONG).show() }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SylphLogo(Modifier.size(96.dp), showBadge = true)
            Text("Welcome to Sylph", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Choose a folder for Sylph, for example Documents/Sylph. Every book you import is copied there, " +
                    "and automatic backups of your library, progress and bookmarks are saved there too, so nothing " +
                    "is lost if you reinstall or change phones.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { choose.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                Icon(SylphIcons.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Choose a folder")
            }
            OutlinedButton(onClick = startRestore, modifier = Modifier.fillMaxWidth()) {
                Icon(SylphIcons.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Restore a backup")
            }
            TextButton(onClick = { app.storageSettings.update { it.copy(onboarded = true) } }) { Text("Skip for now") }
            Text(
                "You can change this later in More → Data and storage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    busy?.let { BusyDialog(it) }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, summary: String, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.45f
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha)) },
        headlineContent = { Text(title, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)) },
        supportingContent = { Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        leadingContent = { Spacer(Modifier.size(24.dp)) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = option == selected, role = Role.RadioButton) {
                                onSelect(option)
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = option == selected, onClick = null)
                        Text(label(option))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun BusyDialog(message: String) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Text(message)
            }
        },
    )
}

private fun frequencyLabel(days: Int): String = when (days) {
    0 -> "Off"
    1 -> "Every day"
    7 -> "Every week"
    else -> "Every $days days"
}

private fun formatDate(millis: Long): String =
    if (millis <= 0) "at an unknown time" else DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() +
        " (" + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(millis)) + ")"
