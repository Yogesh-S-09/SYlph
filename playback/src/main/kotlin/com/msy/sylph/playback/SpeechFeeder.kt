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
import com.msy.sylph.tts.api.WordTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Turns a [ListenRequest] into a growing Media3 playlist: synthesises chunks in order,
 * staying [AHEAD] chunks in front of the one playing, and publishes [ListenState] on every
 * player event and every word change (for word-by-word highlighting).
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
    private var ticker: Job? = null
    private var request: ListenRequest? = null
    private var chunks: List<SpeechChunk> = emptyList()
    private var timings: Array<List<WordTiming>?> = emptyArray()
    private var synthesized = 0
    private var allQueued = false
    private var error: String? = null
    private var artwork: ByteArray? = null
    private var wordIndex = -1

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
            wordIndex = currentWordIndex()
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
        ticker = scope.launch {
            while (isActive) {
                if (player.isPlaying) {
                    val w = currentWordIndex()
                    if (w != wordIndex) {
                        wordIndex = w
                        publish()
                    }
                }
                delay(TICK_MS)
            }
        }
    }

    fun release() {
        player.removeListener(listener)
        ticker?.cancel()
        job?.cancel()
        engine.release()
        cacheDir.deleteRecursively()
    }

    private fun reset() {
        job?.cancel()
        request = null
        chunks = emptyList()
        timings = emptyArray()
        synthesized = 0
        allQueued = false
        error = null
        wordIndex = -1
    }

    private fun load(r: ListenRequest) {
        reset()
        player.stop()
        player.clearMediaItems()
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()

        val gen = ++generation
        request = r
        chunks = SpeechChunker.chunks(r.content.blocks).dropWhile {
            it.blockIndex < r.startBlock || (it.blockIndex == r.startBlock && it.end <= r.startChar)
        }
        timings = arrayOfNulls(chunks.size)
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
            if (chunks.isEmpty()) {
                allQueued = true
                publish()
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
                    is SynthesisResult.Success -> {
                        timings[i] = result.wordTimings.ifEmpty { estimateTimings(chunk.text, result.durationMs) }
                        enqueue(i, result.file, r)
                    }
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

    private fun currentWordIndex(): Int {
        val list = timings.getOrNull(player.currentMediaItemIndex) ?: return -1
        val t = player.currentPosition
        var lo = 0
        var hi = list.lastIndex
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].startMs <= t) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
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
        val word = timings.getOrNull(index)?.getOrNull(wordIndex)
        val generating = job?.isActive == true
        val status = when {
            error != null -> PlaybackStatus.STOPPED
            player.mediaItemCount == 0 ->
                if (generating) PlaybackStatus.BUFFERING else if (allQueued) PlaybackStatus.COMPLETED else PlaybackStatus.STOPPED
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
                installmentIndex = r.installmentIndex,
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
                chunkStart = chunk?.start ?: -1,
                chunkEnd = chunk?.end ?: -1,
                wordStart = if (chunk != null && word != null) chunk.start + word.start else -1,
                wordEnd = if (chunk != null && word != null) chunk.start + word.end else -1,
                synthesized = synthesized,
                totalChunks = chunks.size,
                error = error,
            ),
        )
    }

    private companion object {
        const val AHEAD = 3
        const val TICK_MS = 40L
    }
}

/**
 * Fallback when the engine reports no ranges: spread the words over the audio in
 * proportion to their length (plus a little for the gap after each word).
 */
internal fun estimateTimings(text: String, durationMs: Long?): List<WordTiming> {
    if (durationMs == null || durationMs <= 0) return emptyList()
    val words = Regex("\\S+").findAll(text).toList()
    if (words.isEmpty()) return emptyList()
    val weights = words.map { it.value.length + 2 }
    val total = weights.sum().toDouble()
    var acc = 0
    return words.mapIndexed { i, m ->
        val start = (acc / total * durationMs).toLong()
        acc += weights[i]
        WordTiming(m.range.first, m.range.last + 1, start)
    }
}
