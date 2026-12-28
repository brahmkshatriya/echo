@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class, ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

private val iosCrashHandlerInstalled = AtomicBoolean(false)

private fun iosPendingCrashesDir(): String? {
    val dirs = NSSearchPathForDirectoriesInDomains(
        NSApplicationSupportDirectory,
        NSUserDomainMask,
        true,
    )
    val base = dirs.firstOrNull() as? String ?: return null
    return "$base/echo/pending_crashes"
}

actual fun installFatalCrashHandler() {
    if (!iosCrashHandlerInstalled.compareAndSet(expectedValue = false, newValue = true)) return
    var previousHook: ((Throwable) -> Unit)? = null
    previousHook = setUnhandledExceptionHook { throwable ->
        try {
            val dir = iosPendingCrashesDir()
            if (dir != null) {
                val fm = NSFileManager.defaultManager
                fm.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
                val record = buildPendingCrashRecord(throwable = throwable)
                val payload = PendingCrashJson.encodeToString(PendingCrashRecord.serializer(), record)
                val filePath = "$dir/crash-${record.createdAtMs}-${NSUUID().UUIDString}.json"
                @Suppress("CAST_NEVER_SUCCEEDS")
                (payload as NSString).writeToFile(
                    filePath,
                    atomically = true,
                    encoding = NSUTF8StringEncoding,
                    error = null,
                )
            }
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
    val dir = iosPendingCrashesDir() ?: return@withContext emptyList()
    val fm = NSFileManager.defaultManager
    val names = fm.contentsOfDirectoryAtPath(dir, error = null)
        ?.filterIsInstance<String>()
        ?.filter { it.endsWith(".json") }
        ?.sorted()
        ?: return@withContext emptyList()
    buildList(names.size) {
        for (name in names) {
            val path = "$dir/$name"
            val raw = runCatching {
                NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
            }.getOrNull()
            if (raw != null) {
                runCatching {
                    PendingCrashJson.decodeFromString(PendingCrashRecord.serializer(), raw)
                }.onSuccess { add(it) }
            }
            try {
                fm.removeItemAtPath(path, error = null)
            } catch (_: Throwable) {
            }
        }
    }
}
