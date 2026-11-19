package com.msy.sylph.tts.android

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.msy.sylph.core.model.playback.TtsEngineKind
import com.msy.sylph.tts.api.EngineStatus
import com.msy.sylph.tts.api.FileTtsEngine
import com.msy.sylph.tts.api.SynthesisResult
import com.msy.sylph.tts.api.TtsVoice
import com.msy.sylph.tts.api.Utterance
import com.msy.sylph.tts.api.WordTiming
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * [FileTtsEngine] on top of `android.speech.tts.TextToSpeech` (Google Speech Services or
 * any installed engine). One synthesis runs at a time; Media3 plays the resulting WAVs.
 *
 * @param enginePackage a specific engine (e.g. "com.google.android.tts"), or null for the
 *   user's default.
 */
class AndroidTtsEngine(
    context: Context,
    private val enginePackage: String? = null,
) : FileTtsEngine {

    override val kind = TtsEngineKind.ANDROID

    private val appContext = context.applicationContext
    private val _status = MutableStateFlow<EngineStatus>(EngineStatus.Uninitialized)
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private var tts: TextToSpeech? = null
    private val initLock = Mutex()
    private val synthLock = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val sampleRates = ConcurrentHashMap<String, Int>()
    private val ranges = ConcurrentHashMap<String, MutableList<IntArray>>()
    private val sequence = AtomicLong()

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = Unit

        override fun onBeginSynthesis(utteranceId: String, sampleRateInHz: Int, audioFormat: Int, channelCount: Int) {
            sampleRates[utteranceId] = sampleRateInHz
        }

        /** For synthesizeToFile, [frame] is where this range starts in the written audio. */
        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            ranges.getOrPut(utteranceId) { java.util.Collections.synchronizedList(mutableListOf()) }
                .add(intArrayOf(start, end, frame))
        }
        override fun onDone(utteranceId: String) {
            pending.remove(utteranceId)?.complete(Unit)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) = onError(utteranceId, TextToSpeech.ERROR)

        override fun onError(utteranceId: String, errorCode: Int) {
            pending.remove(utteranceId)?.completeExceptionally(
                IllegalStateException("Speech engine error $errorCode"),
            )
        }
    }

    override suspend fun initialize() = initLock.withLock {
        if (tts != null && _status.value == EngineStatus.Ready) return@withLock
        val result = CompletableDeferred<Int>()
        val engine = withContext(Dispatchers.Main) {
            TextToSpeech(appContext, { result.complete(it) }, enginePackage)
        }
        val code = withTimeoutOrNull(INIT_TIMEOUT_MS) { result.await() }
        if (code != TextToSpeech.SUCCESS) {
            engine.shutdown()
            _status.value = EngineStatus.Unavailable(
                if (code == null) "The speech engine did not respond" else "No text-to-speech engine is available",
            )
            return@withLock
        }
        engine.setOnUtteranceProgressListener(progress)
        tts = engine
        _status.value = EngineStatus.Ready
    }

    override suspend fun voices(): List<TtsVoice> {
        val engine = tts ?: return emptyList()
        return engine.voices.orEmpty()
            .filterNot { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in it.features.orEmpty() }
            .map { it.toTtsVoice() }
            .sortedWith(compareBy({ it.locale }, { it.displayName }))
    }

    override suspend fun synthesizeToFile(utterance: Utterance, output: File): SynthesisResult {
        val engine = tts ?: return SynthesisResult.Failure("Speech engine is not initialised")
        if (utterance.text.isBlank()) return SynthesisResult.Failure("Nothing to say")

        return synthLock.withLock {
            val id = "${utterance.id}@${sequence.incrementAndGet()}"
            val done = CompletableDeferred<Unit>()
            pending[id] = done

            utterance.voiceId?.let { wanted ->
                engine.voices?.firstOrNull { it.name == wanted }?.let { engine.voice = it }
            }
            engine.setSpeechRate(utterance.rate)
            engine.setPitch(utterance.pitch)
            output.parentFile?.mkdirs()

            val rc = engine.synthesizeToFile(utterance.text, Bundle(), output, id)
            if (rc != TextToSpeech.SUCCESS) {
                pending.remove(id)
                return@withLock SynthesisResult.Failure("Speech engine rejected the text ($rc)")
            }
            try {
                withTimeout(SYNTH_TIMEOUT_BASE_MS + utterance.text.length * SYNTH_TIMEOUT_PER_CHAR_MS) { done.await() }
                SynthesisResult.Success(output, wavDurationMs(output), wordTimings(id, utterance.text.length))
            } catch (e: TimeoutCancellationException) {
                pending.remove(id)
                engine.stop()
                SynthesisResult.Failure("Speech synthesis timed out", e)
            } catch (e: IllegalStateException) {
                SynthesisResult.Failure(e.message ?: "Speech synthesis failed", e)
            } finally {
                sampleRates.remove(id)
                ranges.remove(id)
            }
        }
    }

    private fun wordTimings(id: String, textLength: Int): List<WordTiming> {
        val rate = sampleRates[id]?.takeIf { it > 0 } ?: return emptyList()
        val list = ranges[id] ?: return emptyList()
        val raw = synchronized(list) { list.map { it.copyOf() } }
        return decodeRanges(raw, textLength, rate)
    }

    override fun release() {
        pending.values.forEach { it.cancel() }
        pending.clear()
        tts?.shutdown()
        tts = null
        _status.value = EngineStatus.Uninitialized
    }

    companion object {
        private const val INIT_TIMEOUT_MS = 10_000L
        private const val SYNTH_TIMEOUT_BASE_MS = 30_000L
        private const val SYNTH_TIMEOUT_PER_CHAR_MS = 50L

        /** Longest text a single [Utterance] may carry for this engine family. */
        val maxUtteranceLength: Int get() = TextToSpeech.getMaxSpeechInputLength()
    }
}

private fun Voice.toTtsVoice() = TtsVoice(
    id = name,
    displayName = "${locale.displayName} · $name",
    locale = locale.toLanguageTag(),
    requiresNetwork = isNetworkConnectionRequired,
    quality = when {
        quality >= Voice.QUALITY_VERY_HIGH -> TtsVoice.Quality.VERY_HIGH
        quality >= Voice.QUALITY_HIGH -> TtsVoice.Quality.HIGH
        quality >= Voice.QUALITY_NORMAL -> TtsVoice.Quality.NORMAL
        else -> TtsVoice.Quality.LOW
    },
)

/** Duration of a PCM WAV from its header, or null if it is not one. */
internal fun wavDurationMs(file: File): Long? = runCatching {
    RandomAccessFile(file, "r").use { raf ->
        val header = ByteArray(44)
        raf.readFully(header)
        if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        val byteRate = (header[28].toInt() and 0xff) or
            ((header[29].toInt() and 0xff) shl 8) or
            ((header[30].toInt() and 0xff) shl 16) or
            ((header[31].toInt() and 0xff) shl 24)
        if (byteRate <= 0) null else (raf.length() - 44) * 1000 / byteRate
    }
}.getOrNull()
