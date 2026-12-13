package com.msy.sylph.playback

import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.core.model.playback.ReadingPlaybackState
import com.msy.sylph.tts.api.FileTtsEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/** "Read this chapter aloud, starting at [startBlock] / [startChar]." */
data class ListenRequest(
    val entry: Entry,
    val installment: Installment,
    /** Position of [installment] in the book's reading order. */
    val installmentIndex: Int,
    val content: InstallmentContent.Text,
    val startBlock: Int = 0,
    /** Character offset within [startBlock]; speech starts at the chunk containing it. */
    val startChar: Int = 0,
    val voiceId: String? = null,
    val rate: Float = 1f,
    val pitch: Float = 1f,
)

/**
 * What the UI shows about listening. [position] is the shared [ReadingPlaybackState];
 * the ranges are character offsets in `blocks[position.blockIndex].text` (-1 = none).
 */
data class ListenState(
    val entry: Entry? = null,
    val installment: Installment? = null,
    val installmentIndex: Int = -1,
    val position: ReadingPlaybackState? = null,
    /** Text of the chunk being spoken. */
    val currentText: String? = null,
    val chunkStart: Int = -1,
    val chunkEnd: Int = -1,
    val wordStart: Int = -1,
    val wordEnd: Int = -1,
    val synthesized: Int = 0,
    val totalChunks: Int = 0,
    val error: String? = null,
    /** Paused by a call or another app's sound; continues by itself afterwards. */
    val interrupted: Boolean = false,
    /**
     * The chapter was spoken to its end and nothing follows it (the end of the book, or the
     * sleep timer stopped at the end of the chapter). Play continues from the saved position.
     */
    val ended: Boolean = false,
) {
    val status: PlaybackStatus get() = position?.status ?: PlaybackStatus.STOPPED
    val isActive: Boolean get() = entry != null && status != PlaybackStatus.STOPPED

    /** Speaking, paused or loading a chapter: active and not [ended]. */
    val isListening: Boolean get() = isActive && !ended
}

/** A transport button pressed by the user. */
enum class UserAction { RESUME, SKIP }

/** Media-control buttons the app carries out: it knows the book, its chapters and bookmarks. */
enum class AppCommand { PREVIOUS_CHAPTER, NEXT_CHAPTER, BOOKMARK, STOP, TOGGLE_TIMER }

/**
 * The sleep timer as the media controls' progress bar shows it: [lengthMs] in all, and the
 * time left: until [endsAt] (wall-clock time) while it counts down, else [leftMs] (held at a
 * pause). [endOfChapter]: the timer stops at the end of the chapter instead.
 */
data class SleepClock(
    val lengthMs: Long,
    val endsAt: Long?,
    val leftMs: Long,
    val endOfChapter: Boolean = false,
) {
    /** Time left at [now] (wall clock). */
    fun left(now: Long): Long = (endsAt?.let { it - now } ?: leftMs).coerceIn(0, lengthMs)
}

/**
 * Process-wide bridge between the UI and [PlaybackService]: the UI submits requests, the
 * service publishes [state]. Held by the [PlaybackHost] (the Application).
 */
class ListenHub {
    internal data class Submitted(val id: Long, val request: ListenRequest)

    /** Whether one of the app's screens is visible (set by the app). */
    val appVisible = MutableStateFlow(false)

    private val ids = AtomicLong()
    private val _requests = MutableStateFlow<Submitted?>(null)
    internal val requests: StateFlow<Submitted?> = _requests.asStateFlow()

    private val _state = MutableStateFlow(ListenState())
    val state: StateFlow<ListenState> = _state.asStateFlow()

    private val _userActions = MutableSharedFlow<UserAction>(extraBufferCapacity = 8)

    /** Play, next or previous pressed anywhere (app, notification, headset). */
    val userActions: SharedFlow<UserAction> = _userActions

    internal fun userAction(action: UserAction) {
        _userActions.tryEmit(action)
    }

    private val _continueRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Play was pressed after the chapter ended without going on (the sleep timer's "end of
     * chapter", or the end of the book): the app decides where to continue.
     */
    val continueRequests: SharedFlow<Unit> = _continueRequests

    internal fun requestContinue() {
        _continueRequests.tryEmit(Unit)
    }

    private val _timerAdjustments = MutableSharedFlow<Long>(extraBufferCapacity = 8)

    /** Sleep timer changes from the media notification (+/- milliseconds). */
    val timerAdjustments: SharedFlow<Long> = _timerAdjustments

    internal fun adjustTimer(deltaMs: Long) {
        _timerAdjustments.tryEmit(deltaMs)
    }

    /** Extra line for the media notification (the sleep timer), set by the app. */
    val notificationNote = MutableStateFlow<String?>(null)

    /** The sleep timer for the media controls' progress bar, set by the app; null when off. */
    val sleepClock = MutableStateFlow<SleepClock?>(null)

    private val _commands = MutableSharedFlow<AppCommand>(extraBufferCapacity = 8)

    /** Buttons of the media controls that the app carries out. */
    val commands: SharedFlow<AppCommand> = _commands

    internal fun command(command: AppCommand) {
        _commands.tryEmit(command)
    }

    @Volatile
    private var ended = false

    /**
     * Called by the app when it has nothing to play after the chapter that just completed;
     * [ListenState.ended] stays set until the next [submit].
     */
    fun markEnded() {
        ended = true
        _state.update { if (it.status == PlaybackStatus.COMPLETED) it.copy(ended = true) else it }
    }

    fun submit(request: ListenRequest) {
        ended = false
        _requests.value = Submitted(ids.incrementAndGet(), request)
    }

    internal fun publish(state: ListenState) {
        _state.value = if (ended && state.status == PlaybackStatus.COMPLETED) state.copy(ended = true) else state
    }
}

/** Implemented by the Application so [PlaybackService] can reach shared objects. */
interface PlaybackHost {
    val listenHub: ListenHub
    val speechSettings: SpeechSettingsStore

    /** A speech engine using [enginePackage] (null = the system default). */
    fun createTtsEngine(enginePackage: String?): FileTtsEngine

    /**
     * The playback service was created. When the system recreates it after killing the
     * app's process mid-playback (e.g. ColorOS clears it when swiped from recents), the
     * host can resume what was playing.
     */
    fun onPlaybackServiceCreated() {}

    /**
     * True while resuming in a process the user is not looking at. Android 15 denies audio
     * focus to background processes, so the service starts playing without asking for focus
     * and asks once it is a foreground service; then it calls [onAudioFocusHandled].
     */
    val deferAudioFocus: Boolean get() = false

    fun onAudioFocusHandled() {}
}
