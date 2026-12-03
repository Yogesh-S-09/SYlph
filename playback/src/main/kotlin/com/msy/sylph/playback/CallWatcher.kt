package com.msy.sylph.playback

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi

/**
 * Reports when a phone (or VoIP) call starts and ends, without any permission: the audio
 * mode on Android 12+, the call state before. Used while the player is not handling audio
 * focus, so speech still stops for calls.
 */
internal class CallWatcher(context: Context, private val onChange: (inCall: Boolean) -> Unit) {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private var inCall = false
    private var modeListener: Any? = null

    @Suppress("DEPRECATION")
    private var phoneListener: PhoneStateListener? = null

    fun start() {
        if (Build.VERSION.SDK_INT >= 31) startModeListener() else startPhoneListener()
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= 31) {
            (modeListener as? AudioManager.OnModeChangedListener)?.let { runCatching { audio?.removeOnModeChangedListener(it) } }
        } else {
            @Suppress("DEPRECATION")
            phoneListener?.let { appContext.getSystemService(TelephonyManager::class.java)?.listen(it, PhoneStateListener.LISTEN_NONE) }
        }
        modeListener = null
        phoneListener = null
    }

    @RequiresApi(31)
    private fun startModeListener() {
        val listener = AudioManager.OnModeChangedListener { mode -> update(isCallMode(mode)) }
        runCatching { audio?.addOnModeChangedListener(appContext.mainExecutor, listener) }.onSuccess { modeListener = listener }
    }

    @Suppress("DEPRECATION")
    private fun startPhoneListener() {
        val listener = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                update(state != TelephonyManager.CALL_STATE_IDLE)
            }
        }
        // Before Android 12 the call state needs no permission.
        runCatching { appContext.getSystemService(TelephonyManager::class.java)?.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }
            .onSuccess { phoneListener = listener }
    }

    private fun isCallMode(mode: Int): Boolean =
        mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_CALL_SCREENING

    private fun update(now: Boolean) {
        if (now == inCall) return
        inCall = now
        onChange(now)
    }
}
