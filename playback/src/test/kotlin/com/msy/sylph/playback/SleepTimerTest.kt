package com.msy.sylph.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    @Test
    fun labelsPresetsAndCustomLengths() {
        assertEquals("Off", SleepTimer.label(SleepTimer.OFF))
        assertEquals("End of chapter", SleepTimer.label(SleepTimer.END_OF_CHAPTER))
        assertEquals("45 seconds", SleepTimer.label(45))
        assertEquals("10 minutes", SleepTimer.label(10 * 60))
        assertEquals("90 minutes", SleepTimer.label(90 * 60))
        assertEquals("1 hour", SleepTimer.label(3600))
        assertEquals("2 hours", SleepTimer.label(7200))
        assertEquals("1 h 40 min", SleepTimer.label(100 * 60))
        assertEquals("2 min 30 s", SleepTimer.label(150))
        assertEquals("1 h 5 min 9 s", SleepTimer.label(3909))
    }

    @Test
    fun shortLeavesOutZeroParts() {
        assertEquals("1 h 30 s", SleepTimer.short(3630))
        assertEquals("30 min", SleepTimer.short(1800))
        assertEquals("0 s", SleepTimer.short(0))
    }

    @Test
    fun clockShowsHoursOnlyWhenNeeded() {
        assertEquals("5:09", SleepTimer.clock(309_000))
        assertEquals("0:59", SleepTimer.clock(59_999))
        assertEquals("1:05:09", SleepTimer.clock(3_909_000))
        assertEquals("0:00", SleepTimer.clock(-5))
    }

    @Test
    fun nightWindowCrossesMidnight() {
        val start = 22 * 60
        val end = 6 * 60
        assertTrue(SleepTimer.atNight(start, end, 23 * 60))
        assertTrue(SleepTimer.atNight(start, end, 22 * 60))
        assertTrue(SleepTimer.atNight(start, end, 2 * 60))
        assertFalse(SleepTimer.atNight(start, end, 6 * 60))
        assertFalse(SleepTimer.atNight(start, end, 12 * 60))
    }

    @Test
    fun nightWindowWithinOneDay() {
        assertTrue(SleepTimer.atNight(13 * 60, 15 * 60, 14 * 60))
        assertFalse(SleepTimer.atNight(13 * 60, 15 * 60, 15 * 60))
        assertFalse(SleepTimer.atNight(13 * 60, 13 * 60, 13 * 60))
    }
}
