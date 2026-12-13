package com.msy.sylph.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A word or phrase the speech engine should say differently. */
data class PronunciationEntry(
    val from: String,
    val to: String,
    val wholeWord: Boolean = true,
    val ignoreCase: Boolean = true,
)

/** Sound played shortly before the sleep timer pauses playback. */
enum class TimerSound(val label: String) {
    NONE("None"),
    BEEP("Beep"),
    NOTIFICATION("Notification sound"),
    CUSTOM("Choose a sound…"),
}

/** What sends the sleep timer back to its full length. */
enum class TimerEvent(val label: String, val summary: String) {
    RESUME("Resume", "Playing again after a pause"),
    SKIP("Skip", "Next or previous sentence"),
    START("Start listening", "From a page, a chapter or a bookmark"),
    CHAPTER("New chapter", "The next chapter starts by itself"),
    PAGE("Page turn", "Turning a page in the reader while listening"),
    SHAKE("Shake", "Shaking the phone while the timer counts down, or just after it stops"),
    ;

    companion object {
        val Defaults: Set<TimerEvent> = setOf(RESUME, SKIP, START, SHAKE)
    }
}

/** What the previous / next buttons of the media controls skip (notification, lock screen, headset). */
enum class SkipStep(val label: String, val summary: String) {
    SENTENCE("Sentence", "Back or on by one sentence"),
    PARAGRAPH("Paragraph", "To the start of this paragraph, or the next one"),
    CHAPTER("Chapter", "To the start of this chapter, or the next one"),
}

/** An extra button of the media controls, beside previous and next. */
enum class MediaButton(val label: String) {
    NONE("None"),
    TIMER_MINUS("Sleep timer −5 min"),
    TIMER_PLUS("Sleep timer +5 min"),
    TIMER("Sleep timer on / off"),
    SPEED("Speed"),
    PARAGRAPH_BACK("Previous paragraph"),
    PARAGRAPH_NEXT("Next paragraph"),
    CHAPTER_BACK("Previous chapter"),
    CHAPTER_NEXT("Next chapter"),
    BOOKMARK("Add a bookmark"),
    STOP("Stop"),
    ;

    companion object {
        /** The speeds the speed button steps through (the media controls have icons for these). */
        val Speeds = listOf(0.8f, 1f, 1.2f, 1.5f, 1.8f, 2f)

        /** The speed after [rate] (round to the first again after the fastest). */
        fun nextSpeed(rate: Float): Float = Speeds.firstOrNull { it > rate + 0.01f } ?: Speeds.first()
    }
}

/** What the progress bar of the media controls shows. Speech has no length of its own. */
enum class MediaProgress(val label: String, val summary: String) {
    TIMER("Sleep timer", "Counts down to sleep while a timer is set; shows the chapter otherwise"),
    CHAPTER("Chapter", "Time into the chapter and its length, estimated from the text"),
    HIDDEN("None", "No progress bar"),
}

/** How text is spoken. Read for every chunk, so changes apply within a few sentences. */
data class SpeechSettings(
    /** TTS engine package; null = the system default. */
    val enginePackage: String? = null,
    /** BCP-47 language; null = the engine's default. */
    val language: String? = null,
    /** Engine voice name; null = the default voice for [language]. */
    val voiceId: String? = null,
    val rate: Float = 1f,
    val pitch: Float = 1f,
    /** Pause (rather than lower the volume) while a notification sound plays. */
    val pauseOnNotification: Boolean = true,
    val dictionary: List<PronunciationEntry> = emptyList(),
    /** Warn with a sound 10 s before the sleep timer pauses. */
    val timerWarning: Boolean = true,
    val timerSound: TimerSound = TimerSound.BEEP,
    /** Ringtone URI for [TimerSound.CUSTOM]. */
    val timerSoundUri: String? = null,
    /**
     * Sleep timer length in seconds, applied every time speech starts or resumes;
     * [SleepTimer.OFF] or [SleepTimer.END_OF_CHAPTER].
     */
    val sleepTimerSeconds: Int = SleepTimer.OFF,
    /** On resume, start the paragraph again (rather than the sentence where it paused). */
    val resumeFromParagraph: Boolean = true,
    /** Events that restart the sleep timer; without [TimerEvent.RESUME] a pause keeps the time left. */
    val timerResetOn: Set<TimerEvent> = TimerEvent.Defaults,
    /** Lower the volume gradually during the sleep timer's last seconds. */
    val timerFadeOut: Boolean = true,
    /** Night timer: with no sleep timer chosen, speech between [bedtimeStart] and [bedtimeEnd] stops after [bedtimeSeconds]. */
    val bedtime: Boolean = false,
    /** Minutes after midnight. */
    val bedtimeStart: Int = 22 * 60,
    val bedtimeEnd: Int = 6 * 60,
    val bedtimeSeconds: Int = 30 * 60,
    /** What the media controls' previous / next buttons skip. */
    val skipStep: SkipStep = SkipStep.SENTENCE,
    /** Extra buttons of the media controls, left and right of previous / next. */
    val leftButton: MediaButton = MediaButton.TIMER_MINUS,
    val rightButton: MediaButton = MediaButton.TIMER_PLUS,
    /** What the media controls' progress bar shows. */
    val mediaProgress: MediaProgress = MediaProgress.TIMER,
    /** The sleep timer chosen last (not [SleepTimer.OFF]): what the timer button turns on. */
    val lastTimerSeconds: Int = 30 * 60,
) {
    companion object {
        val Rates = 0.5f..3f
        val Pitches = 0.5f..2f
    }
}

