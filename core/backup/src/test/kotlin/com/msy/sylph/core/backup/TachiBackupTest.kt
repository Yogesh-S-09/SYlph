package com.msy.sylph.core.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TachiBackupTest {
    private val sample = TachiBackup(
        manga = listOf(
            BackupManga(
                source = 2499283573021220255,
                url = "/manga/abc",
                title = "Sample",
                genre = listOf("Action", "Comedy"),
                status = MangaStatus.ONGOING,
                chapters = listOf(
                    BackupChapter(url = "/chapter/2", name = "Ch. 2", sourceOrder = 0, chapterNumber = 2f),
                    BackupChapter(url = "/chapter/1", name = "Ch. 1", read = true, lastPageRead = 7, sourceOrder = 1, chapterNumber = 1f),
                ),
                categories = listOf(1),
                favorite = false,
                viewerFlags = ViewerFlags.WEBTOON,
                history = listOf(BackupHistory("/chapter/1", 1_700_000_000_000)),
                memo = """{"id":"x"}""".toByteArray(),
            ),
        ),
        categories = listOf(BackupCategory("Reading", order = 1)),
        sources = listOf(BackupSource("MangaDex", 2499283573021220255)),
        sourcePreferences = listOf(
            BackupSourcePreferences("source_1", listOf(BackupPreference("dataSaver", BooleanPreferenceValue(true)), BackupPreference("langs", StringSetPreferenceValue(setOf("en"))))),
        ),
        extensionRepos = listOf(BackupExtensionRepos("https://example.org/repo", "Repo", null, "https://example.org", "ab12")),
        isLegacy = false,
    )

    @Test
    fun roundTripsThroughGzip() {
        val back = TachiBackupCodec.read(TachiBackupCodec.toBytes(sample).inputStream())
        assertEquals(sample, back)
        val m = back.manga.single()
        assertEquals("Sample", m.title)
        assertFalse(m.favorite)
        assertEquals(ViewerFlags.WEBTOON, ViewerFlags.mode(m.viewerFlags))
        assertEquals(7L, m.chapters[1].lastPageRead)
        assertTrue(m.chapters[1].read)
        assertArrayEquals("""{"id":"x"}""".toByteArray(), m.memo)
        assertEquals(BooleanPreferenceValue(true), back.sourcePreferences.single().prefs.first().value)
        assertFalse(back.isLegacy)
    }

    @Test
    fun writesFieldsWhereMihonReadsThem() {
        val bytes = TachiBackupCodec.encode(TachiBackup(manga = listOf(BackupManga(source = 0, url = "")), isLegacy = false))
        // Field 1 (manga, length-delimited) holding the required source (field 1 = 0) and url (field 2 = "").
        assertArrayEquals(byteArrayOf(0x0a, 0x04, 0x08, 0x00, 0x12, 0x00), bytes.copyOfRange(0, 6))
        // Field 500 (isLegacy) = false: tag (500 << 3 | 0) as a varint, then 0.
        assertArrayEquals(byteArrayOf(0xa0.toByte(), 0x1f, 0x00), bytes.copyOfRange(6, 9))
    }

    @Test
    fun readsAnimeAndSkipsUnknownFields() {
        // A hand-made Aniyomi-style file: anime at 501 and an unknown field 600 (TachiyomiSY's saved searches).
        val anime = byteArrayOf(0x08, 0x05, 0x12, 0x01, 'a'.code.toByte())
        val bytes = byteArrayOf(0xaa.toByte(), 0x1f, anime.size.toByte()) + anime +
            byteArrayOf(0xc2.toByte(), 0x25, 0x01, 0x00)
        val backup = TachiBackupCodec.decode(bytes)
        assertEquals(listOf(BackupAnime(5, "a")), backup.anime)
        assertTrue(backup.manga.isEmpty())
    }

    @Test
    fun writesAnimeWhereAniyomiReadsThem() {
        // An episode 90 s into 1440 s: lastSecondSeen is field 6, totalSeconds field 16 (tag 0x80 0x01).
        val episode = TachiBackupCodec.encode(TachiBackup(anime = listOf(BackupAnime(1, "/s", episodes = listOf(BackupEpisode("/e", "E", lastSecondSeen = 90_000, totalSeconds = 1_440_000))))))
        val e = byteArrayOf(0x0a, 0x02, '/'.code.toByte(), 'e'.code.toByte(), 0x12, 0x01, 'E'.code.toByte())
        val body = e + byteArrayOf(0x30) + varint(90_000) + byteArrayOf(0x80.toByte(), 0x01) + varint(1_440_000)
        val start = episode.indexOf(body)
        assertTrue("episode fields at Aniyomi's numbers", start >= 0)
        // A season: parentId (502) and id (503) as varints.
        val season = TachiBackupCodec.encode(TachiBackup(anime = listOf(BackupAnime(1, "", parentId = 7, id = 9))))
        assertTrue(season.indexOf(byteArrayOf(0xb0.toByte(), 0x1f, 0x07, 0xb8.toByte(), 0x1f, 0x09)) >= 0)
        val back = TachiBackupCodec.decode(episode).anime.single().episodes.single()
        assertEquals(90_000L, back.lastSecondSeen)
        assertEquals(1_440_000L, back.totalSeconds)
    }

    private fun varint(value: Long): ByteArray {
        val out = mutableListOf<Byte>()
        var v = value
        while (v >= 0x80) {
            out += ((v and 0x7f) or 0x80).toByte()
            v = v ushr 7
        }
        out += v.toByte()
        return out.toByteArray()
    }

    private fun ByteArray.indexOf(part: ByteArray): Int =
        (0..size - part.size).firstOrNull { i -> part.indices.all { this[i + it] == part[it] } } ?: -1
}
