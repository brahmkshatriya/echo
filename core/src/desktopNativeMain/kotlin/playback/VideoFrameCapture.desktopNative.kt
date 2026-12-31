@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.app.playback

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi

actual interface PlatformVideoFrameCapture : AutoCloseable {
    fun renderFrameBgra(
        pixels: COpaquePointer,
        width: Int,
        height: Int,
        stride: Int,
        scale: VideoScale,
    ): Boolean
}
