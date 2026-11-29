package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

@Composable
internal actual fun rememberDeviceMotion(enabled: Boolean): State<DeviceMotion> =
    remember { mutableStateOf(DeviceMotion()) }

@Composable
internal actual fun deviceMotionAccess(): DeviceMotionAccess =
    DeviceMotionAccess(granted = false, supported = false)
