package com.msy.sylph.tts.android

import com.msy.sylph.tts.api.WordTiming

/**
 * Turns raw `onRangeStart` callbacks into [WordTiming]s.
 *
 * The documented argument order is `(start, end, frame)`, but some engines — Google Speech
 * Services among them — deliver `(frame, start, end)`. Each raw triple is tried in both
 * orders and the one where every range fits inside the text wins; if neither does, no
 * timings are returned and the caller estimates them instead.
 */
internal fun decodeRanges(raw: List<IntArray>, textLength: Int, sampleRate: Int): List<WordTiming> {
    if (raw.isEmpty() || sampleRate <= 0) return emptyList()

    fun valid(start: Int, end: Int) = start in 0..textLength && end in start..textLength

    val documented = raw.all { (start, end, _) -> valid(start, end) }
    val frameFirst = raw.all { (_, start, end) -> valid(start, end) }

    val decoded = when {
        documented && !frameFirst -> raw.map { (start, end, frame) -> Triple(start, end, frame) }
        frameFirst && !documented -> raw.map { (frame, start, end) -> Triple(start, end, frame) }
        // Both fit (very short texts): the frame column is the one that grows fastest.
        documented && frameFirst ->
            if (raw.maxOf { it[0] } > raw.maxOf { it[2] }) {
                raw.map { (frame, start, end) -> Triple(start, end, frame) }
            } else {
                raw.map { (start, end, frame) -> Triple(start, end, frame) }
            }
        else -> return emptyList()
    }
    return decoded
        .filter { (start, end, _) -> end > start }
        .map { (start, end, frame) -> WordTiming(start, end, frame * 1000L / sampleRate) }
        .sortedBy { it.startMs }
}
