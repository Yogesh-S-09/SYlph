package com.msy.sylph.reader.local

import java.nio.ByteBuffer
import java.nio.charset.Charset

/** A chapter of an audiobook: its title and where it starts. */
data class AudioChapter(val title: String, val startMs: Long)

/** Random access to a file: [length] bytes, read at any position. */
interface ByteSource {
    val length: Long

    /** Up to [size] bytes at [offset] (fewer at the end of the file). */
    fun read(offset: Long, size: Int): ByteArray
}

/**
 * Chapters of an MP4 audiobook (M4B / M4A): Nero's `chpl` list, or the QuickTime chapter
 * track (a text track another track points at with `tref/chap`), which is what most
 * audiobook tools write. Returns an empty list when the file has neither.
 */
object Mp4Chapters {
    private class Box(val type: String, val start: Long, val headerSize: Int, val size: Long) {
        val content: Long get() = start + headerSize
        val end: Long get() = start + size
    }

    fun read(file: ByteSource): List<AudioChapter> = runCatching {
        val moov = children(file, 0, file.length).firstOrNull { it.type == "moov" } ?: return emptyList()
        val boxes = children(file, moov.content, moov.end)
        nero(file, boxes).ifEmpty { quickTime(file, boxes) }
            .sortedBy { it.startMs }
            .distinctBy { it.startMs }
    }.getOrDefault(emptyList())

    private fun children(file: ByteSource, from: Long, to: Long): List<Box> {
        val out = ArrayList<Box>()
        var at = from
        while (at + 8 <= to) {
            val head = file.read(at, 16)
            if (head.size < 8) break
            val b = ByteBuffer.wrap(head)
            var size = b.int.toLong() and 0xFFFFFFFFL
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L && head.size >= 16) {
                size = b.getLong(8)
                header = 16
            } else if (size == 0L) {
                size = to - at
            }
            if (size < header || at + size > to) break
            out += Box(type, at, header, size)
            at += size
        }
        return out
    }

    private fun child(file: ByteSource, box: Box, vararg path: String): Box? {
        var current = box
        for (type in path) current = children(file, current.content, current.end).firstOrNull { it.type == type } ?: return null
        return current
    }

    private fun bytes(file: ByteSource, box: Box): ByteBuffer =
        ByteBuffer.wrap(file.read(box.content, (box.end - box.content).coerceAtMost(MAX_BOX.toLong()).toInt()))

    /** `moov/udta/chpl`: start times in 100 ns units, then Pascal-string titles. */
    private fun nero(file: ByteSource, moov: List<Box>): List<AudioChapter> {
        val udta = moov.firstOrNull { it.type == "udta" } ?: return emptyList()
        val chpl = children(file, udta.content, udta.end).firstOrNull { it.type == "chpl" } ?: return emptyList()
        val b = bytes(file, chpl)
        val version = b.get().toInt()
        b.position(b.position() + 3)
        if (version > 0) b.position(b.position() + 4)
        val count = b.get().toInt() and 0xFF
        return (0 until count).map {
            val start = b.long
            val len = b.get().toInt() and 0xFF
            val title = ByteArray(len).also { b.get(it) }
            AudioChapter(text(title), start / 10_000)
        }
    }

    /** The text track named by another track's `tref/chap`: one title per sample. */
    private fun quickTime(file: ByteSource, moov: List<Box>): List<AudioChapter> {
        val tracks = moov.filter { it.type == "trak" }
        val chapterIds = tracks.mapNotNull { t ->
            child(file, t, "tref", "chap")?.let { chap -> bytes(file, chap).let { b -> (0 until b.remaining() / 4).map { b.int } } }
        }.flatten().toSet()
        if (chapterIds.isEmpty()) return emptyList()
        val track = tracks.firstOrNull { t -> child(file, t, "tkhd")?.let { trackId(bytes(file, it)) } in chapterIds } ?: return emptyList()
        val mdia = child(file, track, "mdia") ?: return emptyList()
        val timescale = child(file, mdia, "mdhd")?.let { timescale(bytes(file, it)) }?.takeIf { it > 0 } ?: return emptyList()
        val stbl = child(file, mdia, "minf", "stbl") ?: return emptyList()
        val tables = children(file, stbl.content, stbl.end).associateBy { it.type }

        // Sample durations → start times.
        val starts = ArrayList<Long>()
        tables["stts"]?.let { box ->
            val b = bytes(file, box).apply { position(4) }
            var time = 0L
            repeat(b.int) {
                val count = b.int
                val delta = b.int.toLong() and 0xFFFFFFFFL
                repeat(count) {
                    starts += time
                    time += delta
                }
            }
        } ?: return emptyList()

        // Sample sizes.
        val sizes: List<Int> = tables["stsz"]?.let { box ->
            val b = bytes(file, box).apply { position(4) }
            val fixed = b.int
            val count = b.int
            if (fixed != 0) List(count) { fixed } else List(count) { b.int }
        } ?: return emptyList()

        // Chunk offsets and samples per chunk → each sample's place in the file.
        val chunkOffsets: List<Long> = (tables["stco"] ?: tables["co64"])?.let { box ->
            val b = bytes(file, box).apply { position(4) }
            val count = b.int
            if (box.type == "stco") List(count) { b.int.toLong() and 0xFFFFFFFFL } else List(count) { b.long }
        } ?: return emptyList()
        val runs: List<Pair<Int, Int>> = tables["stsc"]?.let { box ->
            val b = bytes(file, box).apply { position(4) }
            List(b.int) {
                val firstChunk = b.int
                val perChunk = b.int
                b.int
                firstChunk to perChunk
            }
        } ?: return emptyList()

        val offsets = ArrayList<Long>()
        var sample = 0
        for ((chunk, offset) in chunkOffsets.withIndex()) {
            val perChunk = runs.lastOrNull { it.first <= chunk + 1 }?.second ?: 1
            var at = offset
            repeat(perChunk) {
                if (sample < sizes.size) {
                    offsets += at
                    at += sizes[sample]
                    sample++
                }
            }
        }

        return offsets.indices.mapNotNull { i ->
            val raw = file.read(offsets[i], sizes[i].coerceAtMost(MAX_TITLE))
            if (raw.size < 2) return@mapNotNull null
            val len = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
            val title = text(raw.copyOfRange(2, (2 + len).coerceAtMost(raw.size)))
            AudioChapter(title, (starts.getOrElse(i) { 0L } * 1000) / timescale)
        }
    }

    private fun trackId(tkhd: ByteBuffer): Int {
        val version = tkhd.get(0).toInt()
        return tkhd.getInt(if (version == 1) 4 + 16 else 4 + 8)
    }

    private fun timescale(mdhd: ByteBuffer): Long {
        val version = mdhd.get(0).toInt()
        return mdhd.getInt(if (version == 1) 4 + 16 else 4 + 8).toLong() and 0xFFFFFFFFL
    }

    /** UTF-8, or UTF-16 with a byte order mark. */
    private fun text(bytes: ByteArray): String {
        val s = if (bytes.size >= 2 && (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() || bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())) {
            String(bytes, Charset.forName("UTF-16"))
        } else {
            String(bytes, Charsets.UTF_8)
        }
        return s.trim { it <= ' ' || it == '\u0000' }
    }

    private const val MAX_BOX = 4 * 1024 * 1024
    private const val MAX_TITLE = 1024
}
