@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

internal actual fun kmPlayerDefaultCacheDirectory(cacheName: String): String? {
    val root = (
        getenv("LOCALAPPDATA")?.toKString()?.takeIf(String::isNotEmpty)
            ?: getenv("TEMP")?.toKString()?.takeIf(String::isNotEmpty)
            ?: "."
        ).replace('\\', '/').trimEnd('/')
    return "$root/KMPlayer/$cacheName"
}
