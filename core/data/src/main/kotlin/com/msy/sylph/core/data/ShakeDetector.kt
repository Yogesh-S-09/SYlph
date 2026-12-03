package com.msy.sylph.core.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlin.math.sqrt

/**
 * Calls [onShake] when the phone is shaken: two strong jolts within a second (one jolt is
 * often just the phone being put down or turned over in bed).
 */
internal class ShakeDetector(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val sensors = context.applicationContext.getSystemService(SensorManager::class.java)
    private var lastJolt = 0L
    private var jolts = 0
    private var lastShake = 0L

    /** Starts listening; false if the phone has no accelerometer. */
    fun start(): Boolean {
        val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        return sensors.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        sensors?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        if (g < JOLT_G) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastJolt < SAME_JOLT_MS) return
        if (now - lastJolt > JOLT_WINDOW_MS) jolts = 0
        lastJolt = now
        if (++jolts >= JOLTS && now - lastShake > COOLDOWN_MS) {
            jolts = 0
            lastShake = now
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val JOLT_G = 2.2f
        const val JOLTS = 2
        const val SAME_JOLT_MS = 120L
        const val JOLT_WINDOW_MS = 1_000L
        const val COOLDOWN_MS = 2_000L
    }
}
