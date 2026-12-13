package com.msy.sylph.core.data

/** A chapter as migration compares them: its title, and its number when the source gives one. */
data class ChapterRef(val title: String, val number: Float? = null)

/**
 * Finds the same chapters in two chapter lists of one novel (an EPUB and a source, or two
 * sources), so a migration can carry over what was read. Chapters are matched by number
 * ("Chapter 12", the source's own numbers), then by title.
 */
object ChapterMatch {
    private val keyword = Regex("""(?i)\b(?:chapter|chap|ch|episode|ep)\.?\s*(\d+(?:[.,]\d+)?)""")
    private val cjk = Regex("""第\s*(\d+(?:\.\d+)?)\s*[章话話回节節]""")
    private val leading = Regex("""^\s*#?\s*(\d+(?:\.\d+)?)(?=\s|[-:.)–—]|$)""")
    private val punctuation = Regex("""[^\p{L}\p{N}]+""")

    /** The chapter number in a title: "Chapter 12", "Ch. 12.5 - …", "12. Title", "第12章"; null if none. */
    fun numberOf(title: String): Float? {
        val match = keyword.find(title) ?: cjk.find(title) ?: leading.find(title) ?: return null
        return match.groupValues[1].replace(',', '.').toFloatOrNull()
    }

    private fun ChapterRef.effectiveNumber(): Float? = number ?: numberOf(title)

    private fun normalized(title: String) = title.lowercase().replace(punctuation, " ").trim()

    /** For old chapters, the index of the same chapter in [new], when there is one. */
    fun pairs(old: List<ChapterRef>, new: List<ChapterRef>): Map<Int, Int> {
        val taken = HashSet<Int>()
        val byNumber = HashMap<Float, ArrayDeque<Int>>()
        val byTitle = HashMap<String, ArrayDeque<Int>>()
        new.forEachIndexed { i, c ->
            c.effectiveNumber()?.let { byNumber.getOrPut(it) { ArrayDeque() }.add(i) }
            normalized(c.title).takeIf { it.isNotEmpty() }?.let { byTitle.getOrPut(it) { ArrayDeque() }.add(i) }
        }
        fun ArrayDeque<Int>?.next(): Int? {
            while (this != null && isNotEmpty()) {
                val i = removeFirst()
                if (i !in taken) return i
            }
            return null
        }
        val result = HashMap<Int, Int>()
        old.forEachIndexed { i, c ->
            val n = c.effectiveNumber()
            val match = (if (n != null) byNumber[n].next() else null) ?: byTitle[normalized(c.title)].next()
            if (match != null) {
                taken += match
                result[i] = match
            }
        }
        // Lists that share neither numbers nor titles but are as long: taken to be the same chapters.
        if (result.isEmpty() && old.size == new.size) return old.indices.associateWith { it }
        return result
    }

    /**
     * New chapters to mark read: the ones paired with read old chapters, and (as Mihon does)
     * every numbered one up to the highest number read.
     */
    fun readInNew(old: List<ChapterRef>, new: List<ChapterRef>, readOld: Set<Int>, pairs: Map<Int, Int>): Set<Int> {
        val read = readOld.mapNotNullTo(HashSet()) { pairs[it] }
        val highest = readOld.mapNotNull { old.getOrNull(it)?.effectiveNumber() }.maxOrNull() ?: return read
        new.forEachIndexed { i, c ->
            val n = c.effectiveNumber()
            if (n != null && n <= highest) read += i
        }
        return read
    }
}
