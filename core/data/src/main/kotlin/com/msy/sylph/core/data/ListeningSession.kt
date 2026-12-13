package com.msy.sylph.core.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.widget.Toast
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.playback.AppCommand
import com.msy.sylph.playback.ListenController
import com.msy.sylph.playback.ListenHub
import com.msy.sylph.playback.ListenRequest
import com.msy.sylph.playback.ListenState
import com.msy.sylph.playback.SleepClock
import com.msy.sylph.playback.SleepTimer
import com.msy.sylph.playback.SpeechSettingsStore
import com.msy.sylph.playback.TimerEvent
import com.msy.sylph.playback.TimerSounds
import com.msy.sylph.playback.UserAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalTime

/**
 * App-wide listening: starts chapters, saves progress as speech advances, records
 * history, continues with the next chapter when one finishes, and runs the sleep timer.
 */
class ListeningSession(
    context: Context,
    private val repo: LibraryRepository,
    private val hub: ListenHub,
    private val speech: SpeechSettingsStore,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    /** How text is spoken (engine, voice, rate, dictionary …). */
    val speechSettings: SpeechSettingsStore get() = speech
    private val controller = ListenController(context, hub)

    private val _sleepTimer = MutableStateFlow<SleepTimerState?>(null)

    /** The sleep timer (counting, held at a pause, or ready), or null when off. */
    val sleepTimer: StateFlow<SleepTimerState?> = _sleepTimer.asStateFlow()

    /** Survives the process: what was playing, so a killed process can pick it up again. */
    private val prefs = context.applicationContext.getSharedPreferences("listening", Context.MODE_PRIVATE)
    private var markedPlaying: String? = null
    private var markedAt = 0L

    /** Resuming after the process was killed (see PlaybackHost.deferAudioFocus). */
    @Volatile
    var resumingAfterKill = false
    val state: StateFlow<ListenState> = hub.state

    /** Continue into the next chapter automatically. */
    var autoAdvance: Boolean = true

    private var blockCount = 1
    private var lastSaved: List<Any>? = null

    /** The chapter last asked to play; a completion only counts for this one. */
    private var requested: Pair<String, Int>? = null

    /** A start from the saved position is on its way (after a kill, or play with nothing loaded). */
    private var continuing = false

    /** Listening time: book being played and since when (for statistics). */
    private var playingBook: String? = null
    private var playingSince = 0L

    // Sleep timer: a countdown that runs while speech plays.
    private var timerJob: Job? = null
    private var endsAt = 0L

    /** Time left kept over a pause (a call, or when resuming is not a reset event). */
    private var heldMs: Long? = null

    /** A one-off countdown started with the notification's +5 while no timer is chosen. */
    private var extraSeconds = 0

    /** The night timer was turned off with the media controls' timer button, until listening stops. */
    private var nightOff = false

    /** What the countdown counts down from: the timer's length, or more after a +5. */
    private var fullMs = 0L

    /** When the chapter being played was started (elapsedRealtime), for "previous chapter". */
    private var chapterStartedAt = 0L
    private var volumeLowered = false
    private var shake: ShakeDetector? = null

    /** Until then (elapsedRealtime) a shake plays on after the timer stopped speech. */
    private var shakeToResumeUntil = 0L

    init {
        scope.launch {
            state.collect { st ->
                trackTime(st)
                rememberPlaying(st)
                followTimer(st)
                if (st.entry == null && st.status == PlaybackStatus.STOPPED) requested = null
            }
        }
        scope.launch {
            hub.userActions.collect { action ->
                val event = if (action == UserAction.RESUME) TimerEvent.RESUME else TimerEvent.SKIP
                if (resetsOn(event)) resetCountdown()
            }
        }
        scope.launch { hub.continueRequests.collect { continueListening() } }
        scope.launch { hub.timerAdjustments.collect { adjustTimer(it) } }
        scope.launch { hub.commands.collect(::onCommand) }
        // The book being listened to is deleted: stop before its rows are gone.
        scope.launch {
            repo.deletions.collect { key -> if (state.value.entry?.key == key || requested?.first == key) stop() }
        }
        scope.launch { _sleepTimer.map(::clockFor).distinctUntilChanged().collect { hub.sleepClock.value = it } }
        scope.launch { speech.settings.map { it.sleepTimerSeconds }.distinctUntilChanged().drop(1).collect { applyTimer(it) } }
        scope.launch {
            speech.settings.map { TimerEvent.SHAKE in it.timerResetOn }.distinctUntilChanged().drop(1).collect { watchShake(timerJob != null) }
        }
        scope.launch {
            speech.settings.map { listOf(it.bedtime, it.bedtimeStart, it.bedtimeEnd, it.bedtimeSeconds) }
                .distinctUntilChanged().drop(1).collect { applyBedtime() }
        }
        scope.launch { _sleepTimer.map(::noteFor).distinctUntilChanged().collect { hub.notificationNote.value = it } }
        showIdle()
        scope.launch {
            // Flush listening time now and then, so a killed process loses at most a minute.
            // The night timer also starts here when the night begins during listening.
            while (true) {
                delay(60_000)
                flushTime(restart = true)
                if (timerJob == null) {
                    if (isPlaying && countdownLength > 0) startCountdown(countdownLength * 1000L) else showIdle()
                }
            }
        }
        scope.launch {
            state.collect { st ->
                val entry = st.entry ?: return@collect
                val pos = st.position ?: return@collect
                when (pos.status) {
                    PlaybackStatus.PLAYING, PlaybackStatus.PAUSED -> {
                        val key = listOf(entry.key, st.installmentIndex, pos.blockIndex, st.chunkStart)
                        if (key != lastSaved) {
                            lastSaved = key
                            safely("save progress") {
                                repo.saveProgress(
                                    entry.key, st.installmentIndex, pos.blockIndex, st.chunkStart.coerceAtLeast(0),
                                    pos.blockIndex.toFloat() / blockCount,
                                )
                            }
                        }
                    }
                    PlaybackStatus.COMPLETED -> {
                        val done = entry.key to st.installmentIndex
                        // Ignore stale COMPLETED states of an earlier chapter (e.g. while the
                        // next one is loading) so a chapter is never started twice.
                        if (requested == done) {
                            requested = null
                            safely("finish the chapter") { chapterFinished(entry.key, st.installmentIndex, pos.blockIndex) }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /**
     * Starts reading [chapterIndex] aloud from [startBlock]/[startChar]. [timerEvent] is what
     * this start counts as for the sleep timer (null: nothing).
     */
    suspend fun play(
        bookKey: String,
        chapterIndex: Int,
        startBlock: Int = 0,
        startChar: Int = 0,
        timerEvent: TimerEvent? = TimerEvent.START,
    ): Result<Unit> =
        runCatching {
            if (timerEvent != null && resetsOn(timerEvent)) resetCountdown()
            val book = repo.open(bookKey).getOrThrow()
            val chapter = repo.chapter(bookKey, chapterIndex).getOrThrow()
            blockCount = chapter.content.blocks.size.coerceAtLeast(1)
            requested = bookKey to chapterIndex
            chapterStartedAt = SystemClock.elapsedRealtime()
            controller.play(
                ListenRequest(
                    entry = repo.withLibraryInfo(book.entry),
                    installment = chapter.installment,
                    installmentIndex = chapterIndex,
                    content = chapter.content,
                    startBlock = startBlock,
                    startChar = startChar,
                ),
            )
            repo.recordVisit(bookKey, chapterIndex, chapter.installment.title, VisitMode.LISTEN)
        }

    /** A chapter was spoken to its end: mark it read, then go on, stop for the sleep timer, or finish. */
    private suspend fun chapterFinished(key: String, index: Int, block: Int) {
        repo.setChapterRead(key, index, read = true)
        val count = repo.open(key).getOrNull()?.installments?.size
        val next = index + 1
        when {
            count == null -> {
                Log.w(TAG, "cannot open $key to go on after chapter $index")
                endOfListening()
            }
            timerSeconds == SleepTimer.END_OF_CHAPTER -> {
                // Sleep timer "end of chapter": stop here; play goes on with the next chapter.
                playWarning()
                if (next < count) repo.saveProgress(key, next, 0, 0, 0f)
                endOfListening()
            }
            autoAdvance && next < count -> advance(key, next, count)
            else -> {
                repo.saveProgress(key, index, block, 0, 1f)
                endOfListening() // finished the book
            }
        }
    }

    /** Plays chapter [from], skipping chapters that cannot be read (a broken file inside the EPUB). */
    private suspend fun advance(key: String, from: Int, count: Int) {
        for (i in from until minOf(count, from + MAX_SKIPPED_CHAPTERS)) {
            val result = play(key, i, timerEvent = TimerEvent.CHAPTER)
            if (result.isSuccess) return
            val e = result.exceptionOrNull()
            if (e is kotlinx.coroutines.CancellationException) throw e
            // An online novel's chapter that can't be fetched now (no network, the site said
            // no) isn't broken: stop at it, to go on from there later, instead of skipping it.
            if (repo.isOnline(key)) {
                Log.w(TAG, "chapter $i of $key cannot be fetched; stopping there", e)
                safely("save the position") { repo.saveProgress(key, i, 0, 0, 0f) }
                endOfListening()
                Toast.makeText(appContext, "Listening stopped: the next chapter couldn't be fetched (${e?.message ?: "no connection"})", Toast.LENGTH_LONG).show()
                return
            }
            Log.w(TAG, "chapter $i of $key cannot be read; skipping it", e)
        }
        endOfListening()
    }

    /** Nothing more plays: the book will not resume by itself, and the timer stops counting. */
    private fun endOfListening() {
        hub.markEnded()
        clearPlayingMark()
        stopCountdown()
        heldMs = null
        extraSeconds = 0
        showIdle()
    }

    /**
     * Play pressed with nothing to resume (the chapter ended without going on, or speech was
     * stopped, or the process is new): continue the last book from its saved position.
     */
    private fun continueListening() {
        if (continuing || requested != null) return
        val st = state.value
        val key = st.entry?.key ?: prefs.getString(KEY_LAST_BOOK, null) ?: return
        continuing = true
        scope.launch {
            try {
                val p = repo.progress(key)
                when {
                    p == null -> play(key, st.installmentIndex.coerceAtLeast(0), timerEvent = null)
                    // The book was finished: its last chapter again.
                    p.chapterFraction >= 1f && p.chapterIndex == st.installmentIndex -> play(key, p.chapterIndex, timerEvent = null)
                    else -> play(key, p.chapterIndex, p.blockIndex, p.charOffset, timerEvent = null)
                }.onFailure { Log.w(TAG, "cannot continue $key", it) }
            } finally {
                continuing = false
            }
        }
    }

    /**
     * Records whether a book is playing. Only a deliberate pause or stop clears it; when the
     * process dies while playing (or during a call) the mark stays, and [resumeIfInterrupted]
     * continues.
     */
    private fun rememberPlaying(st: ListenState) {
        val key = st.entry?.key ?: return
        when (st.status) {
            PlaybackStatus.PLAYING -> {
                val now = System.currentTimeMillis()
                // Refresh at most every few seconds; the time bounds how old a resume may be.
                if (markedPlaying != key || now - markedAt > 5_000) {
                    markedPlaying = key
                    markedAt = now
                    prefs.edit().putString(KEY_BOOK, key).putLong(KEY_AT, now).putString(KEY_LAST_BOOK, key).apply()
                }
            }
            // A pause is deliberate unless a call caused it. STOPPED/BUFFERING occur while a
            // chapter loads.
            PlaybackStatus.PAUSED -> if (!st.interrupted) clearPlayingMark()
            else -> Unit
        }
    }

    private fun clearPlayingMark() {
        if (markedPlaying == null && !prefs.contains(KEY_BOOK)) return
        markedPlaying = null
        prefs.edit().remove(KEY_BOOK).apply()
    }

    /**
     * Called when the playback service is (re)created. If the previous process was killed
     * while a book was playing, continue it from its saved position.
     */
    fun resumeIfInterrupted() {
        val key = prefs.getString(KEY_BOOK, null) ?: return
        val at = prefs.getLong(KEY_AT, 0L)
        // Something is already starting or playing.
        if (requested != null || hub.state.value.entry != null || continuing) return
        if (System.currentTimeMillis() - at > RESUME_WINDOW) {
            prefs.edit().remove(KEY_BOOK).apply()
            return
        }
        resumingAfterKill = true
        continuing = true
        scope.launch {
            try {
                val t0 = android.os.SystemClock.elapsedRealtime()
                val p = repo.progress(key)
                if (p == null || requested != null || hub.state.value.entry != null) {
                    resumingAfterKill = false
                    return@launch
                }
                play(key, p.chapterIndex, p.blockIndex, p.charOffset, timerEvent = null).onFailure { resumingAfterKill = false }
                Log.i("SylphSpeech", "resume: chapter loaded and requested after ${android.os.SystemClock.elapsedRealtime() - t0} ms")
            } finally {
                continuing = false
            }
        }
    }

    private fun trackTime(st: ListenState) {
        val key = st.entry?.key.takeIf { st.status == PlaybackStatus.PLAYING }
        if (key == playingBook) return
        flushTime(restart = false)
        playingBook = key
        playingSince = System.currentTimeMillis()
    }

    private fun flushTime(restart: Boolean) {
        val key = playingBook ?: return
        val now = System.currentTimeMillis()
        val millis = now - playingSince
        playingSince = now
        if (!restart) playingBook = null
        scope.launch { safely("record listening time") { repo.addTime(key, VisitMode.LISTEN, millis) } }
    }

    // ---- Sleep timer ----------------------------------------------------------------------

    /** Chooses the sleep timer (seconds, or [SleepTimer.OFF] / [SleepTimer.END_OF_CHAPTER]); it is kept for next time. */
    fun setSleepTimer(seconds: Int) {
        speech.update { it.copy(sleepTimerSeconds = seconds) }
        applyTimer(seconds)
    }

    fun cancelSleepTimer() = setSleepTimer(SleepTimer.OFF)

    /** A page was turned by hand in the reader: restarts the timer if that is a reset event. */
    fun onPageTurned() {
        if (isPlaying && resetsOn(TimerEvent.PAGE)) resetCountdown()
    }

    private val timerSeconds: Int get() = speech.settings.value.sleepTimerSeconds

    /**
     * What the countdown starts from: the chosen timer, else a one-off one from the
     * notification, else the night timer.
     */
    private val countdownLength: Int
        get() = when {
            timerSeconds > 0 -> timerSeconds
            extraSeconds > 0 -> extraSeconds
            nightTimer -> speech.settings.value.bedtimeSeconds
            else -> 0
        }

    /** The night timer applies now: it is on, no timer is chosen, and it is night. */
    private val nightTimer: Boolean
        get() {
            val s = speech.settings.value
            if (!s.bedtime || nightOff || s.sleepTimerSeconds != SleepTimer.OFF || s.bedtimeSeconds <= 0) return false
            val now = LocalTime.now()
            return SleepTimer.atNight(s.bedtimeStart, s.bedtimeEnd, now.hour * 60 + now.minute)
        }

    /** The countdown comes from the night timer (not from a chosen or one-off timer). */
    private val fromNightTimer: Boolean get() = timerSeconds == SleepTimer.OFF && extraSeconds == 0 && nightTimer

    /** The night timer's settings changed: start, change or drop its countdown. */
    private fun applyBedtime() {
        if (timerSeconds != SleepTimer.OFF || extraSeconds > 0) return
        heldMs = null
        stopCountdown()
        if (countdownLength > 0 && isPlaying) startCountdown(countdownLength * 1000L) else showIdle()
    }

    private fun resetsOn(event: TimerEvent): Boolean = event in speech.settings.value.timerResetOn

    private val isPlaying: Boolean
        get() = state.value.status == PlaybackStatus.PLAYING || state.value.status == PlaybackStatus.BUFFERING

    /** The timer setting changed: count down from the start if speech is playing. */
    private fun applyTimer(seconds: Int) {
        extraSeconds = 0
        heldMs = null
        stopCountdown()
        if (seconds > 0 && isPlaying) startCountdown(seconds * 1000L) else showIdle()
    }

    /** Counts down while speech plays; a pause stops it, keeping the time left when it should. */
    private fun followTimer(st: ListenState) {
        when (st.status) {
            PlaybackStatus.PLAYING -> {
                shakeToResumeUntil = 0L
                if (timerJob == null && countdownLength > 0) startCountdown(heldMs ?: (countdownLength * 1000L))
            }
            PlaybackStatus.PAUSED -> if (timerJob != null) {
                val left = (endsAt - System.currentTimeMillis()).coerceAtLeast(MIN_LEFT_MS)
                stopCountdown()
                // A call or a notification is no reason to start over; nor is any pause when
                // resuming is not one of the reset events.
                heldMs = if (st.interrupted || !resetsOn(TimerEvent.RESUME)) left else null
                showIdle()
            }
            PlaybackStatus.STOPPED -> if (st.entry == null) {
                stopCountdown()
                heldMs = null
                extraSeconds = 0
                nightOff = false
                showIdle()
            }
            else -> Unit
        }
    }

    private fun startCountdown(ms: Long) {
        stopCountdown()
        heldMs = null
        val length = countdownLength
        endsAt = System.currentTimeMillis() + ms
        val night = fromNightTimer
        fullMs = maxOf(length * 1000L, ms)
        _sleepTimer.value = SleepTimerState(length, endsAt, ms, timerSeconds, night, fullMs)
        watchShake(true)
        timerJob = scope.launch {
            controller.connect()
            var warned = false
            while (true) {
                val left = endsAt - System.currentTimeMillis()
                if (left <= 0) break
                _sleepTimer.value = SleepTimerState(length, endsAt, left, timerSeconds, night, fullMs)
                if (!warned && left <= WARNING_BEFORE_MS) {
                    warned = true
                    playWarning()
                }
                val fading = speech.settings.value.timerFadeOut && left <= FADE_MS
                if (fading) {
                    volumeLowered = true
                    controller.setVolume((left.toFloat() / FADE_MS).coerceIn(MIN_VOLUME, 1f))
                }
                delay(if (fading) FADE_STEP_MS else (left % 1_000).coerceIn(50, 1_000))
            }
            timerJob = null
            extraSeconds = 0
            showIdle()
            controller.pause()
            if (resetsOn(TimerEvent.SHAKE)) {
                // Still awake? A shake soon after the stop plays on.
                shakeToResumeUntil = SystemClock.elapsedRealtime() + SHAKE_TO_RESUME_MS
                scope.launch {
                    delay(SHAKE_TO_RESUME_MS)
                    if (timerJob == null) watchShake(false)
                }
            } else {
                watchShake(false)
            }
            if (volumeLowered) {
                delay(VOLUME_RESTORE_DELAY_MS) // once the pause has taken effect
                volumeLowered = false
                controller.setVolume(1f)
            }
        }
    }

    private fun stopCountdown() {
        timerJob?.cancel()
        timerJob = null
        watchShake(false)
        if (volumeLowered) {
            volumeLowered = false
            withController { it.setVolume(1f) }
        }
    }

    /** A reset event: back to the full length. */
    private fun resetCountdown() {
        heldMs = null
        if (timerJob != null && countdownLength > 0) startCountdown(countdownLength * 1000L) else showIdle()
    }

    /** The notification's -5 / +5 minutes: changes the time left; +5 with no timer starts one. */
    private fun adjustTimer(deltaMs: Long) {
        val held = heldMs
        when {
            timerJob != null -> startCountdown((endsAt - System.currentTimeMillis() + deltaMs).coerceAtLeast(MIN_LEFT_MS))
            held != null -> {
                heldMs = (held + deltaMs).coerceAtLeast(MIN_LEFT_MS)
                showIdle()
            }
            countdownLength > 0 -> {
                val left = (countdownLength * 1000L + deltaMs).coerceAtLeast(MIN_LEFT_MS)
                if (isPlaying) {
                    startCountdown(left)
                } else {
                    heldMs = left
                    showIdle()
                }
            }
            deltaMs > 0 -> {
                extraSeconds = (deltaMs / 1000).toInt()
                if (isPlaying) startCountdown(deltaMs) else showIdle()
            }
        }
    }

    /** Not counting down: the full length, the time kept from a pause, or "end of chapter". */
    private fun showIdle() {
        val length = countdownLength
        _sleepTimer.value = when {
            length > 0 -> SleepTimerState(
                length,
                endsAt = null,
                remainingMs = heldMs ?: (length * 1000L),
                setting = timerSeconds,
                night = fromNightTimer,
                // A held time keeps the bar where it was; otherwise it starts again full.
                fullMs = if (heldMs != null) maxOf(length * 1000L, fullMs, heldMs ?: 0L) else length * 1000L,
            )
            timerSeconds == SleepTimer.END_OF_CHAPTER -> SleepTimerState(SleepTimer.END_OF_CHAPTER, endsAt = null, remainingMs = null)
            else -> null
        }
    }

    /** Shaking the phone restarts the countdown (while one runs, if chosen). */
    private fun watchShake(on: Boolean) {
        if (on && resetsOn(TimerEvent.SHAKE)) {
            if (shake == null) shake = ShakeDetector(appContext, ::onShake).takeIf { it.start() }
        } else {
            shake?.stop()
            shake = null
        }
    }

    private fun onShake() {
        when {
            timerJob != null -> {
                resetCountdown()
                buzz()
            }
            // The timer just stopped speech: play on (the countdown starts again in full).
            SystemClock.elapsedRealtime() < shakeToResumeUntil && state.value.status == PlaybackStatus.PAUSED -> {
                shakeToResumeUntil = 0L
                buzz()
                withController { it.resume() }
            }
        }
    }

    /** A short vibration: the shake was noticed. */
    @SuppressLint("MissingPermission") // VIBRATE is declared in the app's manifest.
    private fun buzz() {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Vibrator::class.java)
        }
        runCatching { vibrator?.vibrate(VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    /** The sleep timer as the media controls' progress bar shows it. */
    private fun clockFor(t: SleepTimerState?): SleepClock? = when {
        t == null -> null
        t.seconds == SleepTimer.END_OF_CHAPTER -> SleepClock(0, null, 0, endOfChapter = true)
        else -> SleepClock(
            lengthMs = maxOf(t.fullMs, t.seconds * 1000L),
            endsAt = t.endsAt,
            // Only while held: a running clock is fixed by its end, so it changes rarely.
            leftMs = if (t.endsAt == null) t.remainingMs ?: 0L else 0L,
        )
    }

    /** A button of the media controls that the app carries out. */
    private fun onCommand(command: AppCommand) {
        when (command) {
            AppCommand.NEXT_CHAPTER -> skipChapter(+1)
            AppCommand.PREVIOUS_CHAPTER -> skipChapter(-1)
            AppCommand.BOOKMARK -> bookmarkHere()
            AppCommand.STOP -> stop()
            AppCommand.TOGGLE_TIMER -> toggleTimer()
        }
    }

    /**
     * Next chapter, or back: to the start of this chapter, or to the one before when this one
     * started only moments ago.
     */
    private fun skipChapter(by: Int) {
        val st = state.value
        val key = st.entry?.key ?: return
        val current = st.installmentIndex
        scope.launch {
            val count = repo.open(key).getOrNull()?.installments?.size ?: return@launch
            val justStarted = SystemClock.elapsedRealtime() - chapterStartedAt < CHAPTER_RESTART_MS
            val target = when {
                by > 0 -> current + 1
                justStarted || st.ended -> current - 1
                else -> current
            }
            if (target !in 0 until count) return@launch
            play(key, target, timerEvent = null).onFailure { Log.w(TAG, "cannot skip to chapter $target of $key", it) }
        }
    }

    /** Bookmarks the sentence being spoken (the media controls' bookmark button). */
    private fun bookmarkHere() {
        val st = state.value
        val key = st.entry?.key ?: return
        val pos = st.position ?: return
        scope.launch {
            val snippet = st.currentText?.trim()?.replace(Regex("\\s+"), " ")?.take(BOOKMARK_SNIPPET).orEmpty()
            val added = safely("add a bookmark") {
                repo.addBookmark(key, st.installmentIndex, pos.blockIndex, st.chunkStart.coerceAtLeast(0), snippet, note = "")
            }
            if (added) buzz()
            Toast.makeText(appContext, if (added) "Bookmark added" else "Couldn't add the bookmark", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * The media controls' timer button: turns the timer (or tonight's night timer) off, or
     * turns on the one chosen last.
     */
    private fun toggleTimer() {
        if (_sleepTimer.value != null) {
            if (fromNightTimer) nightOff = true
            extraSeconds = 0
            setSleepTimer(SleepTimer.OFF)
        } else {
            nightOff = false
            setSleepTimer(speech.settings.value.lastTimerSeconds.takeIf { it != SleepTimer.OFF } ?: DEFAULT_TIMER_SECONDS)
        }
    }

    private fun noteFor(t: SleepTimerState?): String? = when {
        t == null -> null
        t.seconds == SleepTimer.END_OF_CHAPTER -> "Sleep at end of chapter"
        t.endsAt == null -> {
            val left = t.remainingMs ?: 0L
            if (left < t.seconds * 1000L) "Sleep timer paused, ${timeLeft(left)} left" else "Sleep timer ${SleepTimer.label(t.seconds)}"
        }
        else -> "Sleep in ${timeLeft(t.remainingMs ?: 0L)}"
    }

    private fun timeLeft(ms: Long): String {
        val minutes = (ms + 59_999) / 60_000
        return when {
            ms < 60_000 -> "${((ms + 9_999) / 10_000) * 10} s"
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0L -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
    }

    private fun playWarning() {
        val s = speech.settings.value
        if (s.timerWarning) TimerSounds.play(appContext, s.timerSound, s.timerSoundUri)
    }

    fun togglePause() = withController { it.togglePause() }
    fun next() = withController { it.next() }
    fun previous() = withController { it.previous() }
    fun stop() {
        stopCountdown()
        shakeToResumeUntil = 0L
        heldMs = null
        extraSeconds = 0
        nightOff = false
        showIdle()
        clearPlayingMark()
        requested = null
        withController { it.stop() }
    }

    private companion object {
        const val TAG = "SylphListening"
        const val KEY_BOOK = "playingBook"
        const val KEY_AT = "playingAt"

        /** The book listened to last, continued by a play button when nothing is loaded. */
        const val KEY_LAST_BOOK = "lastBook"

        /** Only resume a book that was playing within this long before the process died. */
        const val RESUME_WINDOW = 10 * 60 * 1000L

        /** Unreadable chapters skipped in a row before giving up. */
        const val MAX_SKIPPED_CHAPTERS = 5

        /** The warning sound plays this long before the sleep timer pauses. */
        const val WARNING_BEFORE_MS = 10_000L

        /** The volume fades out over the timer's last seconds (to [MIN_VOLUME]). */
        const val FADE_MS = 15_000L
        const val FADE_STEP_MS = 200L
        const val MIN_VOLUME = 0.05f
        const val VOLUME_RESTORE_DELAY_MS = 800L

        /** The notification's -5 never leaves less than this. */
        const val MIN_LEFT_MS = 30_000L

        /** After the timer stops speech, a shake within this long plays on. */
        const val SHAKE_TO_RESUME_MS = 30_000L

        /** "Previous chapter" this soon after a chapter started goes to the one before. */
        const val CHAPTER_RESTART_MS = 10_000L
        const val BOOKMARK_SNIPPET = 200

        /** What the timer button turns on when no timer was ever chosen. */
        const val DEFAULT_TIMER_SECONDS = 30 * 60
    }

    /**
     * Runs a database write that must not take the app down (e.g. a book deleted meanwhile, whose
     * progress can no longer be saved); returns whether it worked.
     */
    private suspend fun safely(what: String, block: suspend () -> Unit): Boolean =
        try {
            block()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "cannot $what", e)
            false
        }

    private fun withController(action: (ListenController) -> Unit) {
        scope.launch {
            controller.connect()
            action(controller)
        }
    }
}

/**
 * The sleep timer: [seconds] is its length (or [SleepTimer.END_OF_CHAPTER]); [endsAt] is set
 * while counting down; [remainingMs] is the time left (also while held at a pause), null for
 * "end of chapter"; [setting] is the length chosen in the settings (0 when the countdown is a
 * one-off one from the notification, or the night timer: then [night]).
 */
data class SleepTimerState(
    val seconds: Int,
    val endsAt: Long?,
    val remainingMs: Long?,
    val setting: Int = seconds,
    val night: Boolean = false,
    /** What the countdown counts down from: [seconds], or more after a +5 (for progress bars). */
    val fullMs: Long = seconds * 1000L,
) {
    val running: Boolean get() = endsAt != null
}
