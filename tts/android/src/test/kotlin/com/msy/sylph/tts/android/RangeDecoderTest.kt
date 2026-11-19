package com.msy.sylph.tts.android

import com.msy.sylph.tts.api.WordTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeDecoderTest {

    @Test
    fun documentedOrder() {
        // "Fog over" : (start, end, frame) at 24 kHz
        val raw = listOf(intArrayOf(0, 3, 0), intArrayOf(4, 8, 12_000))
        assertEquals(
            listOf(WordTiming(0, 3, 0), WordTiming(4, 8, 500)),
            decodeRanges(raw, textLength = 8, sampleRate = 24_000),
        )
    }

    @Test
    fun frameFirstOrderAsReportedByGoogleTts() {
        // Values captured from Google Speech Services on an API 35 emulator.
        val raw = listOf(intArrayOf(360, 0, 3), intArrayOf(2880, 4, 13), intArrayOf(323_250, 260, 267))
        assertEquals(
            listOf(WordTiming(0, 3, 15), WordTiming(4, 13, 120), WordTiming(260, 267, 13_468)),
            decodeRanges(raw, textLength = 267, sampleRate = 24_000),
        )
    }

    @Test
    fun inconsistentRangesGiveNothing() {
        val raw = listOf(intArrayOf(9_000, 8_000, 7_000))
        assertTrue(decodeRanges(raw, textLength = 10, sampleRate = 24_000).isEmpty())
    }
}
