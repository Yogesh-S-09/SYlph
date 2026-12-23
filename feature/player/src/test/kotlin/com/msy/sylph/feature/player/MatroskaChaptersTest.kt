package com.msy.sylph.feature.player

import com.msy.sylph.core.model.VideoChapter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MatroskaChaptersTest {
    // A small Matroska writer: ids as written, sizes as 8-byte vints (as mkvmerge often does).
    private fun el(id: Long, vararg body: ByteArray): ByteArray {
        val data = ByteArrayOutputStream().apply { body.forEach { write(it) } }.toByteArray()
        val out = ByteArrayOutputStream()
        val idBytes = generateSequence(id) { it shr 8 }.takeWhile { it > 0 }.map { (it and 0xFF).toByte() }.toList().reversed()
        idBytes.forEach { out.write(it.toInt()) }
        out.write(0x01)
        for (i in 6 downTo 0) out.write(((data.size.toLong() shr (8 * i)) and 0xFF).toInt())
        out.write(data)
        return out.toByteArray()
    }
    private fun uint(id: Long, v: Long) = el(id, ByteArray(8) { i -> ((v shr (8 * (7 - i))) and 0xFF).toByte() })
    private fun str(id: Long, s: String) = el(id, s.toByteArray())
    private fun atom(startMs: Long, title: String, endMs: Long? = null, hidden: Boolean = false) = el(
        0xB6, uint(0x91, startMs * 1_000_000), *(if (endMs != null) arrayOf(uint(0x92, endMs * 1_000_000)) else emptyArray()),
        uint(0x98, if (hidden) 1 else 0), el(0x80, str(0x85, title), str(0x437C, "eng")),
    )
    private val chapters = el(
        0x1043A770,
        el(0x45B9, uint(0x45DB, 0), atom(0, "Other edition")),
        el(0x45B9, uint(0x45DB, 1), atom(0, "Prologue"), atom(95_000, "Opening"), atom(185_000, "Part A"), atom(1_330_000, "Ending", 1_420_000), atom(1_420_000, "Hidden", hidden = true)),
    )
    private val ebml = el(0x1A45DFA3, str(0x4282, "matroska"))

    private fun fetchOf(file: ByteArray) = MatroskaChapters.Fetch { offset, length ->
        if (offset >= file.size) null else file.copyOfRange(offset.toInt(), minOf(file.size, (offset + length).toInt()))
    }

    @Test
    fun chaptersRightAfterTheHeaderAreRead() {
        val file = ebml + el(0x18538067, el(0x1549A966, str(0x4D80, "test")), chapters, el(0x1F43B675, ByteArray(100)))
        val read = MatroskaChapters.read(fetchOf(file))
        // The default edition, without its hidden chapter; a chapter's end is the next one's start.
        assertEquals(listOf("Prologue", "Opening", "Part A", "Ending"), read.map { it.title })
        assertEquals(listOf(0L, 95_000L, 185_000L, 1_330_000L), read.map { it.startMs })
        assertEquals(185_000L, read[1].endMs)
        assertEquals(1_420_000L, read[3].endMs)
        assertEquals(listOf(Kind.OTHER, Kind.OPENING, Kind.OTHER, Kind.ENDING), read.map { it.kind })
    }

    @Test
    fun chaptersFarAwayAreFoundThroughTheSeekHead() {
        // SeekHead → Chapters, after a cluster too big for the first bytes read.
        val cluster = el(0x1F43B675, ByteArray(200_000))
        fun seekHead(position: Long) = el(0x114D9B74, el(0x4DBB, el(0x53AB, byteArrayOf(0x10, 0x43, 0xA7.toByte(), 0x70)), uint(0x53AC, position)))
        val headLength = seekHead(0).size
        val segmentBody = seekHead(headLength.toLong() + cluster.size) + cluster + chapters
        val file = ebml + el(0x18538067, segmentBody)
        assertEquals(4, MatroskaChapters.read(fetchOf(file)).size)
    }

    @Test
    fun otherFilesHaveNone() {
        assertTrue(MatroskaChapters.read(fetchOf(ByteArray(1000) { 7 })).isEmpty())
        assertTrue(MatroskaChapters.read(fetchOf(ebml + el(0x18538067, el(0x1F43B675, ByteArray(10))))).isEmpty())
    }

    @Test
    fun openingsAndEndingsAreKnownByName() {
        assertEquals(Kind.OPENING, MatroskaChapters.kindOf("OP"))
        assertEquals(Kind.OPENING, MatroskaChapters.kindOf("Opening"))
        assertEquals(Kind.OTHER, MatroskaChapters.kindOf("Intro"))
        assertEquals(Kind.ENDING, MatroskaChapters.kindOf("ED"))
        assertEquals(Kind.ENDING, MatroskaChapters.kindOf("End Credits"))
        assertEquals(Kind.RECAP, MatroskaChapters.kindOf("Recap"))
        assertEquals(Kind.OTHER, MatroskaChapters.kindOf("Episode"))
        assertEquals(Kind.OTHER, MatroskaChapters.kindOf("Chapter 03"))
    }
}
