package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.generateDesktopCsprngHex
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.posix.getpid
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal const val DESKTOP_LINK_IPC_FILE: String = "echo-link-ipc.lock"

sealed interface DesktopIpcCommand {
    data class OpenUrl(val url: String) : DesktopIpcCommand
    data class PlayFiles(val paths: List<String>) : DesktopIpcCommand
    data class Install(val target: String) : DesktopIpcCommand
    data class Uninstall(val idOrPackageId: String) : DesktopIpcCommand
    data object ListExtensions : DesktopIpcCommand
    data object ShowWindow : DesktopIpcCommand
}

sealed interface DesktopIpcResponse {
    data class Ok(val message: String = "") : DesktopIpcResponse
    data class Error(val message: String) : DesktopIpcResponse
}

/**
 * Coordinates single-instance desktop deep-link and CLI command delivery over a loopback TCP
 * socket protected by a per-session random secret token persisted in Echo's cache directory.
 */
object DesktopLinkIpc {
    private var serverJob: Job? = null

    @Volatile
    private var activeLockPayload: String? = null

    suspend fun tryForwardUrl(url: String): Boolean {
        val cleanUrl = url.trim()
        return cleanUrl.isNotEmpty() && trySendCommand(DesktopIpcCommand.OpenUrl(cleanUrl)) is DesktopIpcResponse.Ok
    }

    suspend fun tryForwardPlayFiles(paths: List<String>): Boolean {
        val cleanPaths = paths.map(String::trim).filter(String::isNotEmpty)
        return cleanPaths.isNotEmpty() && trySendCommand(DesktopIpcCommand.PlayFiles(cleanPaths)) is DesktopIpcResponse.Ok
    }

    suspend fun trySendCommand(
        command: DesktopIpcCommand,
        responseTimeout: Duration = defaultTimeoutFor(command),
    ): DesktopIpcResponse? {
        val lock = readLock() ?: return null
        val wire = encodeCommand(lock.second, command)
        return withContext(Dispatchers.Default) {
            val selector = SelectorManager(Dispatchers.Default)
            try {
                val socket = withTimeoutOrNull(1_500.milliseconds) {
                    aSocket(selector).tcp().connect(InetSocketAddress("127.0.0.1", lock.first))
                } ?: return@withContext null
                socket.use { conn ->
                    val out = conn.openWriteChannel(autoFlush = true)
                    out.writeStringUtf8("$wire\n")
                    val input = conn.openReadChannel()
                    val reply = withTimeoutOrNull(responseTimeout) { input.readLine() }
                        ?: return@use DesktopIpcResponse.Error("Timed out waiting for running Echo instance")
                    decodeResponse(reply)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            } finally {
                closeQuietly { selector.close() }
            }
        }
    }

    fun startServer(
        scope: CoroutineScope,
        onCommand: suspend (DesktopIpcCommand) -> DesktopIpcResponse,
    ) {
        if (serverJob?.isActive == true) return
        val token = generateDesktopCsprngHex(16)
        val pid = getpid()
        serverJob = scope.launch(Dispatchers.Default) {
            val selector = SelectorManager(Dispatchers.Default)
            val server = runCatching {
                aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
            }.getOrNull() ?: run {
                closeQuietly { selector.close() }
                return@launch
            }
            val boundPort = (server.localAddress as? InetSocketAddress)?.port ?: 0
            if (boundPort <= 0) {
                closeQuietly { server.close() }
                closeQuietly { selector.close() }
                return@launch
            }
            val lockPayload = "$boundPort|$token|$pid"
            activeLockPayload = lockPayload
            writeDesktopLinkIpcFile(DESKTOP_LINK_IPC_FILE, lockPayload)
            try {
                while (isActive) {
                    val client = try {
                        server.accept()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        break
                    }
                    launch { handleClient(client, token, onCommand) }
                }
            } finally {
                deleteDesktopLinkIpcFileIfMatches(DESKTOP_LINK_IPC_FILE, lockPayload)
                if (activeLockPayload == lockPayload) {
                    activeLockPayload = null
                }
                closeQuietly { server.close() }
                closeQuietly { selector.close() }
            }
        }
    }

    fun stopServer() {
        serverJob?.cancel()
        serverJob = null
        val ownedPayload = activeLockPayload
        activeLockPayload = null
        if (ownedPayload != null) {
            deleteDesktopLinkIpcFileIfMatches(DESKTOP_LINK_IPC_FILE, ownedPayload)
        }
    }

    private suspend fun handleClient(
        client: Socket,
        expectedToken: String,
        onCommand: suspend (DesktopIpcCommand) -> DesktopIpcResponse,
    ) {
        try {
            client.use { conn ->
                val input = conn.openReadChannel()
                val line = withTimeoutOrNull(1_500.milliseconds) { input.readLine() } ?: return@use
                val command = decodeCommand(line, expectedToken) ?: return@use
                val response = try {
                    onCommand(command)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    DesktopIpcResponse.Error(t.message ?: "Command failed")
                }
                val out = conn.openWriteChannel(autoFlush = true)
                out.writeStringUtf8("${encodeResponse(response)}\n")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }
}

private inline fun closeQuietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}

private fun readLock(): Pair<Int, String>? {
    val lockText = readDesktopLinkIpcFile(DESKTOP_LINK_IPC_FILE)?.trim() ?: return null
    val parts = lockText.split('|')
    if (parts.size < 2) return null
    val port = parts[0].toIntOrNull() ?: return null
    val token = parts[1].takeIf(String::isNotEmpty) ?: return null
    return port to token
}

private fun defaultTimeoutFor(command: DesktopIpcCommand): Duration = when (command) {
    is DesktopIpcCommand.Install, is DesktopIpcCommand.Uninstall -> 120.seconds
    is DesktopIpcCommand.ListExtensions,
    is DesktopIpcCommand.OpenUrl,
    is DesktopIpcCommand.PlayFiles,
    DesktopIpcCommand.ShowWindow -> 5.seconds
}

private fun escapeIpcField(value: String): String = buildString(value.length) {
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(ch)
        }
    }
}

