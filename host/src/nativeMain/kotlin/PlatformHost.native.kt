@file:OptIn(ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform

internal actual fun currentHostPlatform(): PlatformKind = when (Platform.osFamily) {
    OsFamily.MACOSX -> PlatformKind.MacOS
    OsFamily.IOS -> PlatformKind.IOS
    OsFamily.WINDOWS -> PlatformKind.Windows
    else -> PlatformKind.Linux
}

internal actual fun readZipArchiveEntries(zipBytes: ByteArray): Map<String, ByteArray> =
    parseZipEntriesPureKotlin(zipBytes)
