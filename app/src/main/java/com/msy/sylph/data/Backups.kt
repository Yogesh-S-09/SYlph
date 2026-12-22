package com.msy.sylph.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.msy.sylph.core.data.LibraryDatabases
import com.msy.sylph.core.data.WebKey
import com.msy.sylph.core.data.WebLibrary
import com.msy.sylph.core.model.Shelf
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What a backup file contains (its manifest). */
data class BackupInfo(
    val created: Long,
    val appVersion: String,
    val dbVersion: Int,
    val includesBooks: Boolean,
    val books: List<BackupBook>,
    /** The libraries the backup holds (and a restore replaces); all of them before 0.6.2. */
    val libraries: Set<Shelf> = Shelf.entries.toSet(),
)

data class BackupBook(val key: String, val id: String, val title: String, val folderName: String?, val source: String? = null)

/** A restore that is ready to apply on restart; [missing] are books whose EPUB was not found. */
data class StagedRestore(val info: BackupInfo, val missing: List<String>)

/**
 * Backups are zip files: `manifest.json`, the libraries' databases (`db/sylph.db`, `db/sylph-comics.db`, `db/sylph-anime.db`), the
 * settings (`prefs/<name>.xml`), covers (`files/…`) and, optionally, the EPUB files.
 * A restore is unpacked to `files/restore-pending/` and applied on the next start, before
 * the database is opened; then the app restarts.
 */
