@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown

@Composable
internal actual fun rememberDeviceMotion(enabled: Boolean): State<DeviceMotion> {
    val controller = LocalUIViewController.current
    val motion = remember { mutableStateOf(DeviceMotion()) }
    val manager = remember { CMMotionManager() }
    LifecycleResumeEffect(enabled, controller) {
        val filter = DeviceMotionFilter()
        var active = enabled && manager.accelerometerAvailable
        motion.value = DeviceMotion()
        if (active) {
            manager.accelerometerUpdateInterval = 1.0 / 30.0
            manager.startAccelerometerUpdatesToQueue(NSOperationQueue.mainQueue) { data, _ ->
                if (active && data != null) {
                    val rotation =
                        when (controller.view.window?.windowScene?.interfaceOrientation) {
                            UIInterfaceOrientationLandscapeLeft -> 270
                            UIInterfaceOrientationPortraitUpsideDown -> 180
                            UIInterfaceOrientationLandscapeRight -> 90
                            else -> 0
                        }
                    data.acceleration.useContents {
                        // Core Motion reports gravity in g with the opposite sign to proper acceleration.
                        filter.update(
                            -x.toFloat(),
                            -y.toFloat(),
                            -z.toFloat(),
                            data.timestamp,
                            rotation
                        )
                    }?.let { motion.value = it }
                }
            }
        }
        onPauseOrDispose {
            active = false
            manager.stopAccelerometerUpdates()
        }
    }
    return motion
}

@Composable
internal actual fun deviceMotionAccess(): DeviceMotionAccess = remember {
    val hasAccelerometer = CMMotionManager().accelerometerAvailable
    DeviceMotionAccess(granted = hasAccelerometer, supported = hasAccelerometer)
}
