@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSDate
import platform.UIKit.UIDevice
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.stat
import platform.posix.uname
import platform.posix.utsname

private class IosPlatform : Platform {
    override val name: String = buildString {
        append(UIDevice.currentDevice.systemName)
        append(' ')
        append(UIDevice.currentDevice.systemVersion)
    }

    override val deviceName: String = buildIosDeviceName()
}

private fun buildIosDeviceName(): String {
    val machine = memScoped {
        val info = alloc<utsname>()
        if (uname(info.ptr) == 0) info.machine.toKString().trim().takeIf(String::isNotEmpty) else null
    }
    val model = UIDevice.currentDevice.model.trim().takeIf(String::isNotEmpty)
    return when {
        machine != null && model != null && !machine.equals(model, ignoreCase = true) -> "$model ($machine)"
        machine != null -> machine
        else -> model ?: "iOS Device"
    }
}

actual fun getPlatform(): Platform = IosPlatform()

actual fun currentLocalHour(): Int =
    NSCalendar.currentCalendar.component(NSCalendarUnitHour, fromDate = NSDate()).toInt().coerceIn(0, 23)

actual fun currentLocalMinute(): Int =
    NSCalendar.currentCalendar.component(NSCalendarUnitMinute, fromDate = NSDate()).toInt().coerceIn(0, 59)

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

actual fun readLocalFileStat(path: String): LocalFileStat? = memScoped {
    val st = alloc<stat>()
    if (stat(path, st.ptr) != 0) return null
    if ((st.st_mode.toInt() and S_IFMT.toInt()) != S_IFREG.toInt()) return null
    val mtimeMs = st.st_mtimespec.tv_sec.toLong() * 1_000L + st.st_mtimespec.tv_nsec.toLong() / 1_000_000L
    LocalFileStat(sizeBytes = st.st_size.toLong(), modifiedAtEpochMs = mtimeMs)
}

actual fun readLocalDiskBytesOrNull(path: String, maxBytes: Int): ByteArray? = null
