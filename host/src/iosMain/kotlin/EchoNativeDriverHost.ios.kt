package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry

public actual fun currentDriverPlatformKeys(): List<String> = emptyList()

public actual fun createPlatformNativeDriverHost(
    archive: EchoPackageArchive,
    entry: EchoExtensionEntry,
    cacheBaseDir: String?,
): EchoNativeDriverHost? = null

internal actual fun driverDefaultCacheDir(): String = "."

internal actual fun driverCurrentPid(): Int = 0

internal actual fun driverRandomTokenHex(byteCount: Int): String = ""

internal actual fun driverStageFiles(
    targetDir: String,
    files: Map<String, ByteArray>,
    executableRelPath: String,
    expectedMarker: String,
): String = throw UnsupportedOperationException("External native drivers are not supported on iOS")

internal actual val driverSupportsEnvToken: Boolean = false

internal actual fun driverSpawnProcess(
    executablePath: String,
    args: List<String>,
    workDir: String,
    extraEnv: Map<String, String>,
): PlatformSpawnedProcess = throw UnsupportedOperationException("External native drivers are not supported on iOS")
