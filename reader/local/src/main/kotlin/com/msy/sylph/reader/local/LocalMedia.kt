package com.msy.sylph.reader.local

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.github.junrar.Archive
import com.msy.sylph.core.model.Book
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Page
import com.msy.sylph.core.model.PageBook
import com.msy.sylph.core.model.SourceId
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.StreamBook
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The file types [LocalMedia] reads (EPUB has its own reader). */
enum class LocalFormat(val kind: MediaKind, val extensions: Set<String>) {
    COMIC(MediaKind.MANGA, setOf("cbz", "zip")),
    COMIC_RAR(MediaKind.MANGA, setOf("cbr", "rar")),
    PDF(MediaKind.NOVEL, setOf("pdf")),
    AUDIO(MediaKind.AUDIOBOOK, setOf("m4b", "m4a", "mp3", "aac", "ogg", "oga", "opus", "flac", "wav")),
    VIDEO(MediaKind.VIDEO, setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "3gp")),
    ;

    companion object {
        /** By the file's name, else its MIME type. */
        fun of(name: String?, mime: String?): LocalFormat? {
            val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
            entries.firstOrNull { ext in it.extensions }?.let { return it }
            val m = mime?.lowercase() ?: return null
            return when {
                m == "application/pdf" -> PDF
                m in setOf("application/vnd.comicbook+zip", "application/x-cbz", "application/zip") -> COMIC
                m in setOf("application/vnd.comicbook-rar", "application/x-cbr", "application/x-rar-compressed", "application/vnd.rar") -> COMIC_RAR
                m.startsWith("audio/") -> AUDIO
                m.startsWith("video/") -> VIDEO
                else -> null
            }
        }
    }
}

/**
 * Comics (CBZ, CBR), PDFs, audiobooks and videos from the phone. Comics and PDFs are copied
 * into Sylph (`files/books/<sha1>.cbz|pdf`, a CBR is repacked as a CBZ); audio and video
 * files can be large, so they stay where they are and are read through a lasting permission
 * (key `media:audio:<uri>` / `media:video:<uri>`), or copied to `files/media` when the app
 * that shared them gives none.
 */
class LocalMedia(context: Context) {
    private val app = context.applicationContext
    private val resolver: ContentResolver = app.contentResolver
    private val booksDir = File(app.filesDir, "books").apply { mkdirs() }
    private val mediaDir = File(app.filesDir, "media").apply { mkdirs() }

    /** Whether [name] / [mime] is a type read here. */
    fun handles(name: String?, mime: String?) = LocalFormat.of(name, mime) != null

    /** Whether the file at [uri] is a type read here (not an EPUB). */
    fun accepts(uri: Uri): Boolean = handles(displayName(uri), runCatching { resolver.getType(uri) }.getOrNull())

    /** The kind a library key opened here has, or null if it isn't one of these. */
    fun kindOf(key: String): MediaKind? = formatOfKey(key)?.kind

    /** Imported comics and PDFs in Sylph's storage (audio and video are linked). */
    suspend fun importedFiles(): List<File> = withContext(Dispatchers.IO) {
        booksDir.listFiles { f -> f.extension in setOf("cbz", "pdf") }.orEmpty().sortedByDescending { it.lastModified() } +
            mediaDir.listFiles().orEmpty().filter { LocalFormat.of(it.name, null) != null }
    }

    /** Copies or links [uri] and opens it. */
    suspend fun import(uri: Uri): Result<Book> = runCatching {
        val name = displayName(uri)
        val format = LocalFormat.of(name, resolver.getType(uri)) ?: throw IOException("${name ?: "This file"} isn't a supported type")
        val key = withContext(Dispatchers.IO) {
            when (format) {
                LocalFormat.COMIC, LocalFormat.PDF -> copy(uri, booksDir, if (format == LocalFormat.PDF) "pdf" else "cbz").path
                LocalFormat.COMIC_RAR -> repack(uri).path
                LocalFormat.AUDIO, LocalFormat.VIDEO -> link(uri, format, name)
            }
        }
        rememberName(key, name)
        open(key).getOrThrow()
    }

    suspend fun open(key: String): Result<Book> = runCatching {
        withContext(Dispatchers.IO) {
            val format = formatOfKey(key) ?: throw IOException("Not a comic, PDF, audiobook or video: $key")
            val title = titleOf(key)
            when (format) {
                LocalFormat.COMIC, LocalFormat.COMIC_RAR -> comic(File(key), title)
                LocalFormat.PDF -> pdf(File(key), title)
                LocalFormat.AUDIO -> audio(key, title)
                LocalFormat.VIDEO -> video(key, title)
            }
        }
    }

