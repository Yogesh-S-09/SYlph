package com.msy.sylph.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.core.model.playback.ReadingPlaybackState
import com.msy.sylph.tts.api.EngineStatus
import com.msy.sylph.tts.api.FileTtsEngine
import com.msy.sylph.tts.api.SynthesisResult
import com.msy.sylph.tts.api.Utterance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * Turns a [ListenRequest] into a growing Media3 playlist: synthesises chunks in order,
 * staying [AHEAD] chunks in front of the one playing so there are no gaps and no wasted
 * work, and publishes [ListenState] on every player event.
 */
internal class SpeechFeeder(
    context: Context,
    private val player: ExoPlayer,
    private val hub: ListenHub,
    private val engine: FileTtsEngine,
    private val scope: CoroutineScope,
) {
    private val cacheDir = File(context.cacheDir, "tts")
    private val playingIndex = MutableStateFlow(0)

    private var handledId = 0L
    private var generation = 0
    private var job: Job? = null
    private var request: ListenRequest? = null
    private var chunks: List<SpeechChunk> = emptyList()
    private var synthesized = 0
    private var allQueued = false
    private var error: String? = null
    private var artwork: ByteArray? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            playingIndex.value = player.currentMediaItemIndex
            if (player.mediaItemCount == 0 && synthesized > 0) {
                // Stopped from the UI or the notification: forget the chapter.
                reset()
                hub.publish(ListenState())
                return
            }
            deletePlayed()
            publish()
        }
    }

    fun start() {
        player.addListener(listener)
        scope.launch {
            hub.requests.filterNotNull().collect { submitted ->
                if (submitted.id > handledId) {
                    handledId = submitted.id
                    load(submitted.request)
                }
            }
        }
    }

    fun release() {
        player.removeListener(listener)
        job?.cancel()
        engine.release()
        cacheDir.deleteRecursively()
    }

    private fun reset() {
        job?.cancel()
        request = null
        chunks = emptyList()
        synthesized = 0
        allQueued = false
        error = null
    }

    private fun load(r: ListenRequest) {
        reset()
        player.stop()
        player.clearMediaItems()
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()

        val gen = ++generation
        request = r
        chunks = SpeechChunker.chunks(r.content.blocks).dropWhile { it.blockIndex < r.startBlock }
        publish()

        job = scope.launch {
            artwork = withContext(Dispatchers.IO) {
                r.entry.coverUrl?.let { Uri.parse(it).path }?.let { runCatching { File(it).readBytes() }.getOrNull() }
            }
            engine.initialize()
            (engine.status.value as? EngineStatus.Unavailable)?.let {
                fail(it.reason)
                return@launch
            }
            for ((i, chunk) in chunks.withIndex()) {
                // Back-pressure: stay a few chunks ahead of what is playing.
                playingIndex.first { i - it <= AHEAD }

                val file = File(cacheDir, "$gen-$i.wav")
                val utterance = Utterance(
                    id = "${r.installment.key}#${chunk.blockIndex}.${chunk.sentenceIndex}",
                    text = chunk.text,
                    voiceId = r.voiceId,
                    rate = r.rate,
                    pitch = r.pitch,
                )
                when (val result = engine.synthesizeToFile(utterance, file)) {
                    is SynthesisResult.Failure -> {
                        fail(result.message)
                        return@launch
                    }
                    is SynthesisResult.Success -> enqueue(i, result.file, r)
                }
            }
            allQueued = true
            publish()
        }
    }

    private fun enqueue(i: Int, file: File, r: ListenRequest) {
        val metadata = MediaMetadata.Builder()
            .setTitle(r.installment.title)
            .setArtist(r.entry.authors.joinToString().ifEmpty { null })
            .setAlbumTitle(r.entry.title)
            // Bytes, not a file:// URI: System UI cannot read the app's private files.
            .apply { artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
            .build()
        player.addMediaItem(
            MediaItem.Builder()
                .setMediaId(i.toString())
                .setUri(Uri.fromFile(file))
                .setMediaMetadata(metadata)
                .build(),
        )
        synthesized = i + 1
        when {
            i == 0 -> {
                player.prepare()
                player.play()
            }
            // The player caught up with synthesis and stopped; resume on the new chunk.
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(i, 0)
                player.play()
            }
        }
        publish()
    }

    private fun fail(message: String) {
        error = message
        publish()
    }

    /** Delete audio more than one chunk behind the playing one (keeps "previous" working). */
    private fun deletePlayed() {
        val keepFrom = player.currentMediaItemIndex - 1
        cacheDir.listFiles()?.forEach { f ->
            val idx = f.nameWithoutExtension.substringAfter('-').toIntOrNull() ?: return@forEach
            if (f.name.startsWith("$generation-") && idx < keepFrom) f.delete()
        }
    }

    private fun publish() {
        val r = request ?: return
        val index = player.currentMediaItemIndex.coerceIn(0, (chunks.size - 1).coerceAtLeast(0))
        val chunk = chunks.getOrNull(index)
        val generating = job?.isActive == true
        val status = when {
            error != null -> PlaybackStatus.STOPPED
            player.mediaItemCount == 0 -> if (generating) PlaybackStatus.BUFFERING else PlaybackStatus.STOPPED
            player.playbackState == Player.STATE_ENDED ->
                if (allQueued) PlaybackStatus.COMPLETED else PlaybackStatus.BUFFERING
            player.isPlaying -> PlaybackStatus.PLAYING
            player.playWhenReady -> PlaybackStatus.BUFFERING
            else -> PlaybackStatus.PAUSED
        }
        hub.publish(
            ListenState(
                entry = r.entry,
                installment = r.installment,
                position = ReadingPlaybackState(
                    sourceId = r.entry.sourceId,
                    entryKey = r.entry.key,
                    installmentKey = r.installment.key,
                    blockIndex = chunk?.blockIndex ?: r.startBlock,
                    sentenceIndex = chunk?.sentenceIndex ?: 0,
                    status = status,
                    engine = engine.kind,
                    speed = r.rate,
                    pitch = r.pitch,
                ),
                currentText = chunk?.text,
                synthesized = synthesized,
                totalChunks = chunks.size,
                error = error,
            ),
        )
    }

    private companion object {
        const val AHEAD = 3
    }
}
