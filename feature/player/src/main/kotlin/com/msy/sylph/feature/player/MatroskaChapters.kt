package com.msy.sylph.feature.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.msy.sylph.core.model.VideoChapter
import java.io.ByteArrayOutputStream

/**
 * The chapters a Matroska (MKV, WebM) file carries in its header, as mpv shows them in Aniyomi.
 * ExoPlayer plays such files but doesn't read their chapters, and extensions (Jellyfin's, for
 * one) leave them to the player.
 *
 * Only what's needed is read: the file's first bytes, then its Chapters element where the
 * SeekHead says it is.
 */
internal object MatroskaChapters {
    private const val EBML = 0x1A45DFA3L
    private const val SEGMENT = 0x18538067L
    private const val SEEK_HEAD = 0x114D9B74L
    private const val SEEK = 0x4DBBL
    private const val SEEK_ID = 0x53ABL
    private const val SEEK_POSITION = 0x53ACL
    private const val CHAPTERS = 0x1043A770L
    private const val CLUSTER = 0x1F43B675L
    private const val EDITION = 0x45B9L
    private const val EDITION_HIDDEN = 0x45BDL
    private const val EDITION_DEFAULT = 0x45DBL
    private const val ATOM = 0xB6L
    private const val TIME_START = 0x91L
    private const val TIME_END = 0x92L
    private const val ATOM_HIDDEN = 0x98L
    private const val ATOM_ENABLED = 0x4598L
    private const val DISPLAY = 0x80L
    private const val STRING = 0x85L

    private const val HEAD_BYTES = 64 * 1024
    private const val MAX_CHAPTERS_BYTES = 2 * 1024 * 1024

    /** Reads [length] bytes at [offset] (fewer at the end of the file), or null when it can't. */
    fun interface Fetch {
        fun bytes(offset: Long, length: Int): ByteArray?
    }

    /** The default edition's chapters, in order; empty when the file has none or isn't Matroska. */
    fun read(fetch: Fetch): List<VideoChapter> {
        val head = fetch.bytes(0, HEAD_BYTES) ?: return emptyList()
        var at = 0
        val ebml = element(head, at) ?: return emptyList()
        if (ebml.id != EBML) return emptyList()
        at = ebml.dataStart + ebml.size.toInt()
        val segment = element(head, at) ?: return emptyList()
        if (segment.id != SEGMENT) return emptyList()
        val segmentStart = segment.dataStart.toLong()

        val seekHeads = ArrayDeque<Long>()
        var chaptersAt: Long? = null
        at = segment.dataStart
        // The segment's first elements: Chapters itself, or a SeekHead saying where it is.
        while (true) {
            val e = element(head, at) ?: break
            if (e.id == CLUSTER) break
            val end = e.dataStart + e.size
            if (e.size < 0 || end > head.size) {
                // Too long for the bytes read: fetch Chapters on its own below.
                if (e.id == CHAPTERS) chaptersAt = at.toLong()
                break
            }
            when (e.id) {
                CHAPTERS -> return chaptersOf(head, e.dataStart, end.toInt())
                SEEK_HEAD -> seeks(head, e.dataStart, end.toInt()).forEach { (id, position) ->
                    when (id) {
                        CHAPTERS -> chaptersAt = chaptersAt ?: (segmentStart + position)
                        SEEK_HEAD -> seekHeads += segmentStart + position
                    }
                }
            }
            at = end.toInt()
        }
        // A second SeekHead (often at the end of the file) may be the one that knows.
        var tries = 0
        while (chaptersAt == null && seekHeads.isNotEmpty() && tries++ < 2) {
            val offset = seekHeads.removeFirst()
            val bytes = fetch.bytes(offset, HEAD_BYTES) ?: continue
            val e = element(bytes, 0)?.takeIf { it.id == SEEK_HEAD } ?: continue
            val end = minOf(bytes.size.toLong(), e.dataStart + e.size).toInt()
            seeks(bytes, e.dataStart, end).firstOrNull { it.first == CHAPTERS }?.let { chaptersAt = segmentStart + it.second }
        }
        val offset = chaptersAt ?: return emptyList()
        val top = fetch.bytes(offset, 16) ?: return emptyList()
        val e = element(top, 0)?.takeIf { it.id == CHAPTERS && it.size in 0..MAX_CHAPTERS_BYTES } ?: return emptyList()
        val whole = fetch.bytes(offset, e.dataStart + e.size.toInt()) ?: return emptyList()
        if (whole.size < e.dataStart + e.size) return emptyList()
        return chaptersOf(whole, e.dataStart, e.dataStart + e.size.toInt())
    }

    private fun seeks(b: ByteArray, from: Int, to: Int): List<Pair<Long, Long>> =
        children(b, from, to).filter { it.id == SEEK }.mapNotNull { seek ->
            var id: Long? = null
            var position: Long? = null
            children(b, seek.dataStart, seek.end).forEach { c ->
                when (c.id) {
                    SEEK_ID -> id = uint(b, c)
                    SEEK_POSITION -> position = uint(b, c)
                }
            }
            if (id != null && position != null) id!! to position!! else null
        }

