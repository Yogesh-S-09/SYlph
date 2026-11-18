package com.msy.sylph.core.model.playback

import com.msy.sylph.core.model.SourceId

/**
 * Single source of truth for "where is listening right now". Shared by the reader UI
 * (highlighting), the Media3 session / notification and the Windows companion.
 */
data class ReadingPlaybackState(
    val sourceId: SourceId,
    val entryKey: String,
    val installmentKey: String,
    /** [com.msy.sylph.core.model.TextBlock.index] currently being spoken. */
    val blockIndex: Int,
    /** Sentence within the block, for sentence-level highlighting. */
    val sentenceIndex: Int = 0,
    val status: PlaybackStatus,
    val engine: TtsEngineKind,
    val speed: Float = 1f,
    val pitch: Float = 1f,
)

enum class PlaybackStatus { STOPPED, BUFFERING, PLAYING, PAUSED, COMPLETED }

enum class TtsEngineKind {
    /** Android TextToSpeech (Google Speech Services or any installed engine). */
    ANDROID,

    /** Speech synthesised and played by the Windows companion. */
    WINDOWS,
}
