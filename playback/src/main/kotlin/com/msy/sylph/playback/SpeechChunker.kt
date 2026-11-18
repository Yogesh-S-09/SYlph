package com.msy.sylph.playback

import com.msy.sylph.core.model.TextBlock
import java.text.BreakIterator
import java.util.Locale

/** One synthesised audio file's worth of text, addressed by block and first sentence. */
data class SpeechChunk(
    val blockIndex: Int,
    val sentenceIndex: Int,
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
            if (block.text.length <= maxChars) {
                out += SpeechChunk(block.index, 0, block.text)
                continue
            }
            val sentences = sentences(block.text, locale)
            var start = 0
            val group = StringBuilder()
            sentences.forEachIndexed { i, sentence ->
                if (group.isNotEmpty() && group.length + 1 + sentence.length > maxChars) {
                    out += SpeechChunk(block.index, start, group.toString())
                    group.clear()
                    start = i
                }
                if (sentence.length > maxChars) {
                    // A single run-on sentence: cut at word boundaries.
                    hardSplit(sentence, maxChars).forEach { out += SpeechChunk(block.index, i, it) }
                    start = i + 1
                } else {
                    if (group.isNotEmpty()) group.append(' ')
                    group.append(sentence)
                }
            }
            if (group.isNotEmpty()) out += SpeechChunk(block.index, start, group.toString())
        }
        return out
    }

    internal fun sentences(text: String, locale: Locale): List<String> {
        val it = BreakIterator.getSentenceInstance(locale)
        it.setText(text)
        val out = mutableListOf<String>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            text.substring(start, end).trim().takeIf { s -> s.isNotEmpty() }?.let(out::add)
            start = end
            end = it.next()
        }
        return out
    }

    private fun hardSplit(text: String, maxChars: Int): List<String> {
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > maxChars) {
            val cut = rest.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    const val DEFAULT_MAX_CHARS = 600
}