    private fun chaptersOf(b: ByteArray, from: Int, to: Int): List<VideoChapter> {
        class Edition(val default: Boolean, val hidden: Boolean, val atoms: List<VideoChapter>)
        val editions = children(b, from, to).filter { it.id == EDITION }.map { ed ->
            var default = false
            var hidden = false
            val atoms = mutableListOf<VideoChapter>()
            children(b, ed.dataStart, ed.end).forEach { c ->
                when (c.id) {
                    EDITION_DEFAULT -> default = uint(b, c) == 1L
                    EDITION_HIDDEN -> hidden = uint(b, c) == 1L
                    ATOM -> atom(b, c)?.let(atoms::add)
                }
            }
            Edition(default, hidden, atoms)
        }
        val edition = editions.firstOrNull { it.default && !it.hidden } ?: editions.firstOrNull { !it.hidden } ?: return emptyList()
        val atoms = edition.atoms.sortedBy { it.startMs }
        // A chapter without an end runs to the next one.
        return atoms.mapIndexed { i, c -> if (c.endMs == null) c.copy(endMs = atoms.getOrNull(i + 1)?.startMs) else c }
    }

    private fun atom(b: ByteArray, a: Element): VideoChapter? {
        var start: Long? = null
        var end: Long? = null
        var hidden = false
        var enabled = true
        var title: String? = null
        children(b, a.dataStart, a.end).forEach { c ->
            when (c.id) {
                TIME_START -> start = uint(b, c)
                TIME_END -> end = uint(b, c)
                ATOM_HIDDEN -> hidden = uint(b, c) == 1L
                ATOM_ENABLED -> enabled = uint(b, c) != 0L
                DISPLAY -> if (title == null) {
                    children(b, c.dataStart, c.end).firstOrNull { it.id == STRING }?.let { s ->
                        title = String(b, s.dataStart, s.size.toInt(), Charsets.UTF_8).trimEnd('\u0000').trim()
                    }
                }
            }
        }
        if (hidden || !enabled) return null
        val startNs = start ?: return null
        val name = title?.takeIf { it.isNotEmpty() } ?: "Chapter"
        return VideoChapter(startNs / 1_000_000, end?.let { it / 1_000_000 }, name, kindOf(name))
    }

    /** Opening, ending or recap, by its name, for the Skip button. */
    internal fun kindOf(title: String): VideoChapter.Kind {
        val t = title.lowercase()
        return when {
            // "Intro" (or "Prologue", "Avant") is the scene before the opening song in anime releases: not skipped.
            Regex("""\b(op|opening|opening song)\b""").containsMatchIn(t) -> VideoChapter.Kind.OPENING
            Regex("""\b(ed|ending|credits|outro|end credits)\b""").containsMatchIn(t) -> VideoChapter.Kind.ENDING
            Regex("""\b(recap|previously)\b""").containsMatchIn(t) -> VideoChapter.Kind.RECAP
            else -> VideoChapter.Kind.OTHER
        }
    }

    private class Element(val id: Long, val dataStart: Int, val size: Long) {
        val end: Int get() = (dataStart + size).toInt()
    }

    /** Children wholly inside [from, to). */
    private fun children(b: ByteArray, from: Int, to: Int): List<Element> {
        val out = mutableListOf<Element>()
        var at = from
        while (at < to) {
            val e = element(b, at) ?: break
            if (e.size < 0 || e.dataStart + e.size > to) break
            out += e
            at = e.end
        }
        return out
    }

    /** The element at [at]: its id (with its length bits, as Matroska writes ids), and data's start and size (-1 when unknown). */
    private fun element(b: ByteArray, at: Int): Element? {
        if (at >= b.size) return null
        val idLength = vintLength(b[at]) ?: return null
        if (idLength > 4 || at + idLength > b.size) return null
        var id = 0L
        for (i in 0 until idLength) id = (id shl 8) or (b[at + i].toLong() and 0xFF)
        val sizeAt = at + idLength
        if (sizeAt >= b.size) return null
        val sizeLength = vintLength(b[sizeAt]) ?: return null
        if (sizeAt + sizeLength > b.size) return null
        var size = (b[sizeAt].toLong() and 0xFF) and (0xFFL shr sizeLength)
        var unknown = size == (0xFFL shr sizeLength)
        for (i in 1 until sizeLength) {
            val v = b[sizeAt + i].toLong() and 0xFF
            if (v != 0xFFL) unknown = false
            size = (size shl 8) or v
        }
        return Element(id, sizeAt + sizeLength, if (unknown) -1 else size)
    }

    private fun vintLength(first: Byte): Int? {
        val v = first.toInt() and 0xFF
        if (v == 0) return null
        return Integer.numberOfLeadingZeros(v) - 23
    }

    private fun uint(b: ByteArray, e: Element): Long {
        var v = 0L
        for (i in 0 until e.size.toInt().coerceAtMost(8)) v = (v shl 8) or (b[e.dataStart + i].toLong() and 0xFF)
        return v
    }

    /** Reads a video's chapters through the player's own data source (the source's headers, or the download). */
    @OptIn(UnstableApi::class)
    fun read(factory: DataSource.Factory, uri: String): List<VideoChapter> {
        val path = uri.substringBefore('?').lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") || path.endsWith(".mp4") || path.endsWith(".m4v")) return emptyList()
        return runCatching {
            read { offset, length ->
                val source = factory.createDataSource()
                try {
                    source.open(DataSpec.Builder().setUri(Uri.parse(uri)).setPosition(offset).setLength(length.toLong()).build())
                    val out = ByteArrayOutputStream(minOf(length, 64 * 1024))
                    val buffer = ByteArray(16 * 1024)
                    while (out.size() < length) {
                        val n = source.read(buffer, 0, minOf(buffer.size, length - out.size()))
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                } finally {
                    runCatching { source.close() }
                }
            }
        }.getOrDefault(emptyList())
    }
}
