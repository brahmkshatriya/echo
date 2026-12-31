@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.desktopEnv
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingDirectory
import dev.brahmkshatriya.echo.app.platform.desktopPathSeparator
import dev.brahmkshatriya.echo.app.platform.desktopReadBytes
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.core.coreCurrentExecutablePath
import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogEvent
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogger
import dev.brahmkshatriya.nanowasm.NanoWasmHostServices
import dev.brahmkshatriya.nanowasm.NanoWasmLimits
import dev.brahmkshatriya.nanowasm.NanoWasmLoadedExtension
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import dev.brahmkshatriya.nanowasm.generated.EchoWasmBridgeNanoWasmProxy
import dev.brahmkshatriya.nanowasm.loadNanoWasmRuntime
import dev.brahmkshatriya.nanowasm.worker.NanoWasmProcessWorkerPool
import dev.brahmkshatriya.nanowasm.worker.NanoWasmWorkerConfig
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private val MINIMAL_WARMUP_WASM = byteArrayOf(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00)

internal class DesktopWasmWorkerLoader(
    private val runtimeDir: String? = resolveDesktopWasmRuntimeDir(),
) : EchoWasmExtensionLoader, WarmableWasmExtensionLoader, UsableWasmExtensionLoader, AutoCloseable {
    private val warmedUp = AtomicBoolean(false)

    override fun isUsable(): Boolean =
        runtimeDir != null && desktopIsExistingDirectory(runtimeDir)

    private val pool = NanoWasmProcessWorkerPool(
        NanoWasmWorkerConfig(
            processNamePrefix = "echo-",
            zygoteProcessName = "echo-zygote",
            useZygote = true,
            runtimeDirectory = runtimeDir,
            fallbackInProcess = true,
            logger = NanoWasmExtensionLogger { event ->
                val level = when (event.level) {
                    NanoWasmExtensionLogEvent.Level.Debug -> EchoLogLevel.Debug
                    NanoWasmExtensionLogEvent.Level.Info -> EchoLogLevel.Info
                    NanoWasmExtensionLogEvent.Level.Warning -> EchoLogLevel.Warn
                    NanoWasmExtensionLogEvent.Level.Error -> EchoLogLevel.Error
                }
                echoPlatformLog(level, "EchoWasm", event.message)
            },
        ),
    )

    override suspend fun warmUp() {
        if (!pool.isProcessIsolationSupported || runtimeDir.isNullOrBlank()) return
        if (!warmedUp.compareAndSet(expectedValue = false, newValue = true)) return
        runCatchingNonCancellation {
            val loaded = pool.loadExtension(
                wasm = MINIMAL_WARMUP_WASM,
                extensionId = "__echo_zygote_warmup__",
                extensionName = "warmup",
                runtimeLoader = null,
                limits = NanoWasmLimits(
                    maxMemoryBytes = 16L * 1024L * 1024L,
                    fuel = 0L,
                    maxExecutionMillis = 5_000L,
                    maxHostCallBytes = 64 * 1024,
                ),
                proxyFactory = { Unit },
            )
            loaded.close()
        }
    }

    override suspend fun load(
        extensionId: String,
        extensionName: String,
        wasmBytes: ByteArray,
        services: NanoWasmHostServices,
        limits: NanoWasmLimits,
    ): NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy> = pool.loadExtension(
        wasm = wasmBytes,
        extensionId = extensionId,
        extensionName = extensionName,
        runtimeLoader = { loadDesktopWasmRuntimeFromDir(runtimeDir) },
        services = services,
        limits = limits,
        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
    )

    override fun close() {
        pool.close()
    }
}

/**
 * Resolves the on-disk Compose resource root (`COMPOSE_RESOURCE_ROOT` or `<exe-dir>/resources`)
 * without importing Compose's generated `Res` classes, keeping headless `echo-core` free of
 * Compose resource/UI runtime dependencies.
 */
fun resolveDesktopResourceRoot(): String? {
    desktopEnv("COMPOSE_RESOURCE_ROOT")
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?.trimEnd('/', '\\')
        ?.takeIf(::desktopIsExistingDirectory)
        ?.let { return it }
    val exePath = coreCurrentExecutablePath() ?: return null
    val exeDir = exePath.substringBeforeLast('/').substringBeforeLast('\\').takeIf(String::isNotEmpty) ?: return null
    val sep = desktopPathSeparator()
    val candidates = listOf(
        "$exeDir${sep}resources",
        "$exeDir$sep..${sep}share${sep}echo${sep}resources",
        "$exeDir$sep..${sep}share${sep}dev.brahmkshatriya.echo${sep}resources",
        "$exeDir$sep..${sep}Resources",
    )
    return candidates.firstOrNull(::desktopIsExistingDirectory)
}

internal fun resolveDesktopWasmRuntimeDir(): String? {
    val root = resolveDesktopResourceRoot() ?: return null
    val sep = desktopPathSeparator()
    val dir = "$root${sep}composeResources${sep}echo.client.generated.resources${sep}files${sep}wasm"
    return dir.takeIf(::desktopIsExistingDirectory)
}

internal fun createDesktopBundledRuntimeSource(): EchoBundledRuntimeSource? {
    val dir = resolveDesktopWasmRuntimeDir() ?: return null
    if (!desktopIsExistingDirectory(dir)) return null
    val sep = desktopPathSeparator()
    return object : EchoBundledRuntimeSource {
        override val onDiskDirectory: String = dir
        override suspend fun readManifestText(): String =
            desktopReadBytes("$dir${sep}runtime.tsv").decodeToString()

        override suspend fun readModuleBytes(fileName: String): ByteArray =
            desktopReadBytes("$dir$sep$fileName")
    }
}

internal suspend fun loadDesktopWasmRuntimeFromDir(runtimeDir: String? = resolveDesktopWasmRuntimeDir()): NanoWasmRuntime {
    val dir = requireNotNull(runtimeDir) {
        "Unable to locate bundled NanoWasm runtime directory (set COMPOSE_RESOURCE_ROOT)"
    }
    val sep = desktopPathSeparator()
    val manifestText = desktopReadBytes("$dir${sep}runtime.tsv").decodeToString()
    return loadNanoWasmRuntime(manifestText) { fileName ->
        desktopReadBytes("$dir$sep$fileName")
    }
}
