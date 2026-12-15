package com.msy.sylph.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Storage and backup preferences ("storage"). */
data class StorageState(
    /** The folder the user picked (a document tree), or null. */
    val folder: Uri? = null,
    /** The first-run screen was seen (folder picked or skipped). */
    val onboarded: Boolean = false,
    /** Automatic backup every this many days; 0 = off. */
    val autoBackupDays: Int = 1,
    /** How many automatic backups to keep. */
    val keepBackups: Int = 5,
    val lastAutoBackup: Long = 0L,
    /** Put the EPUB files into manual backups too (bigger, but complete). */
    val backupIncludesBooks: Boolean = false,
)

class StorageSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("storage", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<StorageState> = _state.asStateFlow()

    fun update(transform: (StorageState) -> StorageState) {
        val next = transform(_state.value)
        _state.value = next
        prefs.edit()
            .putString("folder", next.folder?.toString())
            .putBoolean("onboarded", next.onboarded)
            .putInt("autoBackupDays", next.autoBackupDays)
            .putInt("keepBackups", next.keepBackups)
            .putLong("lastAutoBackup", next.lastAutoBackup)
            .putBoolean("backupIncludesBooks", next.backupIncludesBooks)
            .apply()
    }

    private fun read(): StorageState {
        val d = StorageState()
        return StorageState(
            folder = prefs.getString("folder", null)?.let(Uri::parse),
            onboarded = prefs.getBoolean("onboarded", d.onboarded),
            autoBackupDays = prefs.getInt("autoBackupDays", d.autoBackupDays),
            keepBackups = prefs.getInt("keepBackups", d.keepBackups),
            lastAutoBackup = prefs.getLong("lastAutoBackup", d.lastAutoBackup),
            backupIncludesBooks = prefs.getBoolean("backupIncludesBooks", d.backupIncludesBooks),
        )
    }

    /** Books already copied to the folder: file id (sha1) → file name there. */
    private fun mirrored(): JSONObject = runCatching { JSONObject(prefs.getString("mirrored", null) ?: "{}") }.getOrDefault(JSONObject())

    fun mirroredName(id: String): String? = mirrored().optString(id).ifEmpty { null }

    fun setMirrored(id: String, name: String) {
        prefs.edit().putString("mirrored", mirrored().put(id, name).toString()).apply()
    }

    fun clearMirrored() {
        prefs.edit().remove("mirrored").apply()
    }
}

/**
 * The folder the user chose for Sylph (like Mihon's storage location): `books/` holds a
 * copy of every imported EPUB, `backups/` the automatic backups. The library itself keeps
 * working from app storage; this folder is what survives an uninstall or a new phone.
 */
class StorageFolder(context: Context, private val settings: StorageSettings) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    /** The chosen folder, if Sylph may still write to it. */
    fun root(): DocumentFile? {
        val uri = settings.state.value.folder ?: return null
        val granted = resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        if (!granted) return null
        return DocumentFile.fromTreeUri(appContext, uri)?.takeIf { it.exists() && it.canWrite() }
    }

    val isSet: Boolean get() = root() != null

    /** Keeps access to [uri] across restarts and makes it the storage folder. */
    fun choose(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(uri, flags)
        settings.state.value.folder?.takeIf { it != uri }?.let { old ->
            runCatching { resolver.releasePersistableUriPermission(old, flags) }
            settings.clearMirrored()
        }
        settings.update { it.copy(folder = uri) }
    }

    /** "Internal storage/Documents/Sylph" for the chosen folder. */
    fun displayPath(): String? {
        val uri = settings.state.value.folder ?: return null
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return uri.toString()
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "")
        val where = if (volume == "primary") "Internal storage" else volume
        return if (path.isEmpty()) where else "$where/$path"
    }

    /** A sub-folder of the storage folder, created if needed. */
    fun subdir(name: String): DocumentFile? {
        val root = root() ?: return null
        return root.findFile(name)?.takeIf { it.isDirectory } ?: root.createDirectory(name)
    }

    /**
     * Copies [file] (an imported EPUB, CBZ or PDF, named by its sha1) to `books/<title>.<ext>`, unless it
     * was copied before. Returns false if there is no folder or the copy failed.
     */
    suspend fun copyBook(file: File, title: String): Boolean = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext false
        val id = file.nameWithoutExtension
        val dir = subdir(BOOKS) ?: return@withContext false
        settings.mirroredName(id)?.let { name -> if (dir.findFile(name) != null) return@withContext true }
        val name = uniqueName(dir, safeName(title), file.extension.ifEmpty { "epub" })
        val target = dir.createFile(BINARY, name) ?: return@withContext false
        val ok = runCatching {
            resolver.openOutputStream(target.uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
        }.getOrDefault(false)
        if (ok) settings.setMirrored(id, target.name ?: name) else target.delete()
        ok
    }

    /**
     * Puts the [missing] book files back (each named by the sha1 of its content, as the app
     * keeps them) from the copies in `books/`: the copy recorded for each book first, then every
     * other EPUB there (renamed, or the record was lost). A file is only taken if its content
     * matches. Returns the files put back.
     */
    suspend fun restoreBooks(missing: Collection<File>): List<File> = withContext(Dispatchers.IO) {
        val dir = root()?.findFile(BOOKS)?.takeIf { it.isDirectory } ?: return@withContext emptyList()
        val wanted = missing.associateBy { it.nameWithoutExtension }.toMutableMap()
        val copies = dir.listFiles().filter { f -> f.isFile && BOOK_TYPES.any { f.name?.endsWith(".$it", ignoreCase = true) == true } }
        val byName = copies.associateBy { it.name }
        val recorded = wanted.keys.mapNotNull { id -> settings.mirroredName(id)?.let(byName::get) }
        val restored = mutableListOf<File>()
        for (copy in (recorded + copies).distinctBy { it.uri }) {
            if (wanted.isEmpty()) break
            val id = runCatching { sha1Of(copy.uri) }.getOrNull() ?: continue
            val target = wanted[id] ?: continue
            val ok = runCatching {
                target.parentFile?.mkdirs()
                val part = File(target.parentFile, target.name + ".part")
                resolver.openInputStream(copy.uri)?.use { i -> part.outputStream().use { i.copyTo(it) } } ?: error("cannot read")
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
            }.isSuccess
            if (!ok) continue
            wanted.remove(id)
            restored += target
            copy.name?.let { settings.setMirrored(id, it) }
        }
        restored
    }

    private fun sha1Of(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-1")
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        } ?: error("cannot read $uri")
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The copy of book [id] in `books/`, if there is one. */
    fun findBook(id: String, nameHint: String?): DocumentFile? {
        val dir = root()?.findFile(BOOKS) ?: return null
        val name = settings.mirroredName(id) ?: nameHint ?: return null
        return dir.findFile(name)
    }

    companion object {
        const val BOOKS = "books"
        const val BACKUPS = "backups"

        /** Book files copied to the folder (audio and video stay where they are). */
        val BOOK_TYPES = listOf("epub", "cbz", "pdf")

        /** Keeps names exactly as given (a typed MIME type could make providers add extensions). */
        const val BINARY = "application/octet-stream"

        fun safeName(title: String): String =
            title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(100).ifEmpty { "Book" }

        fun uniqueName(dir: DocumentFile, base: String, ext: String): String {
            var name = "$base.$ext"
            var n = 2
            while (dir.findFile(name) != null) name = "$base ($n).${ext}".also { n++ }
            return name
        }
    }
}
