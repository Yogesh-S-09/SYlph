package com.msy.sylph.reader.epub

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.msy.sylph.core.model.Book
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.SourceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.cover
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import java.security.MessageDigest

/**
 * Imports EPUB files into app storage and opens them with Readium.
 *
 * Phase 0: files live in `filesDir/books/<sha1>.epub` (re-importing the same file is a
 * no-op). Phase 1 adds the Room library on top of this.
 */
class EpubLibrary(context: Context) {
    private val appContext = context.applicationContext
    private val booksDir = File(appContext.filesDir, "books").apply { mkdirs() }

    private val httpClient = DefaultHttpClient()
    private val assetRetriever = AssetRetriever(appContext.contentResolver, httpClient)
    private val opener = PublicationOpener(
        DefaultPublicationParser(appContext, httpClient, assetRetriever, pdfFactory = null),
    )

    /**
     * Copies [uri] (e.g. from the system file picker) into the library and opens it. A file
     * that can't be opened as an EPUB is removed again (unless the same file was already there).
     */
    suspend fun import(uri: Uri): Result<EpubBook> = runCatching {
        val (file, isNew) = copyIntoLibrary(uri)
        open(file).getOrElse { e ->
            if (isNew) withContext(Dispatchers.IO) {
                file.delete()
                File(file.parentFile, file.nameWithoutExtension + ".png").delete()
            }
            throw e
        }
    }

    /** Imported books, most recently imported first. */
    suspend fun importedFiles(): List<File> = withContext(Dispatchers.IO) {
        booksDir.listFiles { f -> f.extension == "epub" }.orEmpty().sortedByDescending { it.lastModified() }
    }

    suspend fun open(file: File): Result<EpubBook> = runCatching {
        val asset = assetRetriever.retrieve(file.toUrl(isDirectory = false))
            .getOrElse { throw EpubException("Cannot read ${file.name}: ${it.message}") }
        val publication = opener.open(asset, allowUserInteraction = false)
            .getOrElse { throw EpubException("Not a readable EPUB: ${it.message}") }
        toBook(file, publication)
    }

    /** The library file for [uri]'s content, and whether it is new (not imported before). */
    private suspend fun copyIntoLibrary(uri: Uri): Pair<File, Boolean> = withContext(Dispatchers.IO) {
        val tmp = File.createTempFile("import", ".epub", appContext.cacheDir)
        val digest = MessageDigest.getInstance("SHA-1")
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw EpubException("Cannot open $uri")
        input.use { src ->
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
        val name = digest.digest().joinToString("") { "%02x".format(it) }
        val target = File(booksDir, "$name.epub")
        val existed = target.exists()
        if (existed) {
            tmp.delete()
        } else if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        target.setLastModified(System.currentTimeMillis())
        target to !existed
    }

    private suspend fun toBook(file: File, publication: Publication): EpubBook {
        val meta = publication.metadata
        val coverFile = File(file.parentFile, file.nameWithoutExtension + ".png")
        if (!coverFile.exists()) {
            runCatching { publication.cover() }.getOrNull()?.let { bitmap ->
                withContext(Dispatchers.IO) {
                    coverFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
                }
            }
        }

        val entryKey = file.absolutePath
        val entry = Entry(
            sourceId = SourceId.Local,
            key = entryKey,
            kind = MediaKind.NOVEL,
            title = meta.title ?: file.nameWithoutExtension,
            authors = meta.authors.map { it.name },
            coverUrl = coverFile.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() },
            description = meta.description,
            genres = meta.subjects.map { it.name },
            language = meta.languages.firstOrNull(),
        )

        val tocTitles = HashMap<String, String>()
        // The headings each file sits under (Part › Volume), outermost first: a heading with
        // entries under it groups them, its own page first.
        val tocSections = HashMap<String, List<String>>()
        fun collect(links: List<Link>, above: List<String>) {
            for (link in links) {
                val key = link.url().removeFragment().toString()
                val title = link.title?.trim()?.takeIf { it.isNotBlank() }
                title?.let { tocTitles.putIfAbsent(key, it) }
                val under = if (link.children.isNotEmpty() && title != null) above + title else above
                tocSections.putIfAbsent(key, under)
                collect(link.children, under)
            }
        }
        collect(publication.tableOfContents, emptyList())
        var sections = emptyList<String>()

        val links = LinkedHashMap<String, Link>()
        val installments = publication.readingOrder.mapIndexed { i, link ->
            val key = link.url().removeFragment().toString()
            links[key] = link
            Installment(
                sourceId = SourceId.Local,
                entryKey = entryKey,
                key = key,
                title = tocTitles[key] ?: link.title ?: "Section ${i + 1}",
                number = (i + 1).toFloat(),
                // Files the contents leave out stay in the group before them.
                sections = tocSections[key]?.also { sections = it } ?: sections,
            )
        }
        return EpubBook(entry, installments, publication, links)
    }
}

/** An opened EPUB. Close it when done to release the underlying file. */
class EpubBook internal constructor(
    override val entry: Entry,
    override val installments: List<Installment>,
    private val publication: Publication,
    private val links: Map<String, Link>,
) : Book {

    override suspend fun content(installment: Installment): Result<InstallmentContent.Text> = runCatching {
        val link = links[installment.key] ?: throw EpubException("Unknown chapter ${installment.key}")
        val resource = publication.get(link) ?: throw EpubException("Missing resource ${installment.key}")
        val bytes = try {
            resource.read().getOrElse { throw EpubException("Cannot read ${installment.key}: ${it.message}") }
        } finally {
            resource.close()
        }
        val blocks = withContext(Dispatchers.Default) { HtmlBlocks.parse(bytes.decodeToString()) }
        InstallmentContent.Text(title = installment.title, blocks = blocks)
    }

    override fun close() = publication.close()
}

class EpubException(message: String) : Exception(message)
