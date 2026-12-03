package com.msy.sylph.playback

import android.content.Context
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.Looper

/** Plays the sleep-timer warning sound (also used to preview it in settings). */
object TimerSounds {
    fun play(context: Context, sound: TimerSound, customUri: String?) {
        when (sound) {
            TimerSound.NONE -> Unit
            TimerSound.BEEP -> runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 700)
                Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 1_000)
            }
            TimerSound.NOTIFICATION -> ringtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            TimerSound.CUSTOM -> ringtone(
                context,
                customUri?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            )
        }
    }

    private fun ringtone(context: Context, uri: Uri?) {
        if (uri == null) return
        runCatching { RingtoneManager.getRingtone(context.applicationContext, uri)?.play() }
    }

    /** Display name of a picked ringtone. */
    fun title(context: Context, uri: String?): String? =
        uri?.let { runCatching { RingtoneManager.getRingtone(context, Uri.parse(it))?.getTitle(context) }.getOrNull() }
}
