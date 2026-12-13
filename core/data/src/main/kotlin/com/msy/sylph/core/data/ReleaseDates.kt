package com.msy.sylph.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.TemporalAccessor
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Chapter release dates as sources write them ("2024-01-15", "Jan 15, 2024", "3 days ago",
 * a Unix time …), read on a best-effort basis for the library's "Latest chapter" order.
 */
object ReleaseDates {
    private val relative = Regex("""(?i)^(\d+|an?|one)\s*(second|sec|minute|min|hour|hr|day|week|month|year)s?\s+ago$""")
    private val digits = Regex("""^\d{10}(\d{3})?$""")
    private val spaces = Regex("""\s+""")
    private val ordinal = Regex("""(?i)(\d)(st|nd|rd|th)\b""")

    private fun formatter(pattern: String): DateTimeFormatter =
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.ENGLISH)

    private val dateTimes = listOf(
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm",
        "MMM d, yyyy h:mm a", "MMMM d, yyyy h:mm a", "MMM d, yyyy HH:mm", "MMMM d, yyyy HH:mm",
        "dd/MM/yyyy HH:mm", "dd.MM.yyyy HH:mm",
    ).map(::formatter)

    private val dates = listOf(
        "MMMM d, yyyy", "MMM d, yyyy", "MMM. d, yyyy", "MMMM d yyyy", "MMM d yyyy",
        "d MMMM yyyy", "d MMM yyyy", "d MMMM, yyyy", "d MMM, yyyy",
        "yyyy/MM/dd", "yyyy.MM.dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd.MM.yyyy", "dd-MM-yyyy",
    ).map(::formatter)

    /** When the chapter came out, in milliseconds; null if [text] isn't a date this can read. */
    fun parse(text: String?, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long? {
        val t = text?.trim()?.replace(spaces, " ")?.replace(ordinal, "$1")?.takeIf { it.isNotEmpty() } ?: return null
        val millis = when {
            digits.matches(t) -> t.toLong().let { if (t.length == 10) it * 1000 else it }
            else -> relative(t, now) ?: absolute(t, zone)
        } ?: return null
        // Nothing before 1990, nor much in the future: a misread.
        return millis.takeIf { it in EARLIEST..(now + TimeUnit.DAYS.toMillis(2)) }
    }

    private fun relative(t: String, now: Long): Long? {
        when (t.lowercase()) {
            "just now", "now", "today" -> return now
            "yesterday" -> return now - TimeUnit.DAYS.toMillis(1)
        }
        val m = relative.find(t) ?: return null
        val n = m.groupValues[1].toLongOrNull() ?: 1L
        val unit = when (m.groupValues[2].lowercase()) {
            "second", "sec" -> 1_000L
            "minute", "min" -> 60_000L
            "hour", "hr" -> 3_600_000L
            "day" -> TimeUnit.DAYS.toMillis(1)
            "week" -> TimeUnit.DAYS.toMillis(7)
            "month" -> TimeUnit.DAYS.toMillis(30)
            else -> TimeUnit.DAYS.toMillis(365)
        }
        return now - n * unit
    }

    private fun absolute(t: String, zone: ZoneId): Long? {
        runCatching { return OffsetDateTime.parse(t).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(t).toEpochMilli() }
        runCatching { return ZonedDateTime.parse(t).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() }
        runCatching { return LocalDate.parse(t).atStartOfDay(zone).toInstant().toEpochMilli() }
        for (f in dateTimes) tryParse(t, f)?.let { return LocalDateTime.from(it).atZone(zone).toInstant().toEpochMilli() }
        for (f in dates) tryParse(t, f)?.let { return LocalDate.from(it).atStartOfDay(zone).toInstant().toEpochMilli() }
        return null
    }

    private fun tryParse(t: String, f: DateTimeFormatter): TemporalAccessor? = runCatching { f.parse(t) }.getOrNull()

    /**
     * The newest release date among [chapters]. Lists run oldest to newest or the other way,
     * so only both ends are read (a long list would take a while otherwise).
     */
    fun latest(chapters: List<OnlineChapter>, now: Long = System.currentTimeMillis()): Long? {
        val ends = if (chapters.size <= 2 * ENDS) chapters else chapters.take(ENDS) + chapters.takeLast(ENDS)
        return ends.mapNotNull { parse(it.releaseTime, now) }.maxOrNull()
    }

    private const val ENDS = 25

    /** 1990-01-01. */
    private const val EARLIEST = 631_152_000_000L
}
