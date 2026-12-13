package com.msy.sylph.core.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The two switches at the top of More, like Mihon's:
 * - Incognito mode: what is read or listened to isn't remembered (no history, reading
 *   position, read marks or time).
 * - Downloaded only: the library shows only what is on the device (EPUBs, and web novels
 *   with downloaded chapters), and web novels' other chapters aren't fetched to read or
 *   listen to them.
 *
 * Kept apart from the backed-up settings: a restored phone doesn't start in either mode.
 */
class ReadingModes(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("modes", Context.MODE_PRIVATE)

    private val _incognito = MutableStateFlow(prefs.getBoolean(KEY_INCOGNITO, false))
    val incognito: StateFlow<Boolean> = _incognito.asStateFlow()

    private val _downloadedOnly = MutableStateFlow(prefs.getBoolean(KEY_DOWNLOADED_ONLY, false))
    val downloadedOnly: StateFlow<Boolean> = _downloadedOnly.asStateFlow()

    fun setIncognito(on: Boolean) {
        _incognito.value = on
        prefs.edit().putBoolean(KEY_INCOGNITO, on).apply()
    }

    fun setDownloadedOnly(on: Boolean) {
        _downloadedOnly.value = on
        prefs.edit().putBoolean(KEY_DOWNLOADED_ONLY, on).apply()
    }

    private companion object {
        const val KEY_INCOGNITO = "incognito"
        const val KEY_DOWNLOADED_ONLY = "downloadedOnly"
    }
}
