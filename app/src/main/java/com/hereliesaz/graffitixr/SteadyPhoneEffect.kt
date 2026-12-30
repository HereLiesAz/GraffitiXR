package com.hereliesaz.graffitixr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hereliesaz.graffitixr.common.model.SteadyDetector
import kotlin.math.sqrt

/** How quickly the average that shake is measured against follows the accelerometer, per sample. */
private const val AVERAGE_FOLLOW = 0.1f

/**
 * Reports whether the phone is standing still (see [SteadyDetector]) while [enabled] and on screen.
 * [mounted] says it is on a tripod whatever the sensors read. Without an accelerometer it never is.
 */
@Composable
fun SteadyPhoneEffect(enabled: Boolean, mounted: Boolean, onSteady: (Boolean) -> Unit) {
    val context = LocalContext.current
    val report by rememberUpdatedState(onSteady)
    LifecycleResumeEffect(enabled, mounted) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        var listener: SensorEventListener? = null
        if (enabled && mounted) {
            report(true)
        } else if (enabled && sensors != null && accelerometer != null) {
            val detector = SteadyDetector()
            var turn = 0f
            val average = FloatArray(3)
            var seeded = false
            var steady = false
            val heard = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
                        turn = length(event.values[0], event.values[1], event.values[2])
                        return
                    }
                    if (!seeded) {
                        event.values.copyInto(average, endIndex = 3)
                        seeded = true
                    }
                    val shake = length(
                        event.values[0] - average[0], event.values[1] - average[1], event.values[2] - average[2],
                    )
                    for (axis in 0..2) average[axis] += AVERAGE_FOLLOW * (event.values[axis] - average[axis])
                    val now = detector.sample(event.timestamp, turn, shake)
                    if (now != steady) {
                        steady = now
                        report(now)
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            sensors.registerListener(heard, accelerometer, SensorManager.SENSOR_DELAY_UI)
            sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
                sensors.registerListener(heard, it, SensorManager.SENSOR_DELAY_UI)
            }
            listener = heard
        }
        onPauseOrDispose {
            listener?.let { sensors?.unregisterListener(it) }
            report(false)
        }
    }
}

private fun length(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)
