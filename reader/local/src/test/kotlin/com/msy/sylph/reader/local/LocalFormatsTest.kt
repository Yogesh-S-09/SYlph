package com.msy.sylph.reader.local

import com.msy.sylph.core.model.MediaKind
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalFormatsTest {
    @Test
    fun formatsByNameThenType() {
        assertEquals(LocalFormat.COMIC, LocalFormat.of("One Piece v01.cbz", null))
        assertEquals(LocalFormat.COMIC_RAR, LocalFormat.of("a.CBR", null))
        assertEquals(MediaKind.AUDIOBOOK, LocalFormat.of("book.m4b", null)?.kind)
        assertEquals(MediaKind.VIDEO, LocalFormat.of("ep01.mkv", null)?.kind)
        assertEquals(LocalFormat.PDF, LocalFormat.of(null, "application/pdf"))
        assertEquals(LocalFormat.VIDEO, LocalFormat.of("download", "video/x-matroska"))
        assertNull(LocalFormat.of("book.epub", "application/epub+zip"))
    }

    @Test
    fun naturalOrderAndFolders() {
        val names = listOf("ch10/2.jpg", "ch2/10.png", "ch2/2.png", "ch10/1.jpg", "__MACOSX/ch2/._1.png", "ch2/info.txt")
        val chapters = ComicArchive.chapters(names, "Book")
        assertEquals(listOf("ch2", "ch10"), chapters.map { it.title })
        assertEquals(listOf("ch2/2.png", "ch2/10.png"), chapters[0].images)
        val flat = ComicArchive.chapters(listOf("p10.jpg", "p9.jpg", "cover.jpg"), "Book")
        assertEquals(listOf(ComicArchive.chapters(listOf("x"), "Book").size, 1), listOf(1, flat.size))
        assertEquals(listOf("cover.jpg", "p9.jpg", "p10.jpg"), flat[0].images)
    }

    private fun box(type: String, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(body.size + 8)
            writeBytes(type)
            write(body)
        }
        return out.toByteArray()
    }

    private fun bytes(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    private fun source(data: ByteArray) = object : ByteSource {
        override val length = data.size.toLong()
        override fun read(offset: Long, size: Int) = data.copyOfRange(offset.toInt(), minOf(data.size, offset.toInt() + size))
    }

    @Test
    fun neroChapters() {
        val chpl = bytes {
            writeByte(1); write(ByteArray(3)); writeInt(0); writeByte(2)
            writeLong(0); writeByte(5); writeBytes("Intro")
            writeLong(90_000_000L * 10); writeByte(3); writeBytes("One")
        }
        val file = box("ftyp", ByteArray(8)) + box("moov", box("udta", box("chpl", chpl)))
        assertEquals(listOf(AudioChapter("Intro", 0), AudioChapter("One", 90_000)), Mp4Chapters.read(source(file)))
    }

    @Test
    fun quickTimeChapterTrack() {
        // Two text samples ("A" at 0 s, "B" at 2 s, timescale 1000) stored after the moov box.
        fun trak(id: Int, extra: ByteArray, stbl: ByteArray?) = box(
            "trak",
            box("tkhd", bytes { writeInt(0); writeInt(0); writeInt(0); writeInt(id) }) + extra +
                (if (stbl == null) ByteArray(0) else box("mdia", box("mdhd", bytes { writeInt(0); writeInt(0); writeInt(0); writeInt(1000) }) + box("minf", box("stbl", stbl)))),
        )
        fun moov(sampleOffset: Int): ByteArray {
            val stbl = box("stts", bytes { writeInt(0); writeInt(1); writeInt(2); writeInt(2000) }) +
                box("stsz", bytes { writeInt(0); writeInt(0); writeInt(2); writeInt(3); writeInt(3) }) +
                box("stsc", bytes { writeInt(0); writeInt(1); writeInt(1); writeInt(2); writeInt(1) }) +
                box("stco", bytes { writeInt(0); writeInt(1); writeInt(sampleOffset) })
            return box("moov", trak(1, box("tref", box("chap", bytes { writeInt(2) })), null) + trak(2, ByteArray(0), stbl))
        }
        val head = box("ftyp", ByteArray(8))
        val offset = head.size + moov(0).size
        val samples = bytes { writeShort(1); writeBytes("A"); writeShort(1); writeBytes("B") }
        val file = head + moov(offset) + samples
        assertEquals(listOf(AudioChapter("A", 0), AudioChapter("B", 2000)), Mp4Chapters.read(source(file)))
    }
}
