package dev.brahmkshatriya.echo.core

internal actual fun installPlatformCoreShutdownSignals(onShutdown: () -> Unit): AutoCloseable =
    AutoCloseable {}
