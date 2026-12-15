package com.msy.sylph.reader.local

import java.io.File
import java.util.zip.ZipFile

/** A chapter of a comic archive: a title and its images (entry names), in reading order. */
data class ArchiveChapter(val title: String, val images: List<String>)

/**
 * The pictures in a CBZ / ZIP, in reading order (natural order: "2.jpg" before "10.jpg").
 * Images in several folders make one chapter per folder, as Mihon's local source does; a
 * flat archive is one chapter.
 */
object ComicArchive {
    private val imageTypes = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif", "jxl")

    fun isImage(name: String): Boolean {
        val n = name.substringAfterLast('/')
        return !n.startsWith(".") && !name.startsWith("__MACOSX/") && n.substringAfterLast('.', "").lowercase() in imageTypes
    }

    fun chapters(file: File, title: String): List<ArchiveChapter> = ZipFile(file).use { zip ->
        chapters(zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList(), title)
    }

    fun chapters(names: List<String>, title: String): List<ArchiveChapter> {
        val images = names.filter(::isImage)
        val byFolder = images.groupBy { it.substringBeforeLast('/', "") }
        if (byFolder.size <= 1) return listOf(ArchiveChapter(title, images.sortedWith(NaturalOrder)))
        return byFolder.entries
            .sortedWith(compareBy(NaturalOrder) { it.key })
            .map { (folder, list) -> ArchiveChapter(folder.substringAfterLast('/').ifEmpty { title }, list.sortedWith(NaturalOrder)) }
    }
}

/** Compares names with their numbers as numbers: "Page 2" < "Page 10"; case is ignored. */
object NaturalOrder : Comparator<String> {
    private val parts = Regex("""\d+|\D+""")

    override fun compare(a: String, b: String): Int {
        val x = parts.findAll(a.lowercase()).map { it.value }.toList()
        val y = parts.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]
            val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                val n = p.trimStart('0').padStart(1, '0')
                val m = q.trimStart('0').padStart(1, '0')
                if (n.length != m.length) n.length - m.length else n.compareTo(m)
            } else {
                p.compareTo(q)
            }
            if (c != 0) return c
        }
        return x.size - y.size
    }
}
