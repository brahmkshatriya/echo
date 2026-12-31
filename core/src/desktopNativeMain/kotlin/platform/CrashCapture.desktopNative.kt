@file:OptIn(ExperimentalNativeApi::class, ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

private val desktopCrashHandlerInstalled = AtomicBoolean(false)

private fun pendingCrashesDir(): String =
    "${desktopDataDir()}${desktopPathSeparator()}pending_crashes"

actual fun installFatalCrashHandler() {
    if (!desktopCrashHandlerInstalled.compareAndSet(expectedValue = false, newValue = true)) return
    var previousHook: ((Throwable) -> Unit)? = null
    previousHook = setUnhandledExceptionHook { throwable ->
        try {
            val record = buildPendingCrashRecord(throwable = throwable)
            val dir = pendingCrashesDir()
            desktopEnsureDirectories(dir)
            val filePath = "$dir${desktopPathSeparator()}crash-${record.createdAtMs}-${generateDesktopCsprngHex(4)}.json"
            val payload = PendingCrashJson.encodeToString(PendingCrashRecord.serializer(), record)
            desktopWriteUtf8Atomic(filePath, payload)
        } catch (_: Throwable) {
            // Never mask the original fatal exception if writing fails.
        }
        val prev = previousHook
        if (prev != null) {
            prev(throwable)
        } else {
            terminateWithUnhandledException(throwable)
        }
    }
}

actual suspend fun drainPendingCrashRecords(): List<PendingCrashRecord> = withContext(Dispatchers.IO) {
    val dir = pendingCrashesDir()
    if (!desktopIsExistingDirectory(dir)) return@withContext emptyList()
    val entries = desktopListDirectoryEntries(dir).filter { it.endsWith(".json") }
    if (entries.isEmpty()) return@withContext emptyList()
    val sep = desktopPathSeparator()
    buildList(entries.size) {
        for (name in entries) {
            val path = "$dir$sep$name"
            val raw = desktopReadUtf8OrNull(path)
            if (raw != null) {
                runCatching {
                    PendingCrashJson.decodeFromString(PendingCrashRecord.serializer(), raw)
                }.onSuccess { add(it) }
            }
            desktopDeleteQuietly(path)
        }
    }
}
