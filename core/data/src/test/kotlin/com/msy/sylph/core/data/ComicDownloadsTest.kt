package com.msy.sylph.core.data

import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.Page
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicDownloadsTest {
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)
    private val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0)

    private val source = object : OnlineNovels {
        override suspend fun novel(source: String, path: String, memo: String?) =
            OnlineNovel("A comic", chapters = listOf(OnlineChapter("c1", "Chapter 1"), OnlineChapter("c2", "Chapter 2")))

        override suspend fun chapter(source: String, path: String): String = error("Comics have no text")
        override suspend fun cover(source: String, url: String): ByteArray? = null
        override fun sourceName(source: String) = "Test source"
        override suspend fun webUrl(source: String, path: String, isNovel: Boolean): String? = null
        override fun kindOf(source: String) = MediaKind.MANGA
        override suspend fun pages(source: String, path: String, memo: String?) = listOf(Page(0, "a"), Page(1, "b"))
        override suspend fun pageImage(source: String, page: Page) = if (page.imageUrl == "a") png else jpg
    }

    @Test
    fun comicChaptersDownloadAsPages() = runBlocking {
        val dir = Files.createTempDirectory("comics").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val library = WebLibrary(File(dir, "web"), File(dir, "chapters"), source, scope)
            val key = WebKey.of("tachiyomi.1", "/series/1")
            library.save(key, source.novel("tachiyomi.1", "/series/1"))
            assertNull(library.downloadedPages(key, "c1"))

            // Asked for in two goes: the running download takes the second request too.
            library.download(key, listOf(1))
            library.download(key, listOf(0))
            withTimeout(15_000) { while (library.downloads.value.isNotEmpty() || !library.isDownloaded(key, "c1")) delay(20) }

            assertEquals(setOf(0, 1), library.downloaded(key))
            // Pages in order, named by their type.
            assertEquals(listOf("001.png", "002.jpg"), library.downloadedPages(key, "c1")!!.map { it.name })
            library.countDownloads(listOf(key))
            assertEquals(2, library.downloadCounts.value[key])

            library.deleteDownloads(key)
            assertFalse(library.isDownloaded(key, "c1"))
            assertEquals(0, library.downloadCounts.value[key])
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun imageTypes() {
        assertEquals("png", WebLibrary.imageExtension(png))
        assertEquals("jpg", WebLibrary.imageExtension(jpg))
        assertEquals("webp", WebLibrary.imageExtension("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("gif", WebLibrary.imageExtension("GIF89a\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
        assertTrue(WebLibrary.imageExtension(byteArrayOf(1, 2, 3)) == "img")
    }
}