    /** Forgets a removed book's files: the copy, its cover, a lasting permission. */
    suspend fun delete(key: String) = withContext(Dispatchers.IO) {
        coverFile(key).delete()
        val uri = linkedUri(key)
        if (uri != null) {
            runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        } else {
            File(key).delete()
        }
        names.edit().remove(key).apply()
        renderers.remove(key)?.close()
    }

    // ------------------------------------------------------------------ pages

    /**
     * The image of a page from [InstallmentContent.Pages]: `archive:<file>!<entry>` or
     * `pdf:<file>#<page>`, at most [maxWidth] pixels wide. Null for other addresses.
     */
    suspend fun pageBitmap(url: String, maxWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
        when {
            url.startsWith(ARCHIVE) -> {
                val file = url.removePrefix(ARCHIVE).substringBefore('!')
                val entry = url.substringAfter('!')
                ZipFile(file).use { zip ->
                    val e = zip.getEntry(entry) ?: return@use null
                    val bytes = zip.getInputStream(e).use { it.readBytes() }
                    decode(bytes, maxWidth)
                }
            }
            url.startsWith(PDF) -> {
                val file = url.removePrefix(PDF).substringBeforeLast('#')
                val page = url.substringAfterLast('#').toIntOrNull() ?: return@withContext null
                renderer(file).render(page, maxWidth)
            }
            else -> null
        }
    }