/** Sleep timer lengths, in seconds. */
object SleepTimer {
    const val OFF = 0
    const val END_OF_CHAPTER = -1

    /** Offered in the timer menus; any other length is a custom one. */
    val Presets = listOf(10 * 60, 20 * 60, 30 * 60, 45 * 60, 60 * 60, 90 * 60)

    /** Longest custom timer: 23 h 59 min 59 s. */
    const val MAX_SECONDS = 24 * 3600 - 1

    fun label(seconds: Int): String = when {
        seconds == OFF -> "Off"
        seconds == END_OF_CHAPTER -> "End of chapter"
        seconds == 1 -> "1 second"
        seconds < 60 -> "$seconds seconds"
        seconds % 3600 == 0 -> (seconds / 3600).let { if (it == 1) "1 hour" else "$it hours" }
        seconds % 60 == 0 && seconds <= 90 * 60 -> "${seconds / 60} minutes"
        else -> short(seconds)
    }

    /** "1 h 30 min", "2 min 30 s", "45 s". */
    fun short(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return listOfNotNull(
            h.takeIf { it > 0 }?.let { "$it h" },
            m.takeIf { it > 0 }?.let { "$it min" },
            s.takeIf { it > 0 }?.let { "$it s" },
        ).joinToString(" ").ifEmpty { "0 s" }
    }

    /** Time left as a clock: "1:05:09", or "5:09" under an hour. */
    fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Whether [minuteOfDay] is in the night window [start] until [end] (minutes after midnight; may cross midnight). */
    fun atNight(start: Int, end: Int, minuteOfDay: Int): Boolean = when {
        start == end -> false
        start < end -> minuteOfDay in start until end
        else -> minuteOfDay >= start || minuteOfDay < end
    }
}

