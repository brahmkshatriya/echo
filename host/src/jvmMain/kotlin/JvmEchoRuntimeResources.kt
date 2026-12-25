package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.wasmtime.WasmtimeRuntime
import dev.brahmkshatriya.wasmtime.loadWasmtimeRuntime

public object JvmEchoRuntimeResources {
    private const val RESOURCE_PREFIX: String = "echo/wasmtime/runtime"

    public suspend fun loadEmbeddedWasmtimeRuntime(
        classLoader: ClassLoader = JvmEchoRuntimeResources::class.java.classLoader,
    ): WasmtimeRuntime {
        val manifestPath = "$RESOURCE_PREFIX/runtime.tsv"
        val manifestText = readResourceBytes(classLoader, manifestPath).decodeToString()
        return loadWasmtimeRuntime(manifestText) { fileName ->
            readResourceBytes(classLoader, "$RESOURCE_PREFIX/$fileName")
        }
    }

    private fun readResourceBytes(classLoader: ClassLoader, path: String): ByteArray =
        classLoader.getResourceAsStream(path)?.use { it.readBytes() }
            ?: error("Embedded Echo Wasmtime runtime resource not found at '$path'")
}
