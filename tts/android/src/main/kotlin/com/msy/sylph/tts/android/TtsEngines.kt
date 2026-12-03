package com.msy.sylph.tts.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import com.msy.sylph.tts.api.EngineStatus
import com.msy.sylph.tts.api.TtsVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An installed text-to-speech engine. */
data class TtsEngineInfo(val packageName: String, val label: String)

object TtsEngines {
    /** Engines installed on the device (services handling TTS_SERVICE). */
    fun installed(context: Context): List<TtsEngineInfo> {
        val pm = context.packageManager
        val services = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
        }
        return services.mapNotNull { info ->
            val s = info.serviceInfo ?: return@mapNotNull null
            TtsEngineInfo(s.packageName, info.loadLabel(pm)?.toString()?.ifBlank { null } ?: s.packageName)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    /** The package of the system's default engine, if any. */
    fun defaultPackage(context: Context): String? =
        android.provider.Settings.Secure.getString(context.contentResolver, "tts_default_synth")

    /** Voices of [enginePackage] (null = default engine), from a short-lived engine instance. */
    suspend fun voices(context: Context, enginePackage: String?): Result<List<TtsVoice>> = withContext(Dispatchers.Default) {
        val engine = AndroidTtsEngine(context, enginePackage)
        try {
            engine.initialize()
            when (val s = engine.status.value) {
                is EngineStatus.Unavailable -> Result.failure(IllegalStateException(s.reason))
                else -> Result.success(engine.voices())
            }
        } finally {
            engine.release()
        }
    }
}

/**
 * Speaks short samples aloud (the settings "Test" button). Keeps one engine instance for
 * [enginePackage] until [release].
 */
class TtsPreview(context: Context, private val enginePackage: String?) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: (() -> Unit)? = null

    fun speak(text: String, voiceId: String?, language: String?, rate: Float, pitch: Float) {
        val say: () -> Unit = {
            tts?.let { engine ->
                val voice = voiceId?.let { id -> engine.voices?.firstOrNull { it.name == id } }
                when {
                    voice != null -> engine.voice = voice
                    language != null -> engine.language = java.util.Locale.forLanguageTag(language)
                    else -> engine.defaultVoice?.let { engine.voice = it }
                }
                engine.setSpeechRate(rate)
                engine.setPitch(pitch)
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sylph-preview")
                Unit
            }
        }
        if (ready) {
            say()
            return
        }
        pending = say
        if (tts == null) {
            tts = TextToSpeech(appContext, { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) pending?.invoke()
                pending = null
            }, enginePackage)
        }
    }

    fun stop() {
        tts?.stop()
    }

    fun release() {
        tts?.shutdown()
        tts = null
        ready = false
        pending = null
    }
}
