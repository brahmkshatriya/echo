@file:OptIn(ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CpuArchitecture
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform

private val GENERIC_DMI_VALUES = setOf(
    "default string",
    "none",
    "not applicable",
    "not specified",
    "oem",
    "system manufacturer",
    "system product name",
    "to be filled by o.e.m.",
    "unknown",
)

class DesktopNativePlatform : Platform {
    override val name: String = buildDesktopPlatformName()
    override val deviceName: String = buildDesktopDeviceName()
}

private fun buildDesktopPlatformName(): String {
    val os = when (NativePlatform.osFamily) {
        OsFamily.LINUX -> "Linux"
        OsFamily.MACOSX -> "macOS"
        OsFamily.WINDOWS -> "Windows"
        else -> NativePlatform.osFamily.name
    }
    val arch = when (NativePlatform.cpuArchitecture) {
        CpuArchitecture.X64 -> "x64"
        CpuArchitecture.ARM64 -> "arm64"
        else -> NativePlatform.cpuArchitecture.name.lowercase()
    }
    return "$os ($arch)"
}

private fun buildDesktopDeviceName(): String {
    if (NativePlatform.osFamily == OsFamily.LINUX) {
        readLinuxDmiDeviceName()?.let { return it }
    }
    val arch = when (NativePlatform.cpuArchitecture) {
        CpuArchitecture.X64 -> "x64"
        CpuArchitecture.ARM64 -> "arm64"
        else -> NativePlatform.cpuArchitecture.name.lowercase()
    }
    return when (NativePlatform.osFamily) {
        OsFamily.MACOSX -> if (arch == "arm64") "Apple Silicon Mac" else "Mac ($arch)"
        OsFamily.WINDOWS -> "Windows PC ($arch)"
        OsFamily.LINUX -> "Linux PC ($arch)"
        else -> "${NativePlatform.osFamily.name} ($arch)"
    }
}

private fun readLinuxDmiDeviceName(): String? {
    val vendor = readDmiValue("/sys/devices/virtual/dmi/id/sys_vendor")
        ?: readDmiValue("/sys/devices/virtual/dmi/id/board_vendor")
    val product = readDmiValue("/sys/devices/virtual/dmi/id/product_name")
        ?: readDmiValue("/sys/devices/virtual/dmi/id/board_name")
    return when {
        product == null -> vendor
        vendor == null -> product
        product.startsWith(vendor, ignoreCase = true) -> product
        else -> "$vendor $product"
    }
}

private fun readDmiValue(path: String): String? = desktopReadUtf8OrNull(path)
    ?.trim()
    ?.takeIf { it.isNotEmpty() && it.lowercase() !in GENERIC_DMI_VALUES }

actual fun getPlatform(): Platform = DesktopNativePlatform()

actual fun echoPlatformLog(
    level: EchoLogLevel,
    tag: String,
    message: String,
    throwable: Throwable?,
) {
    if (level == EchoLogLevel.Debug) return
    val detail = throwable?.let { " (${it.message ?: it::class.simpleName})" }.orEmpty()
    println("[$tag/${level.name}] $message$detail")
}

actual fun readLocalDiskBytesOrNull(path: String, maxBytes: Int): ByteArray? =
    if (maxBytes <= 0 || !desktopIsExistingRegularFile(path)) {
        null
    } else {
        runCatching { desktopReadBytes(path, maxBytes = maxBytes.toLong()) }.getOrNull()
    }
