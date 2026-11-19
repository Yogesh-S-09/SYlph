package com.msy.sylph.playback

import com.msy.sylph.core.model.TextBlock
import java.text.BreakIterator
import java.util.Locale

/**
 * One synthesised audio file's worth of text: exactly `block.text.substring(start, end)`,
 * so word timings reported by the engine map straight back onto the page.
 */
data class SpeechChunk(
    val blockIndex: Int,
    /** Index of the first sentence of the block contained in this chunk. */
    val sentenceIndex: Int,
    val start: Int,
    val end: Int,
    val text: String,
)

/**
 * Splits a chapter into speech chunks. Short blocks become one chunk; long blocks are
 * cut at sentence boundaries so the first audio is ready quickly and positions stay
 * close to what is being heard.
 */
object SpeechChunker {

    fun chunks(
        blocks: List<TextBlock>,
        maxChars: Int = DEFAULT_MAX_CHARS,
        locale: Locale = Locale.getDefault(),
    ): List<SpeechChunk> {
        require(maxChars >= 20) { "maxChars too small" }
        val out = mutableListOf<SpeechChunk>()
        for (block in blocks) {
            if (block.kind == TextBlock.Kind.SEPARATOR || block.text.isBlank()) continue
            val text = block.text
            val whole = trimmed(text, 0, text.length) ?: continue
            if (whole.last - whole.first < maxChars) {
                out += chunk(block, 0, whole.first, whole.last + 1)
                continue
            }

            var groupStart = -1
            var groupEnd = -1
            var groupSentence = 0
            fun flush() {
                if (groupStart >= 0) out += chunk(block, groupSentence, groupStart, groupEnd)
                groupStart = -1
            }

            sentences(text, locale).forEachIndexed { i, range ->
                val s = range.first
                val e = range.last + 1
                if (groupStart >= 0 && e - groupStart > maxChars) flush()
                if (e - s > maxChars) {
                    flush()
                    // A single run-on sentence: cut at word boundaries.
                    for ((hs, he) in hardSplit(text, s, e, maxChars)) out += chunk(block, i, hs, he)
                } else {
                    if (groupStart < 0) {
                        groupStart = s
                        groupSentence = i
                    }
                    groupEnd = e
                }
            }
            flush()
        }
        return out
    }

    private fun chunk(block: TextBlock, sentence: Int, start: Int, end: Int) =
        SpeechChunk(block.index, sentence, start, end, block.text.substring(start, end))

    /** Sentence ranges (inclusive) of [text], whitespace-trimmed, empty ones dropped. */
    internal fun sentences(text: String, locale: Locale): List<IntRange> {
        val it = BreakIterator.getSentenceInstance(locale)
        it.setText(text)
        val out = mutableListOf<IntRange>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            trimmed(text, start, end)?.let(out::add)
            start = end
            end = it.next()
        }
        return out
    }

    private fun trimmed(text: String, start: Int, end: Int): IntRange? {
        var s = start
        var e = end
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        return if (s < e) s until e else null
    }

    private fun hardSplit(text: String, start: Int, end: Int, maxChars: Int): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        var s = start
        while (end - s > maxChars) {
            val limit = s + maxChars
            val space = text.lastIndexOf(' ', limit)
            val cut = if (space > s + maxChars / 2) space else limit
            trimmed(text, s, cut)?.let { out += it.first to it.last + 1 }
            s = cut
            while (s < end && text[s].isWhitespace()) s++
        }
        trimmed(text, s, end)?.let { out += it.first to it.last + 1 }
        return out
    }

    const val DEFAULT_MAX_CHARS = 600
}
