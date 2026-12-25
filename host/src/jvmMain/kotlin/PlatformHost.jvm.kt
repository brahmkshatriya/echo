package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind

internal actual fun currentHostPlatform(): PlatformKind {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    return when {
        os.contains("win") -> PlatformKind.Windows
        os.contains("mac") || os.contains("darwin") -> PlatformKind.MacOS
        else -> PlatformKind.Linux
    }
}
