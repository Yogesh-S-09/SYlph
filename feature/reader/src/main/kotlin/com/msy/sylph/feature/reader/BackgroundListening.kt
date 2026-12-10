package com.msy.sylph.feature.reader

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * Battery optimisation can stop speech with the screen off: phones such as OPPO / realme /
 * OnePlus (ColorOS) and Xiaomi stop background apps aggressively. Sylph asks to be left out
 * of it, and points to the extra per-app switch on ColorOS.
 */
object BackgroundListening {

    /** Whether the system leaves Sylph out of battery optimisation. */
    fun isUnrestricted(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return power.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * Phones with an extra "Allow background activity" switch in App info (ColorOS and its
     * relatives), which battery optimisation alone does not cover.
     */
    val hasBackgroundActivitySwitch: Boolean
        get() = Build.MANUFACTURER.lowercase() in setOf("oppo", "realme", "oneplus")

    /** The system dialog "Let Sylph always run in the background?", or the settings list. */
    @SuppressLint("BatteryLife") // A reading app that plays for hours with the screen off.
    fun requestUnrestricted(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        if (!start(context, direct)) start(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    /** The system list of apps and their battery optimisation (to turn it back on). */
    fun openOptimisationList(context: Context) {
        if (!start(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) openAppInfo(context)
    }

    /** App info, where ColorOS keeps "Battery usage › Allow background activity". */
    fun openAppInfo(context: Context) {
        start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private const val PREFS = "hints"
    private const val KEY_ASKED = "battery_asked"

    internal fun asked(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)

    internal fun markAsked(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_ASKED, true) }
}

/**
 * Asks once, the first time speech plays while battery optimisation still applies to Sylph.
 * Settings › Text-to-speech › Behaviour keeps the option afterwards.
 */
@Composable
fun BackgroundListeningPrompt(playing: Boolean) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        if (playing && !BackgroundListening.asked(context) && !BackgroundListening.isUnrestricted(context)) show = true
    }
    if (!show) return
    val close = {
        BackgroundListening.markAsked(context)
        show = false
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Keep listening with the screen off") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("To save battery, your phone may stop Sylph in the background, which cuts speech off in the middle of a chapter.")
                Text("Let Sylph run without battery restrictions so it keeps reading until you pause it or the sleep timer ends.")
                if (BackgroundListening.hasBackgroundActivitySwitch) {
                    Text(
                        "On this phone, also turn on App info › Battery usage › Allow background activity.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                close()
                BackgroundListening.requestUnrestricted(context)
            }) { Text("Allow") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Not now") } },
    )
}

/** Current state, checked again whenever the screen comes back (e.g. from the system dialog). */
@Composable
internal fun rememberUnrestricted(): Boolean {
    val context = LocalContext.current
    var unrestricted by remember { mutableStateOf(BackgroundListening.isUnrestricted(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { unrestricted = BackgroundListening.isUnrestricted(context) }
    return unrestricted
}