/** [SpeechSettings] persisted in SharedPreferences ("speech"). */
class SpeechSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("speech", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<SpeechSettings> = _settings.asStateFlow()

    fun update(transform: (SpeechSettings) -> SpeechSettings) {
        val next = transform(_settings.value).let {
            it.copy(
                rate = it.rate.coerceIn(SpeechSettings.Rates),
                pitch = it.pitch.coerceIn(SpeechSettings.Pitches),
                lastTimerSeconds = if (it.sleepTimerSeconds != SleepTimer.OFF) it.sleepTimerSeconds else it.lastTimerSeconds,
            )
        }
        _settings.value = next
        prefs.edit()
            .putString("engine", next.enginePackage)
            .putString("language", next.language)
            .putString("voice", next.voiceId)
            .putFloat("rate", next.rate)
            .putFloat("pitch", next.pitch)
            .putBoolean("pauseOnNotification", next.pauseOnNotification)
            .putString("dictionary", encode(next.dictionary))
            .putBoolean("timerWarning", next.timerWarning)
            .putString("timerSound", next.timerSound.name)
            .putString("timerSoundUri", next.timerSoundUri)
            .putInt("sleepTimerSeconds", next.sleepTimerSeconds)
            .putBoolean("resumeFromParagraph", next.resumeFromParagraph)
            .putString("timerResetOn", next.timerResetOn.joinToString(",") { it.name })
            .putBoolean("timerFadeOut", next.timerFadeOut)
            .putBoolean("bedtime", next.bedtime)
            .putInt("bedtimeStart", next.bedtimeStart)
            .putInt("bedtimeEnd", next.bedtimeEnd)
            .putInt("bedtimeSeconds", next.bedtimeSeconds)
            .putString("skipStep", next.skipStep.name)
            .putString("leftButton", next.leftButton.name)
            .putString("rightButton", next.rightButton.name)
            .putString("mediaProgress", next.mediaProgress.name)
            .putInt("lastTimerSeconds", next.lastTimerSeconds)
            .apply()
    }

    private fun read(): SpeechSettings {
        val d = SpeechSettings()
        return SpeechSettings(
            enginePackage = prefs.getString("engine", null),
            language = prefs.getString("language", null),
            voiceId = prefs.getString("voice", null),
            rate = prefs.getFloat("rate", d.rate),
            pitch = prefs.getFloat("pitch", d.pitch),
            pauseOnNotification = prefs.getBoolean("pauseOnNotification", d.pauseOnNotification),
            dictionary = decode(prefs.getString("dictionary", null)),
            timerWarning = prefs.getBoolean("timerWarning", d.timerWarning),
            timerSound = prefs.getString("timerSound", null)
                ?.let { n -> TimerSound.entries.firstOrNull { it.name == n } } ?: d.timerSound,
            timerSoundUri = prefs.getString("timerSoundUri", null),
            sleepTimerSeconds = prefs.getInt("sleepTimerSeconds", d.sleepTimerSeconds),
            resumeFromParagraph = prefs.getBoolean("resumeFromParagraph", d.resumeFromParagraph),
            timerResetOn = prefs.getString("timerResetOn", null)?.let { names ->
                names.split(',').mapNotNull { n -> TimerEvent.entries.firstOrNull { it.name == n } }.toSet()
            } ?: d.timerResetOn,
            timerFadeOut = prefs.getBoolean("timerFadeOut", d.timerFadeOut),
            bedtime = prefs.getBoolean("bedtime", d.bedtime),
            bedtimeStart = prefs.getInt("bedtimeStart", d.bedtimeStart),
            bedtimeEnd = prefs.getInt("bedtimeEnd", d.bedtimeEnd),
            bedtimeSeconds = prefs.getInt("bedtimeSeconds", d.bedtimeSeconds),
            skipStep = enumPref("skipStep", d.skipStep),
            leftButton = enumPref("leftButton", d.leftButton),
            rightButton = enumPref("rightButton", d.rightButton),
            mediaProgress = enumPref("mediaProgress", d.mediaProgress),
            lastTimerSeconds = prefs.getInt("lastTimerSeconds", d.lastTimerSeconds),
        )
    }

    private inline fun <reified E : Enum<E>> enumPref(key: String, default: E): E =
        prefs.getString(key, null)?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

    private fun encode(list: List<PronunciationEntry>): String = JSONArray().apply {
        list.forEach {
            put(JSONObject().put("from", it.from).put("to", it.to).put("whole", it.wholeWord).put("ic", it.ignoreCase))
        }
    }.toString()

    private fun decode(json: String?): List<PronunciationEntry> = runCatching {
        val array = JSONArray(json ?: return emptyList())
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            PronunciationEntry(o.getString("from"), o.optString("to"), o.optBoolean("whole", true), o.optBoolean("ic", true))
        }
    }.getOrDefault(emptyList())
}

/**
 * Text after applying a pronunciation dictionary, with [map]: for each index of [text]
 * (and its end, so `map.size == text.length + 1`), the index in the original text.
 */
class Pronounced(val text: String, private val map: IntArray) {
    /** Original offset of [index] in [text]. */
    fun original(index: Int): Int = map[index.coerceIn(0, map.size - 1)]
}

object Pronunciation {
    /** Replaces dictionary words in [text]; earlier entries win when matches overlap. */
    fun apply(text: String, entries: List<PronunciationEntry>): Pronounced {
        val usable = entries.filter { it.from.isNotBlank() }
        if (usable.isEmpty()) return Pronounced(text, IntArray(text.length + 1) { it })

        // All matches, then keep non-overlapping ones (by position, earlier entry first).
        data class Hit(val start: Int, val end: Int, val to: String, val order: Int)
        val hits = usable.flatMapIndexed { order, e ->
            val pattern = Regex.escape(e.from).let { if (e.wholeWord) "(?<![\\p{L}\\p{N}])$it(?![\\p{L}\\p{N}])" else it }
            val options = if (e.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            Regex(pattern, options).findAll(text).map { Hit(it.range.first, it.range.last + 1, e.to, order) }.toList()
        }.sortedWith(compareBy({ it.start }, { it.order }))

        val out = StringBuilder()
        val map = ArrayList<Int>(text.length + 16)
        var pos = 0
        for (h in hits) {
            if (h.start < pos) continue
            for (i in pos until h.start) {
                out.append(text[i])
                map += i
            }
            // Every character of the replacement maps to the start of the original word.
            repeat(h.to.length) { map += h.start }
            out.append(h.to)
            pos = h.end
        }
        for (i in pos until text.length) {
            out.append(text[i])
            map += i
        }
        // The index after a replacement maps to whatever follows the original word, i.e.
        // its end, so a range (start, end) in the new text maps to the whole original word.
        map += text.length
        return Pronounced(out.toString(), map.toIntArray())
    }
}
