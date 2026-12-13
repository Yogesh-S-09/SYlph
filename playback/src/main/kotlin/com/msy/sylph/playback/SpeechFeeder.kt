package com.msy.sylph.playback

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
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
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns a [ListenRequest] into a growing Media3 playlist: synthesises chunks in order,
 * staying [AHEAD] chunks in front of the one playing, and publishes [ListenState] on every
 * player event and every word change (for word-by-word highlighting).
 *
 * On a new request (the next chapter, a new position) the old audio stays in the player,
 * paused, until the new first sentence is ready, and is then replaced in one step. An empty
 * playlist would end the foreground service and give up audio focus, which an app in the
 * background may not get back, so speech would stop between chapters.
 */
@OptIn(FlowPreview::class)
internal class SpeechFeeder(
    context: Context,
    private val player: ExoPlayer,
    private val hub: ListenHub,
    private val settings: StateFlow<SpeechSettings>,
    private val createEngine: (enginePackage: String?) -> FileTtsEngine,
    private val scope: CoroutineScope,
    /** The length the media controls show (see PlaybackService), for the items' metadata. */
    private val displayDuration: () -> Long,
) {
    /** The engine in use and its package; recreated when the chosen engine changes. */
    private var engine: FileTtsEngine = createEngine(settings.value.enginePackage)
    private var enginePackage: String? = settings.value.enginePackage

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

    /** Where each block of the chapter starts, counted in characters, and the chapter's length. */
    private var blockStarts = IntArray(0)
    private var chapterChars = 0

    /** Speech measured so far at [measuredRate]: milliseconds of audio for so many characters. */
    private var measuredMs = 0L
    private var measuredChars = 0L
    private var measuredRate = 0f

    /** The request's first sentence is not in the player yet (what is there is old, paused). */
    private var loading = false

    /** Paused (by the user or the sleep timer) while loading: don't start when the audio is ready. */
    private var holdAtSwap = false

    /** Speech settings changed while paused: the paragraph is synthesised again on resume. */
    private var pendingRestart = false

    /** Paused for a phone call (while the player does not handle audio focus itself). */
    private var pausedForCall = false
    private var callStartedAt = 0L

    /** When the current audio focus interruption (a call, another app's sound) began; 0 = none. */
    private var suppressedAt = 0L

    /** Chunks whose audio could not be played and were replaced by silence. */
    private val skippedItems = HashSet<Int>()
    private var failuresInARow = 0

    /**
     * Keeps the CPU running while speech should be heard, also in the gaps while the next
     * audio is made (between chapters, a slow voice): with the screen off the phone would
     * otherwise fall asleep there, and speech would stop until it is woken.
     */
    private val wakeLock: PowerManager.WakeLock? = context.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sylph:speech")
        ?.apply { setReferenceCounted(false) }
    private var wakeStatus: PlaybackStatus? = null
    private var wakeRelease: Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updateTicker()
            if (loading) {
                // Events of the old audio: nothing to follow until the new audio is in.
                publish()
                return
            }
            playingIndex.value = player.currentMediaItemIndex
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                refreshMetadata()
                deletePlayed()
            }
            if (player.mediaItemCount == 0 && synthesized > 0) {
                // The playlist was cleared from outside: forget the chapter.
                reset()
                keepAwake(PlaybackStatus.STOPPED)
                hub.publish(ListenState())
                return
            }
            if (events.contains(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) onSuppressionChanged()
            wordIndex = currentWordIndex()
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!loading) skipBrokenItem(error)
        }
    }

    fun start() {
        player.addListener(listener)
        // Audio left behind by an earlier process.
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()
        // Warm the engine up now: binding to it takes a while on a cold start.
        scope.launch { runCatching { engine.initialize() } }
        scope.launch {
            hub.requests.filterNotNull().collect { submitted ->
                if (submitted.id > handledId) {
                    handledId = submitted.id
                    load(submitted.request)
                }
            }
        }
        // Voice, rate, pitch … changed: say the current paragraph again with the new settings.
        scope.launch {
            settings.map { listOf(it.enginePackage, it.language, it.voiceId, it.rate, it.pitch, it.dictionary) }
                .distinctUntilChanged()
                .drop(1)
                .debounce(400)
                .collect {
                    if (request == null || chapterDone) return@collect
                    pendingRestart = true
                    if (player.playWhenReady || (loading && !holdAtSwap)) restartParagraph()
                }
        }
        scope.launch { hub.notificationNote.collect { refreshMetadata() } }
    }

    fun release() {
        player.removeListener(listener)
        ticker?.cancel()
        job?.cancel()
        keepAwake(PlaybackStatus.STOPPED)
        engine.release()
        cacheDir.deleteRecursively()
    }

    /** Follows the spoken word (for highlighting), only while audio plays. */
    private fun updateTicker() {
        if (player.isPlaying && !loading) {
            if (ticker?.isActive == true) return
            ticker = scope.launch {
                while (isActive) {
                    val w = currentWordIndex()
                    if (w != wordIndex) {
                        wordIndex = w
                        publish()
                    }
                    delay(TICK_MS)
                }
            }
        } else {
            ticker?.cancel()
            ticker = null
        }
    }

    /**
     * Resume (from any controller). Starts the paragraph again when settings changed while
     * paused, or when [SpeechSettings.resumeFromParagraph] is on.
     */
    fun resume() {
        when {
            // Nothing loaded (stopped, or a new process): the app continues the last book.
            request == null -> hub.requestContinue()
            // Speech failed (engine error): try the paragraph again.
            error != null -> restartParagraph(reload = true)
            // The chapter is over and nothing followed (sleep timer "end of chapter", end of
            // the book): the app picks where to go on instead of replaying the last sentence.
            chapterDone -> hub.requestContinue()
            loading -> {
                holdAtSwap = false
                pausedForCall = false
                publish()
            }
            pausedForCall -> {
                pausedForCall = false
                player.play()
            }
            // Playing, or held by a call: the player continues by itself.
            player.playWhenReady -> player.play()
            pendingRestart || settings.value.resumeFromParagraph -> restartParagraph()
            else -> {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    /** The chapter has been spoken to its end (or had nothing to say). */
    val chapterDone: Boolean
        get() = request != null && allQueued && (loading || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED)

    /** The player's position means nothing now (old audio, or the chapter is over): keep it. */
    val holdsPosition: Boolean get() = loading || chapterDone

    /** The last sentence of the chapter is playing (nothing follows it in this chapter). */
    val atLastSentence: Boolean
        get() = request != null && allQueued && !loading && player.currentMediaItemIndex >= player.mediaItemCount - 1

    /** Paused, or will stay paused when the audio being made is ready. */
    private val pausedNow: Boolean get() = if (loading) holdAtSwap || pausedForCall else !player.playWhenReady || pausedForCall

    /**
     * Where speech is in the chapter and how long the chapter is, in milliseconds, estimated
     * from the text and the speed measured so far; null with nothing loaded.
     */
    fun chapterProgress(): Pair<Long, Long>? {
        val r = request ?: return null
        if (chapterChars <= 0) return null
        val chunk = if (loading) null else chunks.getOrNull(player.currentMediaItemIndex)
        val at = when {
            chapterDone -> chapterChars.toDouble()
            chunk != null -> {
                val d = player.duration
                val f = if (d > 0) (player.currentPosition.toDouble() / d).coerceIn(0.0, 1.0) else 0.0
                blockStarts[chunk.blockIndex] + chunk.start + f * (chunk.end - chunk.start)
            }
            else -> (blockStarts.getOrElse(r.startBlock) { 0 } + r.startChar).toDouble()
        }
        val perChar = msPerChar()
        return (at * perChar).toLong() to (chapterChars * perChar).toLong()
    }

    /** Milliseconds of speech per character of text, at the current rate. */
    private fun msPerChar(): Double {
        val rate = settings.value.rate.coerceAtLeast(0.1f)
        return if (measuredChars >= MIN_MEASURED_CHARS && measuredRate == rate) {
            measuredMs.toDouble() / measuredChars
        } else {
            DEFAULT_MS_PER_CHAR / rate
        }
    }

    /** Counts a sentence's audio length towards [msPerChar] (anew when the rate changed). */
    private fun measure(durationMs: Long, chars: Int, rate: Float) {
        if (durationMs <= 0 || chars <= 0) return
        if (rate != measuredRate) {
            measuredRate = rate
            measuredMs = 0
            measuredChars = 0
        }
        measuredMs += durationMs
        measuredChars += chars
        // Recent speech counts most: halve the sums now and then.
        if (measuredChars > MAX_MEASURED_CHARS) {
            measuredMs /= 2
            measuredChars /= 2
        }
    }

    /** The progress bar was dragged to [positionMs] of [chapterProgress]: speak from that sentence. */
    fun seekInChapter(positionMs: Long) {
        val r = request ?: return
        if (chapterChars <= 0) return
        val target = (positionMs / msPerChar()).toInt().coerceIn(0, chapterChars - 1)
        var block = 0
        while (block + 1 < r.content.blocks.size && blockStarts[block + 1] <= target) block++
        load(r.copy(startBlock = block, startChar = target - blockStarts[block]), paused = pausedNow)
    }

    /**
     * Skips to the start of the next paragraph ([by] > 0), or back to the start of this one
     * (the one before when this one has just begun). Uses the audio already made when it can.
     * Returns false when there is no next paragraph in this chapter.
     */
    fun skipParagraph(by: Int): Boolean {
        val r = request ?: return false
        val blocks = r.content.blocks
        val index = if (loading) 0 else player.currentMediaItemIndex.coerceIn(0, (chunks.size - 1).coerceAtLeast(0))
        val chunk = chunks.getOrNull(index) ?: return false
        fun speakable(b: Int) = blocks[b].text.any { it.isLetterOrDigit() }
        val target = if (by > 0) {
            (chunk.blockIndex + 1 until blocks.size).firstOrNull(::speakable) ?: return false
        } else {
            val first = chunks.indexOfFirst { it.blockIndex == chunk.blockIndex }
            val justBegun = index == first && (loading || player.currentPosition < PARAGRAPH_RESTART_MS)
            if (justBegun) (chunk.blockIndex - 1 downTo 0).firstOrNull(::speakable) ?: chunk.blockIndex else chunk.blockIndex
        }
        val first = chunks.indexOfFirst { it.blockIndex == target }
        // chunks[0] may start mid-paragraph (speech started at a page): then it is not the start.
        val isParagraphStart = first > 0 || r.startChar == 0 || r.startBlock != target
        val cached = !loading && first in 0 until synthesized && first !in skippedItems &&
            File(cacheDir, "$generation-$first.wav").exists()
        if (isParagraphStart && cached) {
            player.seekTo(first, 0)
        } else {
            load(r.copy(startBlock = target, startChar = 0), paused = pausedNow)
        }
        return true
    }

    /** Stop from a controller (app, notification, headset): forget the chapter, even while it loads. */
    fun onStopCommand() {
        pausedForCall = false
        val had = request != null
        reset()
        player.clearMediaItems()
        keepAwake(PlaybackStatus.STOPPED)
        if (had) hub.publish(ListenState())
    }

    /** Pause from a controller: during a call it means "stay paused afterwards"; while loading, "don't start". */
    fun onPauseCommand() {
        pausedForCall = false
        if (loading) {
            holdAtSwap = true
            publish()
        }
    }

    /**
     * A phone call started or ended, for when the player does not handle audio focus itself
     * (see PlaybackService.deferAudioFocus): pause for the call, then continue.
     */
    fun onCall(active: Boolean) {
        if (active) {
            if (request == null || pausedForCall) return
            val playing = if (loading) !holdAtSwap else player.playWhenReady
            if (!playing) return
            pausedForCall = true
            callStartedAt = SystemClock.elapsedRealtime()
            if (!loading) player.pause()
            publish()
        } else if (pausedForCall) {
            pausedForCall = false
            if (!loading) afterInterruption(SystemClock.elapsedRealtime() - callStartedAt)
            // A paragraph restart (a long call) plays once its audio is ready.
            if (!loading) player.play() else publish()
        }
    }

    /** Audio focus was lost for a while (a call, a notification) and is back. */
    private fun onSuppressionChanged() {
        val suppressed = player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        if (suppressed) {
            if (suppressedAt == 0L) suppressedAt = SystemClock.elapsedRealtime()
        } else if (suppressedAt != 0L) {
            val length = SystemClock.elapsedRealtime() - suppressedAt
            suppressedAt = 0L
            if (player.playWhenReady) afterInterruption(length)
        }
    }

    /**
     * Back from an interruption: after a moment, the sentence starts again; after a long one
     * (a call), the paragraph, if resuming from the paragraph is on.
     */
    private fun afterInterruption(ms: Long) {
        Log.i(TAG, "interrupted for $ms ms")
        when {
            ms >= LONG_INTERRUPTION_MS && settings.value.resumeFromParagraph -> restartParagraph()
            ms >= SHORT_INTERRUPTION_MS -> {
                val i = player.currentMediaItemIndex
                if (i in 0 until player.mediaItemCount) player.seekTo(i, 0)
            }
        }
    }

    /** A chunk's audio cannot be played: say it again if it was deleted, else put silence in its place. */
    private fun skipBrokenItem(e: PlaybackException) {
        val r = request
        val i = player.currentMediaItemIndex
        Log.w(TAG, "cannot play chunk $i", e)
        if (r == null || i !in 0 until player.mediaItemCount) {
            fail(e.message ?: "Playback failed")
            return
        }
        val chunk = chunks.getOrNull(i)
        if (chunk != null && i < synthesized && i !in skippedItems && !File(cacheDir, "$generation-$i.wav").exists()) {
            // Its audio was already deleted (gone back several sentences): synthesise from there.
            load(r.copy(startBlock = chunk.blockIndex, startChar = chunk.start))
            return
        }
        if (!skippedItems.add(i)) {
            fail(e.message ?: "Playback failed")
            return
        }
        val silence = File(cacheDir, "$generation-$i-silent.wav")
        if (runCatching { writeSilence(silence, SILENCE_MS) }.isFailure) {
            fail(e.message ?: "Playback failed")
            return
        }
        File(cacheDir, "$generation-$i.wav").delete()
        if (i < timings.size) timings[i] = emptyList()
        player.replaceMediaItem(i, player.getMediaItemAt(i).buildUpon().setUri(Uri.fromFile(silence)).build())
        player.seekTo(i, 0)
        player.prepare()
    }

    /**
     * Plays the current paragraph from its first sentence: seeks back when that audio is
     * still there and the settings are unchanged, otherwise synthesises it again.
     */
    private fun restartParagraph(reload: Boolean = false) {
        val r = request ?: return
        if (loading) {
            // Nothing of it is playing yet: start over (with the new settings).
            load(r)
            return
        }
        val index = player.currentMediaItemIndex.coerceIn(0, (chunks.size - 1).coerceAtLeast(0))
        val chunk = chunks.getOrNull(index) ?: return player.play()
        val first = chunks.indexOfFirst { it.blockIndex == chunk.blockIndex }
        // chunks[0] may start mid-paragraph (speech started at a page), then it is not the start.
        val isParagraphStart = first > 0 || r.startChar == 0 || r.startBlock != chunk.blockIndex
        val cached = first in 0 until synthesized && (first..index).all { File(cacheDir, "$generation-$it.wav").exists() }
        if (!reload && !pendingRestart && isParagraphStart && cached) {
            player.seekTo(first, 0)
            player.play()
        } else {
            load(r.copy(startBlock = chunk.blockIndex, startChar = 0))
        }
    }

    /**
     * Media metadata for the notification; the artist line carries the sleep timer. The length
     * is the progress bar's: when it changes, the item is updated so the controls follow.
     */
    private fun metadataFor(r: ListenRequest): MediaMetadata = MediaMetadata.Builder()
        .setTitle(r.installment.title)
        .setDurationMs(displayDuration().takeIf { it > 0 })
        .setArtist(listOfNotNull(hub.notificationNote.value, r.entry.authors.joinToString().ifEmpty { null }).joinToString(" · ").ifEmpty { null })
        .setAlbumTitle(r.entry.title)
        // Bytes, not a file:// URI: System UI cannot read the app's private files.
        .apply { artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
        .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
        .build()

    /**
     * Updates the playing item's metadata (same audio, so playback is not interrupted) when the
     * notification line or the progress bar's length changed.
     */
    fun refreshMetadata() {
        val r = request ?: return
        if (loading) return
        val i = player.currentMediaItemIndex
        if (i !in 0 until player.mediaItemCount) return
        val item = player.getMediaItemAt(i)
        val md = metadataFor(r)
        if (item.mediaMetadata.artist?.toString() == md.artist?.toString() && item.mediaMetadata.durationMs == md.durationMs) return
        player.replaceMediaItem(i, item.buildUpon().setMediaMetadata(md).build())
    }

    private fun reset() {
        pendingRestart = false
        job?.cancel()
        request = null
        chunks = emptyList()
        timings = emptyArray()
        synthesized = 0
        allQueued = false
        error = null
        wordIndex = -1
        loading = false
        holdAtSwap = false
    }

    /** Speaks [r]; with [paused], the new audio waits for play (a skip or seek while paused). */
    private fun load(r: ListenRequest, paused: Boolean = false) {
        // A pause pressed while the previous request was still loading keeps counting.
        val hold = loading && holdAtSwap
        reset()
        // The old audio stays, paused, until the new first sentence replaces it (see the class doc).
        if (player.mediaItemCount > 0) player.pause()
        loading = true
        holdAtSwap = hold || paused
        cacheDir.mkdirs()

        val gen = ++generation
        request = r
        blockStarts = IntArray(r.content.blocks.size + 1)
        r.content.blocks.forEachIndexed { i, b -> blockStarts[i + 1] = blockStarts[i] + b.text.length }
        chapterChars = blockStarts.last()
        playingIndex.value = 0
        skippedItems.clear()
        failuresInARow = 0
        suppressedAt = 0L
        val t0 = SystemClock.elapsedRealtime()
        chunks = SpeechChunker.chunks(r.content.blocks).dropWhile {
            it.blockIndex < r.startBlock || (it.blockIndex == r.startBlock && it.end <= r.startChar)
        }
        chunks = splitFirst(chunks)
        timings = arrayOfNulls(chunks.size)
        publish()

        job = scope.launch {
            artwork = withContext(Dispatchers.IO) {
                r.entry.coverUrl?.let { Uri.parse(it).path }?.let { runCatching { File(it).readBytes() }.getOrNull() }
            }
            if (!ensureEngine()) return@launch
            Log.i(TAG, "engine ready after ${SystemClock.elapsedRealtime() - t0} ms")
            if (chunks.isEmpty()) {
                // Nothing to say (a picture, an empty page): the chapter is done.
                allQueued = true
                publish()
                return@launch
            }
            for ((i, chunk) in chunks.withIndex()) {
                // Back-pressure: stay a few chunks ahead of what is playing.
                playingIndex.first { i - it <= AHEAD }

                // Settings are read per chunk, so changes apply a few sentences later.
                if (!ensureEngine()) return@launch
                val s = settings.value
                val spoken = Pronunciation.apply(chunk.text, s.dictionary)
                val file = File(cacheDir, "$gen-$i.wav")
                if (spoken.text.none { it.isLetterOrDigit() }) {
                    // Nothing to say ("* * *", a dash): a short pause keeps the chunks in step.
                    writeSilence(file, SILENCE_MS)
                    timings[i] = emptyList()
                    enqueue(i, file, r)
                    continue
                }
                val utterance = Utterance(
                    id = "${r.installment.key}#${chunk.blockIndex}.${chunk.sentenceIndex}",
                    text = spoken.text,
                    voiceId = s.voiceId,
                    language = s.language,
                    rate = s.rate,
                    pitch = s.pitch,
                )
                var result = engine.synthesizeToFile(utterance, file)
                if (gen != generation) return@launch
                if (result is SynthesisResult.Failure) {
                    // Engines fail now and then (busy, restarted by an update): a fresh one, once.
                    Log.w(TAG, "chunk $i failed (${result.message}); trying again")
                    delay(RETRY_DELAY_MS)
                    if (!ensureEngine(fresh = true)) return@launch
                    result = engine.synthesizeToFile(utterance, file)
                    if (gen != generation) return@launch
                }
                when (result) {
                    is SynthesisResult.Failure -> {
                        // One sentence the engine can't say should not end the chapter; many
                        // in a row mean the engine is broken.
                        if (++failuresInARow >= MAX_FAILURES) {
                            fail(result.message)
                            return@launch
                        }
                        Log.w(TAG, "chunk $i skipped: ${result.message}")
                        writeSilence(file, SILENCE_MS)
                        timings[i] = emptyList()
                        enqueue(i, file, r)
                    }
                    is SynthesisResult.Success -> {
                        failuresInARow = 0
                        if (!result.file.exists() || result.file.length() <= WAV_HEADER_BYTES) {
                            // Some engines write no audio for odd text; ExoPlayer can't play that.
                            writeSilence(file, SILENCE_MS)
                            timings[i] = emptyList()
                            enqueue(i, file, r)
                            continue
                        }
                        val raw = checkedTimings(spoken.text, result.wordTimings, result.durationMs)
                        // Word ranges are in the spoken text; map them back to the book's text.
                        timings[i] = raw.map { WordTiming(spoken.original(it.start), spoken.original(it.end), it.startMs) }
                            .filter { it.end > it.start }
                        if (i == 0) Log.i(TAG, "first audio after ${SystemClock.elapsedRealtime() - t0} ms (${spoken.text.length} chars)")
                        result.durationMs?.let { measure(it, chunk.end - chunk.start, s.rate) }
                        enqueue(i, result.file, r)
                    }
                }
            }
            allQueued = true
            publish()
        }
    }

    /**
     * Initialises the engine, switching to another one first if the setting changed (or a
     * [fresh] one is wanted). An engine that doesn't answer is given a second chance.
     */
    private suspend fun ensureEngine(fresh: Boolean = false): Boolean {
        val wanted = settings.value.enginePackage
        if (fresh || wanted != enginePackage) {
            engine.release()
            engine = createEngine(wanted)
            enginePackage = wanted
        }
        engine.initialize()
        if (engine.status.value is EngineStatus.Unavailable) {
            // Slow to start on a cold device, or just updated: once more.
            delay(ENGINE_RETRY_MS)
            engine.initialize()
        }
        (engine.status.value as? EngineStatus.Unavailable)?.let {
            fail(it.reason)
            return false
        }
        return true
    }

    private fun enqueue(i: Int, file: File, r: ListenRequest) {
        val item = MediaItem.Builder()
            .setMediaId(i.toString())
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(metadataFor(r))
            .build()
        synthesized = i + 1
        if (loading) {
            // The first sentence is ready: it replaces the old audio in one step.
            loading = false
            playingIndex.value = 0
            player.setMediaItems(listOf(item))
            player.prepare()
            if (!holdAtSwap && !pausedForCall) player.play()
            holdAtSwap = false
            deleteOldAudio()
        } else {
            player.addMediaItem(item)
            // The player caught up with synthesis and stopped; go on with the new chunk
            // (it plays unless paused meanwhile).
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(i, 0)
        }
        publish()
    }

    private fun fail(message: String) {
        Log.w(TAG, "speech stopped: $message")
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

    /** Deletes audio a few chunks behind the playing one (keeps "previous" working). */
    private fun deletePlayed() {
        val keepFrom = player.currentMediaItemIndex - KEEP_BEHIND
        if (keepFrom <= 0) return
        val prefix = "$generation-"
        cacheDir.listFiles()?.forEach { f ->
            if (!f.name.startsWith(prefix)) return@forEach
            val idx = f.nameWithoutExtension.removePrefix(prefix).toIntOrNull() ?: return@forEach
            if (idx < keepFrom) f.delete()
        }
    }

    /** Audio of earlier requests, no longer in the player. */
    private fun deleteOldAudio() {
        val prefix = "$generation-"
        cacheDir.listFiles()?.forEach { if (!it.name.startsWith(prefix)) it.delete() }
    }

    private fun publish() {
        val r = request ?: return
        val index = if (loading) 0 else player.currentMediaItemIndex.coerceIn(0, (chunks.size - 1).coerceAtLeast(0))
        val chunk = chunks.getOrNull(index)
        val word = if (loading) null else timings.getOrNull(index)?.getOrNull(wordIndex)
        val interrupted = pausedForCall ||
            (!loading && player.playWhenReady && player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        val status = when {
            error != null -> PlaybackStatus.STOPPED
            // Before the first sentence is in; a chapter with nothing to say is done at once.
            loading -> when {
                allQueued -> PlaybackStatus.COMPLETED
                holdAtSwap || pausedForCall -> PlaybackStatus.PAUSED
                else -> PlaybackStatus.BUFFERING
            }
            player.mediaItemCount == 0 -> if (allQueued) PlaybackStatus.COMPLETED else PlaybackStatus.BUFFERING
            player.playbackState == Player.STATE_ENDED ->
                if (allQueued) PlaybackStatus.COMPLETED else PlaybackStatus.BUFFERING
            interrupted -> PlaybackStatus.PAUSED
            player.isPlaying -> PlaybackStatus.PLAYING
            player.playWhenReady -> PlaybackStatus.BUFFERING
            else -> PlaybackStatus.PAUSED
        }
        keepAwake(status)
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
                    speed = settings.value.rate,
                    pitch = settings.value.pitch,
                ),
                currentText = chunk?.text,
                chunkStart = chunk?.start ?: -1,
                chunkEnd = chunk?.end ?: -1,
                wordStart = if (chunk != null && word != null) chunk.start + word.start else -1,
                wordEnd = if (chunk != null && word != null) chunk.start + word.end else -1,
                synthesized = synthesized,
                totalChunks = chunks.size,
                error = error,
                interrupted = interrupted && status == PlaybackStatus.PAUSED,
            ),
        )
    }

    private fun keepAwake(status: PlaybackStatus) {
        if (status == wakeStatus) return
        wakeStatus = status
        val lock = wakeLock ?: return
        wakeRelease?.cancel()
        wakeRelease = null
        runCatching {
            when (status) {
                PlaybackStatus.PLAYING, PlaybackStatus.BUFFERING -> lock.acquire(WAKE_MAX_MS)
                // The app asks for the next chapter within a few seconds; then it is BUFFERING.
                PlaybackStatus.COMPLETED -> if (lock.isHeld) {
                    wakeRelease = scope.launch {
                        delay(CHAPTER_GAP_MS)
                        if (lock.isHeld) lock.release()
                    }
                }
                else -> if (lock.isHeld) lock.release()
            }
        }
    }

    private companion object {
        const val TAG = "SylphSpeech"
        const val AHEAD = 3

        /** Speech speed assumed until some is measured: about 15 characters a second at 1x. */
        const val DEFAULT_MS_PER_CHAR = 65.0
        const val MIN_MEASURED_CHARS = 200L
        const val MAX_MEASURED_CHARS = 20_000L

        /** "Previous paragraph" this soon after a paragraph began goes to the one before. */
        const val PARAGRAPH_RESTART_MS = 2_000L
        const val TICK_MS = 40L

        /** Chunks kept behind the playing one, for "previous". */
        const val KEEP_BEHIND = 3

        /** Silence used for chunks that cannot be spoken. */
        const val SILENCE_MS = 300
        const val WAV_HEADER_BYTES = 44L
        const val RETRY_DELAY_MS = 500L
        const val ENGINE_RETRY_MS = 2_000L
        const val MAX_FAILURES = 3

        /** After an interruption this long the sentence starts again; after a long one, the paragraph. */
        const val SHORT_INTERRUPTION_MS = 1_500L
        const val LONG_INTERRUPTION_MS = 60_000L

        /** The wake lock's safety limit (taken again at every chapter) and its grace after a chapter ends. */
        const val WAKE_MAX_MS = 3 * 60 * 60 * 1000L
        const val CHAPTER_GAP_MS = 20_000L
    }
}

/** Writes [ms] of silence as a 16-bit mono WAV file. */
internal fun writeSilence(file: File, ms: Int) {
    val rate = 22_050
    val dataBytes = rate * ms / 1000 * 2
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt(36 + dataBytes)
        put("WAVE".toByteArray())
        put("fmt ".toByteArray())
        putInt(16)
        putShort(1) // PCM
        putShort(1) // mono
        putInt(rate)
        putInt(rate * 2)
        putShort(2)
        putShort(16)
        put("data".toByteArray())
        putInt(dataBytes)
    }.array()
    file.parentFile?.mkdirs()
    file.outputStream().use {
        it.write(header)
        it.write(ByteArray(dataBytes))
    }
}

/**
 * Speech starts once the first chunk is synthesised, which takes about a second per 130
 * characters; a long first sentence is cut at a comma (or space) so the voice starts sooner.
 */
internal fun splitFirst(chunks: List<SpeechChunk>): List<SpeechChunk> {
    val first = chunks.firstOrNull() ?: return chunks
    if (first.text.length <= FIRST_CHUNK_MAX) return chunks
    val text = first.text
    val window = text.substring(0, FIRST_CHUNK_MAX)
    val cut = listOf(window.lastIndexOf(", "), window.lastIndexOf("; "), window.lastIndexOf(": "))
        .maxOrNull()?.takeIf { it >= FIRST_CHUNK_MIN }?.plus(2)
        ?: window.lastIndexOf(' ').takeIf { it >= FIRST_CHUNK_MIN }?.plus(1)
        ?: return chunks
    val head = first.copy(end = first.start + cut, text = text.substring(0, cut))
    val tail = first.copy(start = first.start + cut, text = text.substring(cut))
    return listOf(head, tail) + chunks.drop(1)
}

private const val FIRST_CHUNK_MAX = 140
private const val FIRST_CHUNK_MIN = 40

/**
 * The engine's word timings, if they fit the audio. Some voices (network ones especially)
 * report positions on a different time base, so the highlight runs ahead of or behind the
 * voice. Timings whose last word lands far from where the text says it should are scaled to
 * the audio's real length; useless ones (all at 0) are replaced by an estimate.
 */
internal fun checkedTimings(text: String, timings: List<WordTiming>, durationMs: Long?): List<WordTiming> {
    if (timings.isEmpty()) return estimateTimings(text, durationMs)
    val duration = durationMs?.takeIf { it > 0 } ?: return timings
    val last = timings.last()
    if (last.startMs <= 0) return estimateTimings(text, durationMs)
    // Where the last word should start, by its position in the text.
    val expected = duration * last.start.toDouble() / text.length.coerceAtLeast(1)
    if (expected < 800) return timings
    val ratio = last.startMs / expected
    if (ratio in 0.6..1.4 && last.startMs < duration) return timings
    val scale = expected / last.startMs
    android.util.Log.d("SpeechFeeder", "word timings off by ${"%.2f".format(ratio)}x; rescaled (audio ${duration} ms)")
    return timings.map { it.copy(startMs = (it.startMs * scale).toLong()) }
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
