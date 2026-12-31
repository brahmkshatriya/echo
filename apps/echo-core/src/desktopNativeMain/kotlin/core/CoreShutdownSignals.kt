package dev.brahmkshatriya.echo.core

internal expect fun installPlatformCoreShutdownSignals(onShutdown: () -> Unit): AutoCloseable
