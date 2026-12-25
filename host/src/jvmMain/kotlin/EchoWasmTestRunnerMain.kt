package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.sandbox.executeForwardedHttpRequest
import dev.brahmkshatriya.wasmtime.WasmValue
import dev.brahmkshatriya.wasmtime.WasmValueType
import dev.brahmkshatriya.wasmtime.Wasmtime
import dev.brahmkshatriya.wasmtime.WasmtimeFunctionType
import dev.brahmkshatriya.wasmtime.WasmtimeInstance
import dev.brahmkshatriya.wasmtime.WasmtimeLimits
import dev.brahmkshatriya.wasmtime.wasmtimeImports
import io.ktor.client.HttpClient
import io.ktor.client.statement.bodyAsBytes
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.exitProcess

/**
 * JVM test host executing Kotlin/Wasm-WASI unit test binaries inside Wasmtime with live `ktor_wasi`
 * HTTP support so `commonTest` tests using `EchoTestRuntime` (or Ktor `HttpClient`) can make real
 * network requests inside `wasmWasiWasmtimeTest`.
 */
public object EchoWasmTestRunnerMain {
    private class ActiveHttpRequest(
        val metadata: ByteArray,
        val body: ByteArray,
    ) {
        var responseMetadata: ByteArray = ByteArray(0)
        var responseBody: ByteArray = ByteArray(0)
    }

