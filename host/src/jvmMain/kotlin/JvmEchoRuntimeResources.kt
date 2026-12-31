package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import dev.brahmkshatriya.nanowasm.loadNanoWasmRuntime

public object JvmEchoRuntimeResources {
    private const val RESOURCE_PREFIX: String = "echo/nanowasm/runtime"

    public suspend fun loadEmbeddedNanoWasmRuntime(
        classLoader: ClassLoader = JvmEchoRuntimeResources::class.java.classLoader,
    ): NanoWasmRuntime {
        val manifestPath = "$RESOURCE_PREFIX/runtime.tsv"
        val manifestText = readResourceBytes(classLoader, manifestPath).decodeToString()
        return loadNanoWasmRuntime(manifestText) { fileName ->
            readResourceBytes(classLoader, "$RESOURCE_PREFIX/$fileName")
        }
    }

    private fun readResourceBytes(classLoader: ClassLoader, path: String): ByteArray =
        classLoader.getResourceAsStream(path)?.use { it.readBytes() }
            ?: error("Embedded Echo NanoWasm runtime resource not found at '$path'")
}
