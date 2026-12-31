@file:OptIn(ExperimentalAtomicApi::class, ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.core.tray.echo_core_shutdown_signal_start
import dev.brahmkshatriya.echo.core.tray.echo_core_shutdown_signal_stop
import dev.brahmkshatriya.echo.core.tray.echo_core_shutdown_signal_wait
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal actual fun installPlatformCoreShutdownSignals(onShutdown: () -> Unit): AutoCloseable {
    if (echo_core_shutdown_signal_start() == 0) {
        return AutoCloseable {}
    }
    val closed = AtomicBoolean(false)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scope.launch {
        val signal = echo_core_shutdown_signal_wait()
        if (signal > 0 && !closed.load()) {
            onShutdown()
        }
    }
    return AutoCloseable {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return@AutoCloseable
        echo_core_shutdown_signal_stop()
        scope.cancel()
    }
}