    @JvmStatic
    public fun main(args: Array<String>) {
        if (args.isEmpty()) {
            System.err.println("Usage: EchoWasmTestRunnerMain <test.wasm> [test-runner-args...]")
            exitProcess(2)
        }
        val wasmFile = File(args[0])
        if (!wasmFile.isFile) {
            System.err.println("Wasm test file does not exist: ${wasmFile.absolutePath}")
            exitProcess(2)
        }

        // kotlin-test-wasm-wasi's TeamcityAdapter skips argv[0] ("wasmtime") and argv[1] (wasm path).
        val guestArgv: List<ByteArray> = buildList {
            add("wasmtime\u0000".encodeToByteArray())
            add("${wasmFile.name}\u0000".encodeToByteArray())
            for (i in 1 until args.size) {
                add("${args[i]}\u0000".encodeToByteArray())
            }
        }
        val totalArgvBufBytes = guestArgv.sumOf { it.size }

        val httpClient = HttpClient {
            expectSuccess = false
            followRedirects = true
        }
        var nextHandle = 1
        val requests = mutableMapOf<Int, ActiveHttpRequest>()

        val imports = wasmtimeImports {
            function(
                module = "wasi_snapshot_preview1",
                name = "args_sizes_get",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val argcPtr = (call.arguments[0] as WasmValue.I32).value
                val bufSizePtr = (call.arguments[1] as WasmValue.I32).value
                call.memory.write(argcPtr, leInt(guestArgv.size))
                call.memory.write(bufSizePtr, leInt(totalArgvBufBytes))
                listOf(WasmValue.I32(0))
            }

            function(
                module = "wasi_snapshot_preview1",
                name = "args_get",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val argvPtr = (call.arguments[0] as WasmValue.I32).value
                val argvBufPtr = (call.arguments[1] as WasmValue.I32).value
                var bufCursor = argvBufPtr
                guestArgv.forEachIndexed { index, argBytes ->
                    call.memory.write(argvPtr + index * 4, leInt(bufCursor))
                    call.memory.write(bufCursor, argBytes)
                    bufCursor += argBytes.size
                }
                listOf(WasmValue.I32(0))
            }

            function(
                module = "wasi_snapshot_preview1",
                name = "environ_sizes_get",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val countPtr = (call.arguments[0] as WasmValue.I32).value
                val bufSizePtr = (call.arguments[1] as WasmValue.I32).value
                call.memory.write(countPtr, leInt(0))
                call.memory.write(bufSizePtr, leInt(0))
                listOf(WasmValue.I32(0))
            }

            function(
                module = "wasi_snapshot_preview1",
                name = "environ_get",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) {
                listOf(WasmValue.I32(0))
            }

            function(
                module = "wasi_snapshot_preview1",
                name = "clock_res_get",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val resPtr = (call.arguments[1] as WasmValue.I32).value
                call.memory.write(resPtr, leLong())
                listOf(WasmValue.I32(0))
            }

            function(
                module = "wasi_snapshot_preview1",
                name = "sched_yield",
                parameters = emptyList(),
                results = listOf(WasmValueType.I32),
            ) {
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "request_create",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val metaLen = (call.arguments[0] as WasmValue.I32).value
                val bodyLen = (call.arguments[1] as WasmValue.I32).value
                if (metaLen < 0 || bodyLen < 0) return@function listOf(WasmValue.I32(-1))
                val handle = nextHandle++
                requests[handle] = ActiveHttpRequest(ByteArray(metaLen), ByteArray(bodyLen))
                listOf(WasmValue.I32(handle))
            }

            function(
                module = "ktor_wasi",
                name = "request_metadata_byte",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val index = (call.arguments[1] as WasmValue.I32).value
                val value = (call.arguments[2] as WasmValue.I32).value
                if (index !in req.metadata.indices) return@function listOf(WasmValue.I32(-1))
                req.metadata[index] = value.toByte()
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "request_body_byte",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val index = (call.arguments[1] as WasmValue.I32).value
                val value = (call.arguments[2] as WasmValue.I32).value
                if (index !in req.body.indices) return@function listOf(WasmValue.I32(-1))
                req.body[index] = value.toByte()
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "request_metadata_copy",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val ptr = (call.arguments[1] as WasmValue.I32).value
                val len = (call.arguments[2] as WasmValue.I32).value
                if (len != req.metadata.size) return@function listOf(WasmValue.I32(-1))
                if (len > 0) call.memory.read(ptr, len).copyInto(req.metadata)
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "request_body_copy",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val ptr = (call.arguments[1] as WasmValue.I32).value
                val len = (call.arguments[2] as WasmValue.I32).value
                if (len != req.body.size) return@function listOf(WasmValue.I32(-1))
                if (len > 0) call.memory.read(ptr, len).copyInto(req.body)
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "request_execute",
                parameters = listOf(WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val status = try {
                    val fields = decodeMetadata(req.metadata)
                    if (fields.size < 2 || (fields.size - 2) % 2 != 0) return@function listOf(WasmValue.I32(-1))
                    val method = fields[0]
                    val url = fields[1]
                    val headers = fields.drop(2).chunked(2).map { [k, v] -> k to v }
                    val [respStatus, respHeaders, respBody] = runBlocking {
                        executeKtorRequest(httpClient, method, url, headers, req.body)
                    }
                    req.responseMetadata = encodeMetadata(
                        buildList {
                            add(respStatus.toString())
                            respHeaders.forEach { [k, v] ->
                                add(k.replace('\u0000', ' '))
                                add(v.replace('\u0000', ' '))
                            }
                        },
                    )
                    req.responseBody = respBody
                    0
                } catch (_: Throwable) {
                    -1
                }
                listOf(WasmValue.I32(status))
            }

            function(
                module = "ktor_wasi",
                name = "response_metadata_length",
                parameters = listOf(WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                listOf(WasmValue.I32(req.responseMetadata.size))
            }

            function(
                module = "ktor_wasi",
                name = "response_metadata_byte",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val index = (call.arguments[1] as WasmValue.I32).value
                if (index !in req.responseMetadata.indices) return@function listOf(WasmValue.I32(-1))
                listOf(WasmValue.I32(req.responseMetadata[index].toInt() and 0xFF))
            }

            function(
                module = "ktor_wasi",
                name = "response_metadata_copy",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val ptr = (call.arguments[1] as WasmValue.I32).value
                val len = (call.arguments[2] as WasmValue.I32).value
                if (len != req.responseMetadata.size) return@function listOf(WasmValue.I32(-1))
                if (len > 0) call.memory.write(ptr, req.responseMetadata)
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "response_body_length",
                parameters = listOf(WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                listOf(WasmValue.I32(req.responseBody.size))
            }

            function(
                module = "ktor_wasi",
                name = "response_body_byte",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val index = (call.arguments[1] as WasmValue.I32).value
                if (index !in req.responseBody.indices) return@function listOf(WasmValue.I32(-1))
                listOf(WasmValue.I32(req.responseBody[index].toInt() and 0xFF))
            }

            function(
                module = "ktor_wasi",
                name = "response_body_copy",
                parameters = listOf(WasmValueType.I32, WasmValueType.I32, WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val req = requests[(call.arguments[0] as WasmValue.I32).value] ?: return@function listOf(WasmValue.I32(-1))
                val ptr = (call.arguments[1] as WasmValue.I32).value
                val len = (call.arguments[2] as WasmValue.I32).value
                if (len != req.responseBody.size) return@function listOf(WasmValue.I32(-1))
                if (len > 0) call.memory.write(ptr, req.responseBody)
                listOf(WasmValue.I32(0))
            }

            function(
                module = "ktor_wasi",
                name = "request_close",
                parameters = listOf(WasmValueType.I32),
                results = listOf(WasmValueType.I32),
            ) { call ->
                val handle = (call.arguments[0] as WasmValue.I32).value
                requests.remove(handle)
                listOf(WasmValue.I32(0))
            }
        }

        val limits = WasmtimeLimits(
            maxModuleBytes = 0,
            maxMemoryBytes = 0L,
            fuel = 0L,
            maxExecutionMillis = 0L,
            maxTableElements = 0L,
            maxHostCallBytes = 0,
            maxOutputBytes = 0L,
            maxHttpResponseBytes = 0,
            maxWasiPollMillis = 0L,
        )

        var instance: WasmtimeInstance? = null
        try {
            instance = Wasmtime.load(
                wasm = wasmFile.readBytes(),
                limits = limits,
                imports = imports,
            )
            instance.call("startUnitTests", WasmtimeFunctionType())
        } catch (t: Throwable) {
            System.err.println(t.message ?: t.toString())
            exitProcess(1)
        } finally {
            try {
                instance?.close()
            } catch (_: Throwable) {
            }
            try {
                httpClient.close()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun executeKtorRequest(
        client: HttpClient,
        methodName: String,
        url: String,
        headers: List<Pair<String, String>>,
        body: ByteArray,
    ): Triple<Int, List<Pair<String, String>>, ByteArray> {
        val response = executeForwardedHttpRequest(
            client = client,
            url = url,
            method = methodName,
            headers = headers,
            body = body,
        )
        val responseHeaders = response.headers.entries().flatMap { (name, values) ->
            values.map { value -> name to value }
        }
        return Triple(response.status.value, responseHeaders, response.bodyAsBytes())
    }

    private fun decodeMetadata(metadata: ByteArray): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        metadata.forEachIndexed { index, value ->
            if (value.toInt() == 0) {
                result += metadata.copyOfRange(start, index).decodeToString()
                start = index + 1
            }
        }
        require(start == metadata.size) { "Unterminated ktor_wasi HTTP metadata" }
        return result
    }

    private fun encodeMetadata(fields: List<String>): ByteArray {
        val encoded = fields.map { it.encodeToByteArray() }
        val size = encoded.sumOf { it.size + 1 }
        return ByteArray(size).also { output ->
            var offset = 0
            encoded.forEach { field ->
                field.copyInto(output, offset)
                offset += field.size
                output[offset++] = 0
            }
        }
    }

    private fun leInt(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun leLong(): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(1).array()
}
