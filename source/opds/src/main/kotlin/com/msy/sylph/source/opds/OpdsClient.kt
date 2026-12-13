package com.msy.sylph.source.opds

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Loads OPDS feeds, finds search templates and downloads books. Sign-in headers and the
 * user agent are added by [http]'s interceptors, so covers loaded elsewhere get them too.
 */
class OpdsClient(private val http: OkHttpClient) {

    suspend fun feed(url: String): OpdsFeed = fetch(url, FEED_ACCEPT) { response ->
        val type = response.header("Content-Type").orEmpty().lowercase()
        when {
            type.startsWith("text/html") -> throw OpdsException(
                "This address is a web page, not an OPDS catalogue. Use the catalogue's OPDS address (often ending in /opds).",
            )
            "opds+json" in type || type.startsWith("application/json") ->
                throw OpdsException("This catalogue only offers OPDS 2 (JSON), which Sylph can't read yet.")
        }
        OpdsParser.parseFeed(response.body.byteStream(), response.request.url.toString())
    }

    /** The feed's search template, read from its OpenSearch description when needed; null if it has none. */
    suspend fun searchTemplate(feed: OpdsFeed): String? {
        feed.searchTemplate?.let { return it }
        val description = feed.searchDescriptionUrl ?: return null
        return try {
            fetch(description, SEARCH_ACCEPT) { OpdsParser.parseSearchTemplate(it.body.byteStream(), it.request.url.toString()) }
        } catch (_: OpdsException) {
            null
        }
    }

    /**
     * Downloads [url] into [target] (through a `.part` file, so an interrupted download never
     * looks finished). [onProgress] gets the bytes read and the total size when known.
     */
    suspend fun download(url: String, target: File, onProgress: (read: Long, total: Long?) -> Unit): File =
        fetch(url, BOOK_ACCEPT) { response ->
            if (response.header("Content-Type").orEmpty().lowercase().startsWith("text/html")) {
                throw OpdsException("The server sent a web page instead of the book (a sign-in page?)")
            }
            val total = response.body.contentLength().takeIf { it > 0 }
            val part = File(target.path + ".part")
            target.parentFile?.mkdirs()
            try {
                response.body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read = 0L
                        var reported = 0L
                        onProgress(0, total)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            read += n
                            if (read - reported >= (total?.div(100) ?: 0L).coerceAtLeast(256 * 1024L)) {
                                reported = read
                                onProgress(read, total)
                            }
                        }
                        onProgress(read, total)
                    }
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw OpdsException("Could not save the download")
                target
            } catch (e: IOException) {
                throw OpdsException("The download stopped: ${networkMessage(e)}", e)
            } finally {
                part.delete()
            }
        }

    private suspend fun <T> fetch(url: String, accept: String, read: suspend (Response) -> T): T {
        val request = try {
            Request.Builder().url(url).header("Accept", accept).build()
        } catch (_: IllegalArgumentException) {
            throw OpdsException("That isn't a web address: $url")
        }
        val response = try {
            http.newCall(request).await()
        } catch (e: IOException) {
            throw OpdsException(networkMessage(e), e)
        }
        return response.use {
            if (it.code == 401) {
                val schemes = it.challenges().map { c -> c.scheme }
                throw OpdsAuthException(
                    rejected = it.request.header("Authorization") != null,
                    unsupported = schemes.firstOrNull()?.takeIf {
                        schemes.none { s -> s.equals("Basic", ignoreCase = true) || s.equals("Digest", ignoreCase = true) }
                    },
                )
            }
            if (!it.isSuccessful) {
                throw OpdsException(
                    when (it.code) {
                        403 -> "The server refused access (403)"
                        404 -> "Nothing was found at this address (404)"
                        in 500..599 -> "The server has a problem right now (${it.code}). Try again later."
                        else -> "The server answered ${it.code}"
                    },
                )
            }
            withContext(Dispatchers.IO) {
                try {
                    read(it)
                } catch (e: IOException) {
                    throw OpdsException(networkMessage(e), e)
                }
            }
        }
    }

    private fun networkMessage(e: IOException): String = when (e) {
        is UnknownHostException -> "No connection, or the server's name can't be found"
        is SocketTimeoutException -> "The server took too long to answer"
        is ConnectException -> "Can't reach the server"
        is SSLException -> "The secure connection failed (${e.message})"
        else -> e.message ?: "Network error"
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        })
        cont.invokeOnCancellation { cancel() }
    }

    private companion object {
        const val FEED_ACCEPT =
            "application/atom+xml;profile=opds-catalog, application/atom+xml;q=0.9, application/xml;q=0.8, text/xml;q=0.7, */*;q=0.5"
        const val SEARCH_ACCEPT = "application/opensearchdescription+xml, application/xml;q=0.8, */*;q=0.5"
        const val BOOK_ACCEPT = "application/epub+zip, application/octet-stream;q=0.8, */*;q=0.5"
    }
}
