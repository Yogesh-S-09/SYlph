package com.msy.sylph.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.msy.sylph.core.data.WebKey
import com.msy.sylph.core.database.SylphDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What a backup file contains (its manifest). */
data class BackupInfo(
    val created: Long,
    val appVersion: String,
    val dbVersion: Int,
    val includesBooks: Boolean,
    val books: List<BackupBook>,
)

data class BackupBook(val key: String, val id: String, val title: String, val folderName: String?)

/** A restore that is ready to apply on restart; [missing] are books whose EPUB was not found. */
data class StagedRestore(val info: BackupInfo, val missing: List<String>)

/**
 * Backups are zip files: `manifest.json`, the library database (`db/sylph.db`), the
 * settings (`prefs/<name>.xml`), covers (`files/…`) and, optionally, the EPUB files.
 * A restore is unpacked to `files/restore-pending/` and applied on the next start, before
 * the database is opened; then the app restarts.
 */
class BackupManager(
    private val context: Context,
    private val database: SylphDatabase,
    private val storage: StorageFolder,
    private val settings: StorageSettings,
    private val appVersion: String,
) {
    private val filesDir: File get() = context.filesDir

    /** Writes a backup of everything to [out]. */
    suspend fun write(out: OutputStream, includeBooks: Boolean) = withContext(Dispatchers.IO) {
        val snapshot = File(context.cacheDir, "backup-snapshot.db")
        snapshot.delete()
        val dbVersion = database.openHelper.readableDatabase.version
        snapshotDatabase(snapshot)
        val books = queryBooks()
        ZipOutputStream(out.buffered()).use { zip ->
            val manifest = JSONObject()
                .put("format", FORMAT)
                .put("appVersion", appVersion)
                .put("dbVersion", dbVersion)
                .put("created", System.currentTimeMillis())
                .put("filesDir", filesDir.absolutePath)
                .put("includesBooks", includeBooks)
                .put(
                    "books",
                    JSONArray().apply {
                        books.forEach { (key, title) ->
                            // Online novels have no file: their details come with the backup, their chapters from the source.
                            val online = WebKey.isWeb(key)
                            val id = if (online) "" else File(key).nameWithoutExtension
                            put(
                                JSONObject().put("key", key).put("id", id).put("title", title)
                                    .put("folderName", if (online) null else settings.mirroredName(id)),
                            )
                        }
                    },
                )
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString(1).toByteArray())
            zip.closeEntry()
            zip.putFile("db/$DB_NAME", snapshot)
            PREFS.forEach { name -> zip.putFile("prefs/$name.xml", File(context.dataDir, "shared_prefs/$name.xml")) }
            File(filesDir, "books").listFiles()?.forEach { f ->
                if (f.extension == "png" || (includeBooks && f.extension == "epub")) zip.putFile("files/books/${f.name}", f)
            }
            File(filesDir, "covers").listFiles()?.forEach { f -> zip.putFile("files/covers/${f.name}", f) }
            // Online novels: details, chapter lists (their order is what progress refers to) and
            // covers. Not the downloaded chapters, which can be fetched again.
            File(filesDir, "web").listFiles()?.forEach { dir ->
                for (name in listOf("novel.json", "cover")) zip.putFile("files/web/${dir.name}/$name", File(dir, name))
            }
            // Web novel sources: the repositories and the installed plugins with their settings.
            val sources = File(filesDir, "lnreader")
            sources.walkTopDown().filter { it.isFile && it.extension != "tmp" }.forEach { f ->
                zip.putFile("files/lnreader/" + f.relativeTo(sources).invariantSeparatorsPath, f)
            }
        }
        snapshot.delete()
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
                val current = database.openHelper.readableDatabase.version
                if (info.dbVersion > current) error("This backup is from a newer version of Sylph. Update the app first.")
                if (!File(stage, "db/$DB_NAME").exists()) error("The backup has no library database")

                val missing = mutableListOf<String>()
                for (book in info.books) {
                    if (WebKey.isWeb(book.key) || book.id.isEmpty()) continue
                    val inApp = File(filesDir, "books/${book.id}.epub").exists()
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

    /** A consistent copy of the database (VACUUM INTO, else checkpoint and copy). */
    private fun snapshotDatabase(target: File) {
        val db = database.openHelper.writableDatabase
        val vacuumed = runCatching {
            db.execSQL("VACUUM INTO '${target.absolutePath.replace("'", "''")}'")
            target.exists() && target.length() > 0
        }.getOrDefault(false)
        if (vacuumed) return
        target.delete()
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        context.getDatabasePath(DB_NAME).copyTo(target, overwrite = true)
    }

    private fun queryBooks(): List<Pair<String, String>> =
        database.openHelper.readableDatabase.query("SELECT `key`, title FROM books").use { c ->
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
                BackupBook(b.getString("key"), b.getString("id"), b.optString("title"), b.optString("folderName").ifEmpty { null })
            },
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
                val db = context.getDatabasePath(DB_NAME)
                db.parentFile?.mkdirs()
                listOf("", "-wal", "-shm", "-journal").forEach { File(db.path + it).delete() }
                File(stage, "db/$DB_NAME").copyTo(db, overwrite = true)
                val newFilesDir = context.filesDir.absolutePath
                if (oldFilesDir.isNotEmpty() && oldFilesDir != newFilesDir) remapPaths(db, oldFilesDir, newFilesDir)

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
