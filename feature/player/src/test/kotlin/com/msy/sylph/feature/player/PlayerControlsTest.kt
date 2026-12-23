package com.msy.sylph.feature.player

import com.msy.sylph.core.model.VideoChapter
import com.msy.sylph.core.model.VideoChapter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerControlsTest {
    // A source that marks only the opening and the ending of a 24-minute episode.
    private val marked = listOf(
        VideoChapter(90_000, 180_000, "Opening", Kind.OPENING),
        VideoChapter(1_320_000, 1_410_000, "Ending", Kind.ENDING),
    )

    @Test
    fun theBarIsSplitWhereChaptersStartAndEnd() {
        assertEquals(listOf(90_000L, 180_000L, 1_320_000L, 1_410_000L), chapterCuts(marked, 1_440_000))
        // Nothing outside the video, nothing at its very start.
        assertEquals(listOf(600_000L), chapterCuts(listOf(VideoChapter(0, null, "A"), VideoChapter(600_000, null, "B"), VideoChapter(9_000_000, null, "C")), 1_200_000))
        assertEquals(emptyList<Long>(), chapterCuts(marked, 0))
    }

    @Test
    fun theChapterPlayingNow() {
        assertEquals(-1, chapterAt(marked, 10_000))
        assertEquals(0, chapterAt(marked, 120_000))
        // Past the opening's end, before the ending: no marked part.
        assertEquals(-1, chapterAt(marked, 600_000))
        assertEquals(1, chapterAt(marked, 1_400_000))

        val parts = listOf(VideoChapter(0, null, "Intro"), VideoChapter(60_000, null, "Part A"))
        assertEquals(1, chapterAt(parts, 61_000))
        assertEquals(60_000L, chapterEnd(parts, 0, 1_000_000))
        assertEquals(1_000_000L, chapterEnd(parts, 1, 1_000_000))
        assertEquals(180_000L, chapterEnd(marked, 0, 1_440_000))
        assertNull(chapterEnd(parts, 1, 0))
    }

    @Test
    fun timesAndSpeeds() {
        assertEquals("0:00", formatTime(-5))
        assertEquals("1:25", formatTime(85_400))
        assertEquals("1:02:03", formatTime(3_723_000))
        assertEquals("2×", speedText(2f))
        assertEquals("1.25×", speedText(1.25f))
    }

    @Test
    fun iconsParse() {
        // Every path is read when the object is first used: a typo would fail here, not on screen.
        listOf(PlayerIcons.Subtitles, PlayerIcons.Audio, PlayerIcons.Quality, PlayerIcons.Speed, PlayerIcons.Lock, PlayerIcons.LockOpen,
            PlayerIcons.Aspect, PlayerIcons.Rotate, PlayerIcons.Rewind, PlayerIcons.Forward, PlayerIcons.PictureInPicture,
            PlayerIcons.Brightness, PlayerIcons.Volume, PlayerIcons.VolumeOff, PlayerIcons.Chapters).forEach { assertEquals(24f, it.viewportWidth) }
    }
}
