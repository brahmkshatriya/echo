@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

internal actual fun kmPlayerDefaultCacheDirectory(cacheName: String): String? {
    val xdg = getenv("XDG_CACHE_HOME")?.toKString()?.takeIf(String::isNotEmpty)
    val home = getenv("HOME")?.toKString()?.takeIf(String::isNotEmpty) ?: "."
    val base = (xdg ?: "$home/.cache").trimEnd('/')
    return "$base/kmplayer/$cacheName"
}
