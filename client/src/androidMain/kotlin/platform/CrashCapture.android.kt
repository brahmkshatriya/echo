package dev.brahmkshatriya.echo.app.platform

import android.content.Context
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PENDING_CRASHES_DIR_NAME: String = "echo_pending_crashes"
private val androidCrashHandlerInstalled = AtomicBoolean(false)

fun installAndroidCrashHandler(context: Context) {
    val appCtx = context.applicationContext ?: context
    if (!androidCrashHandlerInstalled.compareAndSet(false, true)) return
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        try {
            val record = buildPendingCrashRecord(
                throwable = throwable,
                threadName = thread.name,
            )
            val dir = File(appCtx.filesDir, PENDING_CRASHES_DIR_NAME).apply { mkdirs() }
            val file = File(dir, "crash-${record.createdAtMs}-${UUID.randomUUID()}.json")
            file.writeText(PendingCrashJson.encodeToString(PendingCrashRecord.serializer(), record))
        } catch (_: Throwable) {
            // Never mask the original crash if disk storage is unavailable.
        } finally {
            previous?.uncaughtException(thread, throwable)
        }
    }
}

actual fun installFatalCrashHandler() {
    val context = EchoAndroidExtensions.contextOrNull() ?: return
    installAndroidCrashHandler(context)
}

actual suspend fun drainPendingCrashRecords(): List<PendingCrashRecord> = withContext(Dispatchers.IO) {
    val context = EchoAndroidExtensions.contextOrNull() ?: return@withContext emptyList()
    val dir = File(context.filesDir, PENDING_CRASHES_DIR_NAME)
    if (!dir.isDirectory) return@withContext emptyList()
    val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
        ?.sortedBy { it.name }
        ?: return@withContext emptyList()
    buildList(files.size) {
        for (file in files) {
            runCatching {
                val raw = file.readText()
                PendingCrashJson.decodeFromString(PendingCrashRecord.serializer(), raw)
            }.onSuccess { add(it) }
            try {
                file.delete()
            } catch (_: Throwable) {
            }
        }
    }
}