private fun unescapeIpcField(value: String): String = buildString(value.length) {
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch == '\\' && i + 1 < value.length) {
            when (value[i + 1]) {
                '\\' -> append('\\')
                'n' -> append('\n')
                'r' -> append('\r')
                't' -> append('\t')
                else -> {
                    append('\\')
                    append(value[i + 1])
                }
            }
            i += 2
        } else {
            append(ch)
            i++
        }
    }
}

private fun encodeCommand(token: String, command: DesktopIpcCommand): String = when (command) {
    is DesktopIpcCommand.OpenUrl -> "$token\tURL\t${escapeIpcField(command.url)}"
    is DesktopIpcCommand.PlayFiles ->
        "$token\tPLAY\t${command.paths.joinToString("\t", transform = ::escapeIpcField)}"
    is DesktopIpcCommand.Install -> "$token\tINSTALL\t${escapeIpcField(command.target)}"
    is DesktopIpcCommand.Uninstall -> "$token\tUNINSTALL\t${escapeIpcField(command.idOrPackageId)}"
    DesktopIpcCommand.ListExtensions -> "$token\tLIST"
    DesktopIpcCommand.ShowWindow -> "$token\tSHOW"
}

private fun decodeCommand(line: String, expectedToken: String): DesktopIpcCommand? {
    val parts = line.split('\t')
    if (parts.size < 2 || parts[0] != expectedToken) return null
    val verb = parts[1]
    val payload = parts.getOrNull(2)?.let(::unescapeIpcField)?.trim().orEmpty()
    return when (verb) {
        "URL" -> payload.takeIf(String::isNotEmpty)?.let(DesktopIpcCommand::OpenUrl)
        "PLAY" -> parts.drop(2)
            .map { unescapeIpcField(it).trim() }
            .filter(String::isNotEmpty)
            .takeIf(List<String>::isNotEmpty)
            ?.let(DesktopIpcCommand::PlayFiles)
        "INSTALL" -> payload.takeIf(String::isNotEmpty)?.let(DesktopIpcCommand::Install)
        "UNINSTALL" -> payload.takeIf(String::isNotEmpty)?.let(DesktopIpcCommand::Uninstall)
        "LIST" -> DesktopIpcCommand.ListExtensions
        "SHOW" -> DesktopIpcCommand.ShowWindow
        else -> {
            // Legacy 2-column format: <token>\t<url>
            val legacyUrl = unescapeIpcField(verb).trim()
            legacyUrl.takeIf(String::isNotEmpty)?.let(DesktopIpcCommand::OpenUrl)
        }
    }
}

private fun encodeResponse(response: DesktopIpcResponse): String = when (response) {
    is DesktopIpcResponse.Ok ->
        if (response.message.isEmpty()) "OK" else "OK\t${escapeIpcField(response.message)}"
    is DesktopIpcResponse.Error ->
        "ERR\t${escapeIpcField(response.message)}"
}

private fun decodeResponse(line: String): DesktopIpcResponse {
    if (line == "OK") return DesktopIpcResponse.Ok()
    if (line.startsWith("OK\t")) return DesktopIpcResponse.Ok(unescapeIpcField(line.substring(3)))
    if (line.startsWith("ERR\t")) return DesktopIpcResponse.Error(unescapeIpcField(line.substring(4)))
    return DesktopIpcResponse.Error(line)
}
