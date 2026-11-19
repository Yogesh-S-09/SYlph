package com.msy.sylph.playback

import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.core.model.playback.ReadingPlaybackState
import com.msy.sylph.tts.api.FileTtsEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
) {
    val status: PlaybackStatus get() = position?.status ?: PlaybackStatus.STOPPED
    val isActive: Boolean get() = entry != null && status != PlaybackStatus.STOPPED
}

/**
 * Process-wide bridge between the UI and [PlaybackService]: the UI submits requests, the
 * service publishes [state]. Held by the [PlaybackHost] (the Application).
 */
class ListenHub {
    internal data class Submitted(val id: Long, val request: ListenRequest)

    private val ids = AtomicLong()
    private val _requests = MutableStateFlow<Submitted?>(null)
    internal val requests: StateFlow<Submitted?> = _requests.asStateFlow()

    private val _state = MutableStateFlow(ListenState())
    val state: StateFlow<ListenState> = _state.asStateFlow()

    fun submit(request: ListenRequest) {
        _requests.value = Submitted(ids.incrementAndGet(), request)
    }

    internal fun publish(state: ListenState) {
        _state.value = state
    }
}

/** Implemented by the Application so [PlaybackService] can reach shared objects. */
interface PlaybackHost {
    val listenHub: ListenHub
    fun createTtsEngine(): FileTtsEngine
}
