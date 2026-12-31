@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

private object WasmPlatform : Platform {
    override val name: String = "WebAssembly"
    override val deviceName: String
        get() = browserDeviceName()
}

private fun browserDeviceName(): String = js("navigator.userAgent || 'Browser'")

actual fun getPlatform(): Platform = WasmPlatform

@JsFun("() => new Date().getHours()")
private external fun jsCurrentLocalHour(): Int

@JsFun("() => new Date().getMinutes()")
private external fun jsCurrentLocalMinute(): Int

actual fun currentLocalHour(): Int = jsCurrentLocalHour().coerceIn(0, 23)

actual fun currentLocalMinute(): Int = jsCurrentLocalMinute().coerceIn(0, 59)

actual fun echoPlatformLog(
    level: EchoLogLevel,
    tag: String,
    message: String,
    throwable: Throwable?,
) {
    if (level == EchoLogLevel.Debug) return
    val detail = throwable?.let { " (${it.message ?: it::class.simpleName})" }.orEmpty()
    println("[$tag/${level.name}] $message$detail")
}

actual fun readLocalFileStat(path: String): LocalFileStat? = null

actual fun readLocalDiskBytesOrNull(path: String, maxBytes: Int): ByteArray? = null
