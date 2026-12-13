package com.msy.sylph.feature.browse

import android.content.Context
import android.net.Uri
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.source.opds.OpdsAcquisition
import com.msy.sylph.source.opds.OpdsAuthException
import com.msy.sylph.source.opds.OpdsClient
import com.msy.sylph.source.opds.OpdsEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.security.MessageDigest

/** A book being downloaded from a catalogue into the library. */
sealed interface DownloadState {
    /** [fraction] is null while the size is unknown. */
    data class Running(val fraction: Float?) : DownloadState
    data class Failed(val message: String) : DownloadState
    data class Done(val bookKey: String) : DownloadState
}

/**
 * Browse: the catalogues, reading them, and downloading their books into the library.
 * Downloads run in the app's scope, so they finish when the screen is left.
 */
class Browse(
    context: Context,
    val catalogues: CatalogueStore,
    private val library: LibraryRepository,
    http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val downloadDir = File(context.cacheDir, "downloads")

    val client = OpdsClient(http)

    private val _downloads = MutableStateFlow<Map<String, DownloadState>>(emptyMap())

    /** By download address. */
    val downloads: StateFlow<Map<String, DownloadState>> = _downloads.asStateFlow()

    /** Keys of the books in the library, to tell whether a downloaded book is still there. */
    val libraryKeys: Flow<Set<String>> = library.library.map { books -> books.mapTo(HashSet()) { it.key } }

    /** The library book this entry was downloaded as, if any (it may have been removed since). */
    fun downloadedBook(entry: OpdsEntry): String? = catalogues.bookFor(listOf(entry.id) + entry.epubs.map { it.url })

    /** The library book downloaded from this address, if any (it may have been removed since). */
    fun downloadedBook(url: String): String? = catalogues.bookFor(listOf(url))

    /** Downloads [acquisition] of [entry] and adds it to the library. */
    fun download(entry: OpdsEntry, acquisition: OpdsAcquisition) {
        val url = acquisition.url
        if (_downloads.value[url] is DownloadState.Running) return
        set(url, DownloadState.Running(null))
        scope.launch {
            val file = File(downloadDir, sha1(url) + ".epub")
            try {
                client.download(url, file) { read, total ->
                    set(url, DownloadState.Running(total?.let { (read.toFloat() / it).coerceIn(0f, 1f) }))
                }
                val key = library.importOne(Uri.fromFile(file)).getOrElse { e ->
                    throw IllegalStateException("The download isn't a readable EPUB (${e.message})", e)
                }
                catalogues.rememberBook(key, listOf(entry.id, url))
                set(url, DownloadState.Done(key))
            } catch (e: CancellationException) {
                set(url, null)
                throw e
            } catch (e: OpdsAuthException) {
                val hint = if (e.unsupported != null) "" else " Sign in with the catalogue's menu › Edit in Browse."
                set(url, DownloadState.Failed(e.message + hint))
            } catch (e: Exception) {
                set(url, DownloadState.Failed(e.message ?: "The download failed"))
            } finally {
                file.delete()
            }
        }
    }

    /** Forgets a failed download, so its button offers it again. */
    fun clear(url: String) = set(url, null)

    private fun set(url: String, state: DownloadState?) =
        _downloads.update { if (state == null) it - url else it + (url to state) }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
