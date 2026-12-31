package dev.brahmkshatriya.echo.app.platform

import android.os.Build
import android.util.Log
import java.io.File
import java.util.Calendar

class AndroidPlatform : Platform {
    override val name: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    override val deviceName: String = buildAndroidDeviceName()
}

private fun buildAndroidDeviceName(): String {
    val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
    val model = Build.MODEL?.trim().orEmpty()
    return when {
        model.isEmpty() -> manufacturer.ifEmpty { "Android Device" }
        manufacturer.isEmpty() -> model
        model.startsWith(manufacturer, ignoreCase = true) -> model
        else -> "$manufacturer $model"
    }
}

actual fun getPlatform(): Platform = AndroidPlatform()

actual fun currentLocalHour(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

actual fun currentLocalMinute(): Int = Calendar.getInstance().get(Calendar.MINUTE)

actual fun echoPlatformLog(
    level: EchoLogLevel,
    tag: String,
    message: String,
    throwable: Throwable?,
) {
    when (level) {
        EchoLogLevel.Debug -> if (throwable != null) Log.d(tag, message, throwable) else Log.d(tag, message)
        EchoLogLevel.Info -> if (throwable != null) Log.i(tag, message, throwable) else Log.i(tag, message)
        EchoLogLevel.Warn -> if (throwable != null) Log.w(tag, message, throwable) else Log.w(tag, message)
        EchoLogLevel.Error -> if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message)
    }
}

actual fun readLocalFileStat(path: String): LocalFileStat? {
    val file = File(path)
    if (!file.isFile) return null
    return LocalFileStat(sizeBytes = file.length(), modifiedAtEpochMs = file.lastModified())
}

actual fun readLocalDiskBytesOrNull(path: String, maxBytes: Int): ByteArray? {
    if (maxBytes <= 0) return null
    val file = File(path)
    if (!file.isFile) return null
    return runCatching { readFileBounded(file, maxBytes) }.getOrNull()
}