    private fun decode(bytes: ByteArray, maxWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private val renderers = ConcurrentHashMap<String, PdfPages>()

    private fun renderer(file: String): PdfPages = renderers.getOrPut(file) { PdfPages(File(file)) }

    /** PdfRenderer allows one page open at a time. */
    private class PdfPages(file: File) : AutoCloseable {
        private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        private val renderer = PdfRenderer(fd)
        private val lock = Mutex()
        val count: Int get() = renderer.pageCount

        suspend fun render(index: Int, width: Int): Bitmap? = lock.withLock {
            if (index !in 0 until renderer.pageCount) return@withLock null
            renderer.openPage(index).use { page ->
                val w = width.coerceIn(200, 2400)
                val h = (w.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(1, 8000)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }

        override fun close() {
            runCatching { renderer.close() }
            runCatching { fd.close() }
        }
    }

    // ------------------------------------------------------------------ books

    private abstract class LocalBook(override val entry: Entry, override val installments: List<Installment>) : Book {
        override fun close() = Unit
    }

    private fun entry(key: String, kind: MediaKind, title: String, authors: List<String> = emptyList()) = Entry(
        sourceId = SourceId.Local,
        key = key,
        kind = kind,
        title = title,
        authors = authors,
        coverUrl = coverFile(key).takeIf { it.exists() }?.let { Uri.fromFile(it).toString() },
    )

    private fun installment(key: String, i: Int, title: String) =
        Installment(SourceId.Local, key, i.toString(), title, number = (i + 1).toFloat())

    private fun comic(file: File, title: String): Book {
        if (!file.exists()) throw IOException("${file.name} is missing")
        val chapters = ComicArchive.chapters(file, title)
        if (chapters.all { it.images.isEmpty() }) throw IOException("No pictures in $title")
        val key = file.path
        if (!coverFile(key).exists()) {
            ZipFile(file).use { zip ->
                chapters.firstNotNullOfOrNull { it.images.firstOrNull() }?.let { first ->
                    zip.getInputStream(zip.getEntry(first)).use { saveCover(key, decode(it.readBytes(), COVER_WIDTH)) }
                }
            }
        }
        return object : LocalBook(entry(key, MediaKind.MANGA, title), chapters.mapIndexed { i, c -> installment(key, i, c.title) }), PageBook {
            override suspend fun pages(installment: Installment) = runCatching {
                val chapter = chapters[installment.key.toInt()]
                InstallmentContent.Pages(chapter.images.mapIndexed { i, name -> Page(i, "$ARCHIVE${file.path}!$name") })
            }
        }
    }

    private suspend fun pdf(file: File, title: String): Book {
        if (!file.exists()) throw IOException("${file.name} is missing")
        val key = file.path
        val pages = renderer(key)
        val count = pages.count
        if (count == 0) throw IOException("$title has no pages")
        if (!coverFile(key).exists()) saveCover(key, pages.render(0, COVER_WIDTH))
        // PdfRenderer can't read a PDF's outline: long ones are split into parts of pages.
        val size = if (count <= PDF_PART * 2) count else PDF_PART
        val parts = (0 until count step size).map { it until minOf(count, it + size) }
        val installments = parts.mapIndexed { i, r ->
            installment(key, i, if (parts.size == 1) title else "Pages ${r.first + 1}–${r.last + 1}")
        }
        return object : LocalBook(entry(key, MediaKind.NOVEL, title), installments), PageBook {
            override suspend fun pages(installment: Installment) = runCatching {
                InstallmentContent.Pages(parts[installment.key.toInt()].mapIndexed { i, p -> Page(i, "$PDF${file.path}#$p") })
            }
        }
    }

    private fun audio(key: String, fallbackTitle: String): Book {
        val uri = mediaUri(key)
        val meta = metadata(uri)
        val chapters = chaptersOf(uri).ifEmpty { listOf(AudioChapter(meta.title ?: fallbackTitle, 0)) }
        if (!coverFile(key).exists()) meta.picture?.let { saveCover(key, decode(it, COVER_WIDTH)) }
        val ends = chapters.drop(1).map { it.startMs } + (meta.durationMs ?: Long.MAX_VALUE)
        val installments = chapters.mapIndexed { i, c -> installment(key, i, c.title.ifBlank { "Chapter ${i + 1}" }) }
        val title = meta.album ?: meta.title ?: fallbackTitle
        return object : LocalBook(entry(key, MediaKind.AUDIOBOOK, title, meta.authors), installments), StreamBook {
            override suspend fun streams(installment: Installment) = runCatching {
                val i = installment.key.toInt()
                InstallmentContent.Streams(
                    listOf(
                        Stream(
                            url = uri.toString(),
                            label = installment.title,
                            mimeType = "audio/*",
                            startMs = chapters[i].startMs,
                            endMs = ends[i].takeIf { it != Long.MAX_VALUE && i < chapters.lastIndex },
                        ),
                    ),
                )
            }
        }
    }

    private fun video(key: String, fallbackTitle: String): Book {
        val uri = mediaUri(key)
        if (!coverFile(key).exists()) {
            runCatching {
                retriever { r ->
                    r.setDataSource(app, uri)
                    val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    saveCover(key, r.getFrameAtTime(duration * 1000 / 10, MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
                }
            }
        }
        val installments = listOf(installment(key, 0, fallbackTitle))
        return object : LocalBook(entry(key, MediaKind.VIDEO, fallbackTitle), installments), StreamBook {
            override suspend fun streams(installment: Installment) = runCatching {
                InstallmentContent.Streams(listOf(Stream(uri.toString(), fallbackTitle, mimeType = "video/*")))
            }
        }
    }

    /** MediaMetadataRetriever can't be closed with `use` before Android 10. */
    private inline fun <T> retriever(block: (MediaMetadataRetriever) -> T): T {
        val r = MediaMetadataRetriever()
        try {
            return block(r)
        } finally {
            runCatching { r.release() }
        }
    }

    private class AudioMeta(val title: String?, val album: String?, val authors: List<String>, val durationMs: Long?, val picture: ByteArray?)

    private fun metadata(uri: Uri): AudioMeta = runCatching {
        retriever { r ->
            r.setDataSource(app, uri)
            fun get(k: Int) = r.extractMetadata(k)?.trim()?.takeIf { it.isNotEmpty() }
            val author = get(MediaMetadataRetriever.METADATA_KEY_AUTHOR) ?: get(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: get(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            AudioMeta(
                title = get(MediaMetadataRetriever.METADATA_KEY_TITLE),
                album = get(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                authors = author?.split(',', ';', '/')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                durationMs = get(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                picture = r.embeddedPicture,
            )
        }
    }.getOrDefault(AudioMeta(null, null, emptyList(), null, null))

    private fun chaptersOf(uri: Uri): List<AudioChapter> = runCatching {
        resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                Mp4Chapters.read(
                    object : ByteSource {
                        override val length = channel.size()

                        override fun read(offset: Long, size: Int): ByteArray {
                            val n = minOf(size.toLong(), (length - offset).coerceAtLeast(0)).toInt()
                            val buf = java.nio.ByteBuffer.allocate(n)
                            while (buf.hasRemaining()) if (channel.read(buf, offset + buf.position()) < 0) break
                            return buf.array().copyOf(buf.position())
                        }
                    },
                )
            }
        }
    }.getOrNull().orEmpty()

    // ------------------------------------------------------------------ files

    private fun formatOfKey(key: String): LocalFormat? = when {
        key.startsWith(MEDIA_AUDIO) -> LocalFormat.AUDIO
        key.startsWith(MEDIA_VIDEO) -> LocalFormat.VIDEO
        key.startsWith("/") -> LocalFormat.of(key, null)?.takeIf { it != LocalFormat.COMIC_RAR || key.endsWith(".cbz") }
        else -> null
    }

    /** A linked file's address, or null for a file in Sylph's storage. */
    private fun linkedUri(key: String): Uri? =
        if (key.startsWith(MEDIA_AUDIO) || key.startsWith(MEDIA_VIDEO)) Uri.parse(key.substringAfter(':').substringAfter(':')).takeIf { it.scheme == "content" } else null

    private fun mediaUri(key: String): Uri {
        val rest = key.substringAfter(':').substringAfter(':')
        return if (rest.startsWith("/")) Uri.fromFile(File(rest)) else Uri.parse(rest)
    }

    private fun link(uri: Uri, format: LocalFormat, name: String?): String {
        val prefix = if (format == LocalFormat.AUDIO) MEDIA_AUDIO else MEDIA_VIDEO
        val kept = runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        if (kept) return prefix + uri
        // Shared without a lasting permission: keep a copy.
        val ext = name?.substringAfterLast('.', "")?.lowercase()?.takeIf { it in format.extensions } ?: format.extensions.first()
        return prefix + copy(uri, mediaDir, ext).path
    }

    private fun copy(uri: Uri, dir: File, ext: String): File {
        val tmp = File.createTempFile("import", ".$ext", app.cacheDir)
        val digest = MessageDigest.getInstance("SHA-1")
        (resolver.openInputStream(uri) ?: throw IOException("Can't open $uri")).use { src ->
            tmp.outputStream().use { dst ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    dst.write(buf, 0, n)
                }
            }
        }
        val target = File(dir, digest.digest().joinToString("") { "%02x".format(it) } + ".$ext")
        if (target.exists()) {
            tmp.delete()
        } else if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        target.setLastModified(System.currentTimeMillis())
        return target
    }

    /** A CBR becomes a CBZ (RAR can't be read page by page). RAR5 archives aren't supported. */
    private fun repack(uri: Uri): File {
        val rar = copy(uri, app.cacheDir, "cbr")
        try {
            val target = File(booksDir, rar.nameWithoutExtension + ".cbz")
            if (target.exists()) return target
            val tmp = File(app.cacheDir, target.name + ".tmp")
            Archive(rar).use { archive ->
                ZipOutputStream(tmp.outputStream()).use { zip ->
                    for (header in archive.fileHeaders) {
                        if (header.isDirectory) continue
                        val name = header.fileName.replace('\\', '/')
                        if (!ComicArchive.isImage(name)) continue
                        zip.putNextEntry(ZipEntry(name))
                        archive.extractFile(header, zip)
                        zip.closeEntry()
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return target
        } catch (e: Exception) {
            throw IOException("Can't read this CBR (RAR5 archives aren't supported): ${e.message}", e)
        } finally {
            rar.delete()
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    // Files are named by their checksum; the name they came with is kept for the title.
    private val names = app.getSharedPreferences("local_media", Context.MODE_PRIVATE)

    private fun rememberName(key: String, name: String?) {
        if (name != null && names.getString(key, null) == null) names.edit().putString(key, name).apply()
    }

    private fun titleOf(key: String): String {
        val name = names.getString(key, null) ?: key.substringAfterLast('/')
        return name.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { name }
    }

    /** Covers sit next to the books, as EPUBs' do (`<name>.png`). */
    fun coverFile(key: String): File {
        val id = if (key.startsWith("/")) File(key).nameWithoutExtension else sha1(key)
        return File(booksDir, "$id.png")
    }

    private fun saveCover(key: String, bitmap: Bitmap?) {
        bitmap ?: return
        runCatching {
            val scaled = if (bitmap.width > COVER_WIDTH) {
                Bitmap.createScaledBitmap(bitmap, COVER_WIDTH, (bitmap.height.toLong() * COVER_WIDTH / bitmap.width).toInt().coerceAtLeast(1), true)
            } else {
                bitmap
            }
            coverFile(key).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val ARCHIVE = "archive:"
        const val PDF = "pdf:"
        const val MEDIA_AUDIO = "media:audio:"
        const val MEDIA_VIDEO = "media:video:"
        private const val COVER_WIDTH = 480
        private const val PDF_PART = 20

        /** Whether a library key is a linked audio or video file. */
        fun isMedia(key: String) = key.startsWith("media:")
    }
}
