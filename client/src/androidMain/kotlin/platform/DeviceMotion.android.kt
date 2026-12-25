package dev.brahmkshatriya.echo.app.platform

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleStartEffect

@Composable
internal actual fun rememberDeviceMotion(enabled: Boolean): State<DeviceMotion> {
    val context = LocalContext.current
    val view = LocalView.current
    val motion = remember { mutableStateOf(DeviceMotion()) }
    LifecycleStartEffect(context, view, enabled) {
        // The listener follows player visibility, including when another window has focus.
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor =
            if (enabled) manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, false) else null
        motion.value = DeviceMotion()
        val filter = DeviceMotionFilter()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                filter.update(
                    (event.values[0] / STANDARD_GRAVITY).toFloat(),
                    (event.values[1] / STANDARD_GRAVITY).toFloat(),
                    (event.values[2] / STANDARD_GRAVITY).toFloat(),
                    event.timestamp / 1_000_000_000.0,
                    (view.display?.rotation ?: 0) * 90,
                )?.let { motion.value = it }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        // A single ~30 Hz listener serves the shader and every kinetic layer.
        if (sensor != null) manager.registerListener(listener, sensor, 33_333)
        onStopOrDispose { if (sensor != null) manager.unregisterListener(listener) }
    }
    return motion
}

@Composable
internal actual fun deviceMotionAccess(): DeviceMotionAccess {
    val context = LocalContext.current
    return remember(context) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val hasAccelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, false) != null
        DeviceMotionAccess(granted = hasAccelerometer, supported = hasAccelerometer)
    }
}
