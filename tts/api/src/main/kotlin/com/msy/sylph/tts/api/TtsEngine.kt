package com.msy.sylph.tts.api

import com.msy.sylph.core.model.playback.TtsEngineKind
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Common surface of every speech engine. Playback itself is NOT owned by the engine:
 * Media3 owns the session, queue and position (see docs/architecture.md, "TTS").
 *
 * Two families:
 *  - [FileTtsEngine]: synthesises utterances to audio files that Media3 plays (Android TTS).
 *  - [RemoteTtsEngine]: speaks on another device and reports progress back (Windows companion).
 */
sealed interface TtsEngine {
    val kind: TtsEngineKind
    val status: StateFlow<EngineStatus>

    suspend fun initialize()

    suspend fun voices(): List<TtsVoice>

    fun release()
}

interface FileTtsEngine : TtsEngine {
    /** Writes [utterance] to [output] (WAV). Suspends until synthesis completes. */
    suspend fun synthesizeToFile(utterance: Utterance, output: File): SynthesisResult
}

interface RemoteTtsEngine : TtsEngine {
    /** Progress events from the remote speaker, keyed by [Utterance.id]. */
    val events: kotlinx.coroutines.flow.Flow<RemoteSpeechEvent>

    suspend fun enqueue(utterances: List<Utterance>)
    suspend fun pause()
    suspend fun resume()
    suspend fun stop()
}

sealed interface EngineStatus {
    data object Uninitialized : EngineStatus
    data object Ready : EngineStatus
    data class Unavailable(val reason: String) : EngineStatus
}

data class TtsVoice(
    val id: String,
    val displayName: String,
    /** BCP-47 tag, e.g. "en-IN". */
    val locale: String,
    val requiresNetwork: Boolean = false,
    val quality: Quality = Quality.NORMAL,
) {
    enum class Quality { LOW, NORMAL, HIGH, VERY_HIGH }
}

/**
 * One chunk of speech — typically a paragraph or a few sentences. [id] encodes
 * the position (installment + block + sentence) so progress maps back to the text.
 */
data class Utterance(
    val id: String,
    val text: String,
    val voiceId: String? = null,
    /** BCP-47 language, used when no [voiceId] is given (null = engine default). */
    val language: String? = null,
    val rate: Float = 1f,
    val pitch: Float = 1f,
)

sealed interface SynthesisResult {
    /**
     * @param wordTimings when each word starts in [file], if the engine reports it
     *   (Android: `onRangeStart`). Empty means the caller should estimate.
     */
    data class Success(
        val file: File,
        val durationMs: Long?,
        val wordTimings: List<WordTiming> = emptyList(),
    ) : SynthesisResult
    data class Failure(val message: String, val cause: Throwable? = null) : SynthesisResult
}

/** A word (or other range) of an [Utterance]'s text and when it starts in the audio. */
data class WordTiming(
    /** Character range in [Utterance.text], end exclusive. */
    val start: Int,
    val end: Int,
    val startMs: Long,
)

sealed interface RemoteSpeechEvent {
    val utteranceId: String

    data class Started(override val utteranceId: String) : RemoteSpeechEvent
    data class Progress(override val utteranceId: String, val charStart: Int, val charEnd: Int) : RemoteSpeechEvent
    data class Done(override val utteranceId: String) : RemoteSpeechEvent
    data class Error(override val utteranceId: String, val message: String) : RemoteSpeechEvent
}
