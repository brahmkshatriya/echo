@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.Foundation.NSHomeDirectory
import platform.posix.getenv
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform

@OptIn(ExperimentalNativeApi::class)
internal actual fun kmPlayerDefaultCacheDirectory(cacheName: String): String? {
    val home = if (NativePlatform.osFamily == OsFamily.IOS) {
        NSHomeDirectory()
    } else {
        getenv("HOME")?.toKString()?.takeIf(String::isNotEmpty) ?: "."
    }
    return "${home.trimEnd('/')}/Library/Caches/KMPlayer/$cacheName"
}