class BackupManager(
    private val context: Context,
    private val databases: LibraryDatabases,
    private val storage: StorageFolder,
    private val settings: StorageSettings,
    private val appVersion: String,
    /** The name of an online book's source, if it is installed. */
    private val sourceName: (bookKey: String) -> String? = { null },
) {
    private val filesDir: File get() = context.filesDir

    /**
     * Writes a backup to [out]: the chosen [libraries]' databases (each library has its own),
     * their files, and the settings.
     */
    suspend fun write(out: OutputStream, includeBooks: Boolean, libraries: Set<Shelf> = Shelf.entries.toSet()) = withContext(Dispatchers.IO) {
        val snapshots = libraries.associateWith { File(context.cacheDir, "backup-${it.name.lowercase()}.db").apply { delete() } }
        val dbVersion = databases.of(Shelf.NOVELS).openHelper.readableDatabase.version
        snapshots.forEach { (shelf, file) -> snapshotDatabase(shelf, file) }
        val books = libraries.flatMap { queryBooks(it) }
        ZipOutputStream(out.buffered()).use { zip ->
            val manifest = JSONObject()
                .put("format", FORMAT)
                .put("appVersion", appVersion)
                .put("dbVersion", dbVersion)
                .put("created", System.currentTimeMillis())
                .put("filesDir", filesDir.absolutePath)
                .put("includesBooks", includeBooks)
                .put("libraries", JSONArray(libraries.map { it.name }))
                .put(
                    "books",
                    JSONArray().apply {
                        books.forEach { (key, title) ->
                            // Online novels have no file: their details come with the backup, their chapters from the source.
                            val online = WebKey.isWeb(key)
                            val id = if (online) "" else File(key).nameWithoutExtension
                            put(
                                JSONObject().put("key", key).put("id", id).put("title", title)
                                    .put("folderName", if (online) null else settings.mirroredName(id))
                                    // The source's name, so a restore can say which extensions to install.
                                    .put("source", if (online) sourceName(key) else null),
                            )
                        }
                    },
                )
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString(1).toByteArray())
            zip.closeEntry()
            snapshots.forEach { (shelf, file) -> zip.putFile("db/" + LibraryDatabases.fileName(shelf), file) }
            PREFS.forEach { name -> zip.putFile("prefs/$name.xml", File(context.dataDir, "shared_prefs/$name.xml")) }
            // Mihon extensions' own settings travel with comics.
            if (Shelf.COMICS in libraries) {
                File(context.dataDir, "shared_prefs").listFiles { f -> f.name.startsWith("source_") }?.forEach { f ->
                    zip.putFile("prefs/${f.name}", f)
                }
                zip.putFile("files/tachiyomi/repositories.json", File(filesDir, "tachiyomi/repositories.json"))
            }
            val bookTypes = buildSet {
                if (Shelf.NOVELS in libraries) addAll(listOf("epub", "pdf"))
                if (Shelf.COMICS in libraries) add("cbz")
            }
            File(filesDir, "books").listFiles()?.forEach { f ->
                if (f.extension == "png" || (includeBooks && f.extension in bookTypes)) zip.putFile("files/books/${f.name}", f)
            }
            File(filesDir, "covers").listFiles()?.forEach { f -> zip.putFile("files/covers/${f.name}", f) }
            // Online novels: details, chapter lists (their order is what progress refers to) and
            // covers. Not the downloaded chapters, which can be fetched again.
            val webFolders = books.map { it.first }.filter(WebKey::isWeb).map(WebLibrary::folderName).toSet()
            File(filesDir, "web").listFiles()?.filter { it.name in webFolders }?.forEach { dir ->
                for (name in listOf("novel.json", "cover")) zip.putFile("files/web/${dir.name}/$name", File(dir, name))
            }
            // Web novel sources: the repositories and the installed plugins with their settings.
            if (Shelf.NOVELS in libraries) {
                val sources = File(filesDir, "lnreader")
                sources.walkTopDown().filter { it.isFile && it.extension != "tmp" }.forEach { f ->
                    zip.putFile("files/lnreader/" + f.relativeTo(sources).invariantSeparatorsPath, f)
                }
            }
        }
        snapshots.values.forEach { it.delete() }
    }

    /** Backs up into the storage folder's `backups/`; automatic ones are pruned to [StorageState.keepBackups]. */
    suspend fun backUpToFolder(auto: Boolean): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = storage.subdir(StorageFolder.BACKUPS) ?: error("Choose a storage folder first")
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
            val name = StorageFolder.uniqueName(dir, (if (auto) AUTO_PREFIX else "sylph-") + stamp, "zip")
            val file = dir.createFile(StorageFolder.BINARY, name) ?: error("Could not create $name")
            try {
                context.contentResolver.openOutputStream(file.uri)?.use { write(it, includeBooks = !auto && settings.state.value.backupIncludesBooks) }
                    ?: error("Could not write $name")
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
            if (auto) {
                settings.update { it.copy(lastAutoBackup = System.currentTimeMillis()) }
                val keep = settings.state.value.keepBackups.coerceAtLeast(1)
                dir.listFiles().filter { it.name.orEmpty().startsWith(AUTO_PREFIX) }
                    .sortedByDescending { it.name }
                    .drop(keep)
                    .forEach { it.delete() }
            }
            file.name ?: name
        }
    }

    /** Runs an automatic backup if one is due (and a storage folder is set). */
    suspend fun autoBackupIfDue() {
        val s = settings.state.value
        if (s.autoBackupDays <= 0 || !storage.isSet) return
        if (System.currentTimeMillis() - s.lastAutoBackup < s.autoBackupDays * DAY_MS) return
        backUpToFolder(auto = true).onFailure { Log.w(TAG, "Automatic backup failed", it) }
    }

    /** Reads the manifest of the backup at [uri]. */
    suspend fun inspect(uri: Uri): Result<BackupInfo> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input.buffered()).use { zip ->
                    generateSequence { zip.nextEntry }.firstOrNull { it.name == MANIFEST } ?: error("This is not a Sylph backup")
                    parseManifest(zip.readBytes().decodeToString()).first
                }
            } ?: error("Cannot open the file")
        }
    }

    /**
     * Unpacks the backup at [uri] for the next start. EPUBs that are neither in the app nor
     * in the backup are looked for in the storage folder's `books/`.
     */
    suspend fun stageRestore(uri: Uri): Result<StagedRestore> = withContext(Dispatchers.IO) {
        runCatching {
            val stage = File(filesDir, STAGE).apply { deleteRecursively(); mkdirs() }
            try {
                context.contentResolver.openInputStream(uri)?.use { unzip(it, stage) } ?: error("Cannot open the file")
                val manifestFile = File(stage, MANIFEST).takeIf { it.exists() } ?: error("This is not a Sylph backup")
                val (info, oldFilesDir) = parseManifest(manifestFile.readText())
                val current = databases.of(Shelf.NOVELS).openHelper.readableDatabase.version
                if (info.dbVersion > current) error("This backup is from a newer version of Sylph. Update the app first.")
                if (File(stage, "db").listFiles().isNullOrEmpty()) error("The backup has no library database")

                val missing = mutableListOf<String>()
                for (book in info.books) {
                    if (WebKey.isWeb(book.key) || book.id.isEmpty()) continue
                    // Local media (audiobooks, PDFs, comics, videos) are keyed by their own file.
                    val inApp = File(filesDir, "books/${book.id}.epub").exists() || File(book.key).exists()
                    val staged = File(stage, "files/books/${book.id}.epub")
                    if (inApp || staged.exists()) continue
                    val copy = storage.findBook(book.id, book.folderName)
                    val ok = copy != null && runCatching {
                        staged.parentFile?.mkdirs()
                        context.contentResolver.openInputStream(copy.uri)?.use { i -> staged.outputStream().use { i.copyTo(it) } } != null
                    }.getOrDefault(false)
                    if (!ok) missing += book.title
                }
                // Applied at the next start only once the user confirms (see commitStagedRestore).
                File(stage, STAGED).writeText(oldFilesDir)
                StagedRestore(info, missing)
            } catch (e: Throwable) {
                stage.deleteRecursively()
                throw e
            }
        }
    }

    fun cancelStagedRestore() {
        File(filesDir, STAGE).deleteRecursively()
    }

    /**
     * The user confirmed the staged restore ("Restart now"): it is applied at the next start.
     * A staging nobody confirmed (the dialog was lost) is thrown away at the next start instead.
     */
    fun commitStagedRestore(): Boolean {
        val stage = File(filesDir, STAGE)
        val staged = File(stage, STAGED)
        return staged.exists() && staged.renameTo(File(stage, READY))
    }

    /** A consistent copy of a library's database (VACUUM INTO, else checkpoint and copy). */
    private fun snapshotDatabase(shelf: Shelf, target: File) {
        val db = databases.of(shelf).openHelper.writableDatabase
        val vacuumed = runCatching {
            db.execSQL("VACUUM INTO '${target.absolutePath.replace("'", "''")}'")
            target.exists() && target.length() > 0
        }.getOrDefault(false)
        if (vacuumed) return
        target.delete()
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        context.getDatabasePath(LibraryDatabases.fileName(shelf)).copyTo(target, overwrite = true)
    }

    private fun queryBooks(shelf: Shelf): List<Pair<String, String>> =
        databases.of(shelf).openHelper.readableDatabase.query("SELECT `key`, title FROM books").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
        }

    private fun parseManifest(json: String): Pair<BackupInfo, String> {
        val o = JSONObject(json)
        if (o.optInt("format") != FORMAT) error("Unsupported backup format")
        val books = o.optJSONArray("books") ?: JSONArray()
        val info = BackupInfo(
            created = o.optLong("created"),
            appVersion = o.optString("appVersion"),
            dbVersion = o.optInt("dbVersion"),
            includesBooks = o.optBoolean("includesBooks"),
            books = (0 until books.length()).map { i ->
                val b = books.getJSONObject(i)
                BackupBook(
                    b.getString("key"), b.getString("id"), b.optString("title"), b.optString("folderName").ifEmpty { null },
                    b.optString("source").ifEmpty { null },
                )
            },
            libraries = o.optJSONArray("libraries")?.let { a ->
                (0 until a.length()).mapNotNull { i -> Shelf.entries.firstOrNull { it.name == a.optString(i) } }.toSet()
            }?.takeIf { it.isNotEmpty() } ?: Shelf.entries.toSet(),
        )
        return info to o.optString("filesDir")
    }

    private fun unzip(input: InputStream, into: File) {
        val root = into.canonicalPath + File.separator
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(into, entry.name)
                if (!out.canonicalPath.startsWith(root)) error("Invalid backup file") // zip slip
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }

    private fun ZipOutputStream.putFile(name: String, file: File) {
        if (!file.isFile) return
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    companion object {
        private const val TAG = "SylphBackup"
        private const val FORMAT = 1
        private const val MANIFEST = "manifest.json"
        private const val DB_NAME = "sylph.db"
        private const val STAGE = "restore-pending"
        private const val READY = "READY"
        private const val STAGED = "STAGED"
        private const val AUTO_PREFIX = "sylph-auto-"
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** Settings that travel with a backup (not the storage folder or playback state). */
        // Not "browse_secrets": catalogue passwords stay on the device.
        private val PREFS = listOf("appearance", "library", "reader", "speech", "browse")

        /**
         * Applies a staged restore. Call first thing on start, before the database or any
         * settings are opened.
         */
        fun applyPendingRestore(context: Context) {
            val stage = File(context.filesDir, STAGE)
            val ready = File(stage, READY)
            if (!ready.exists()) {
                if (stage.exists()) stage.deleteRecursively() // an unfinished staging
                return
            }
            runCatching {
                val oldFilesDir = ready.readText().trim()
                val newFilesDir = context.filesDir.absolutePath
                // Each library's database in the backup replaces that library. A backup from
                // before 0.6.2 has one database with every library: it replaces all three (the
                // novels file), and comics and anime move to their own at the next start.
                // Backups from 0.6.2 on list their libraries in the manifest.
                val single = runCatching { !JSONObject(File(stage, MANIFEST).readText()).has("libraries") }.getOrDefault(false)
                for (shelf in Shelf.entries) {
                    val name = LibraryDatabases.fileName(shelf)
                    val target = context.getDatabasePath(name)
                    val incoming = File(stage, "db/$name")
                    if (!incoming.exists() && !single) continue
                    target.parentFile?.mkdirs()
                    listOf("", "-wal", "-shm", "-journal").forEach { File(target.path + it).delete() }
                    if (incoming.exists()) {
                        incoming.copyTo(target, overwrite = true)
                        if (oldFilesDir.isNotEmpty() && oldFilesDir != newFilesDir) remapPaths(target, oldFilesDir, newFilesDir)
                    }
                }

                File(stage, "prefs").listFiles()?.forEach { f ->
                    f.copyTo(File(context.dataDir, "shared_prefs/${f.name}"), overwrite = true)
                }
                val files = File(stage, "files")
                files.walkTopDown().filter { it.isFile }.forEach { f ->
                    f.copyTo(File(context.filesDir, f.relativeTo(files).path), overwrite = true)
                }
            }.onFailure { Log.e(TAG, "Restore failed", it) }
            stage.deleteRecursively()
        }

        /** Book keys and cover paths are absolute; rewrite them for this install's folder. */
        private fun remapPaths(dbFile: File, old: String, new: String) {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                val tables = db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata', 'room_master_table')",
                    null,
                ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
                db.beginTransaction()
                try {
                    for (t in tables) {
                        val columns = db.rawQuery("PRAGMA table_info(`$t`)", null).use { c ->
                            buildList { while (c.moveToNext()) if (c.getString(2).equals("TEXT", true)) add(c.getString(1)) }
                        }
                        for (col in columns) {
                            db.execSQL(
                                "UPDATE `$t` SET `$col` = ? || substr(`$col`, ?) WHERE substr(`$col`, 1, ?) = ?",
                                arrayOf<Any>(new, old.length + 1, old.length, old),
                            )
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }
}

/**
 * Restarts the app (after a restore): runs in its own small process, ends the main one
 * and opens the app again.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        if (pid > 0 && pid != Process.myPid()) Process.killProcess(pid)
        packageManager.getLaunchIntentForPackage(packageName)?.component?.let { component ->
            startActivity(Intent.makeRestartActivityTask(component))
        }
        finish()
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val EXTRA_PID = "pid"

        fun restart(context: Context) {
            context.startActivity(
                Intent(context, RestartActivity::class.java)
                    .putExtra(EXTRA_PID, Process.myPid())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
