package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.desktopEnv
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogEvent
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogger
import dev.brahmkshatriya.wasmtime.WasmtimeHostServices
import dev.brahmkshatriya.wasmtime.WasmtimeLimits
import dev.brahmkshatriya.wasmtime.WasmtimeLoadedExtension
import dev.brahmkshatriya.wasmtime.WasmtimeRuntime
import dev.brahmkshatriya.wasmtime.generated.EchoWasmBridgeWasmtimeProxy
import dev.brahmkshatriya.wasmtime.loadWasmtimeRuntime
import dev.brahmkshatriya.wasmtime.worker.WasmtimeProcessWorkerPool
import dev.brahmkshatriya.wasmtime.worker.WasmtimeWorkerConfig
import echo.client.generated.resources.Res

internal class DesktopWasmWorkerLoader : EchoWasmExtensionLoader {
    private val pool = WasmtimeProcessWorkerPool(
        WasmtimeWorkerConfig(
            processNamePrefix = "echo-",
            zygoteProcessName = "echo-zygote",
            useZygote = true,
            runtimeDirectory = resolveDesktopWasmRuntimeDir(),
            fallbackInProcess = true,
            logger = WasmtimeExtensionLogger { event ->
                val level = when (event.level) {
                    WasmtimeExtensionLogEvent.Level.Debug -> EchoLogLevel.Debug
                    WasmtimeExtensionLogEvent.Level.Info -> EchoLogLevel.Info
                    WasmtimeExtensionLogEvent.Level.Warning -> EchoLogLevel.Warn
                    WasmtimeExtensionLogEvent.Level.Error -> EchoLogLevel.Error
                }
                echoPlatformLog(level, "EchoWasm", event.message)
            },
        ),
    )

    override suspend fun load(
        extensionId: String,
        extensionName: String,
        wasmBytes: ByteArray,
        services: WasmtimeHostServices,
        limits: WasmtimeLimits,
    ): WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy> = pool.loadExtension(
        wasm = wasmBytes,
        extensionId = extensionId,
        extensionName = extensionName,
        runtimeLoader = ::loadBundledDesktopWasmRuntime,
        services = services,
        limits = limits,
        proxyFactory = ::EchoWasmBridgeWasmtimeProxy,
    )
}

private fun resolveDesktopWasmRuntimeDir(): String? {
    val resourceRoot = desktopEnv("COMPOSE_RESOURCE_ROOT")?.trim().orEmpty()
    if (resourceRoot.isEmpty()) return null
    return "$resourceRoot/composeResources/echo.client.generated.resources/files/wasm"
}

private suspend fun loadBundledDesktopWasmRuntime(): WasmtimeRuntime {
    val manifestText = Res.readBytes("files/wasm/runtime.tsv").decodeToString()
    return loadWasmtimeRuntime(manifestText) { fileName ->
        Res.readBytes("files/wasm/$fileName")
    }
}
