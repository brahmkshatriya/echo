@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.protocol.EchoCbor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

@Serializable
private data class IosDeckIdArg(val deckId: String)

/**
 * Creates an in-process [EchoNativeDriverHost] for bundled universal `kmplayer.ewasm` on iOS.
 */
public fun createKmPlayerIosDriverHost(): EchoNativeDriverHost = KmPlayerIosDriverHost()

private class KmPlayerIosDriverHost : EchoNativeDriverHost {
    override val platformKey: String = "ios-arm64"
    override val artifact: EchoDriverArtifact = EchoDriverArtifact(
        kind = EchoDriverKind.DesktopProcess,
        path = "in-process",
        sha256 = "",
    )

    private var closed = false
    private val subscribersLock = Mutex()
    private val subscribers = linkedMapOf<String, Channel<EchoPlayerDeckPollResult>>()
    private val unclaimedPushes = linkedMapOf<String, EchoPlayerDeckPollResult>()

    private val engine = KmPlayerDriverEngine(
        platformName = "ios",
        supportsAudioOffload = true,
        supportsVideoShm = false,
        cacheDirResolver = ::resolveIosCacheDir,
        shmController = null,
        httpMethodProxy = LocalHttpMethodProxy(),
        onDeckUpdate = { push ->
            val pollBytes = DriverCbor.encodeToByteArray(
                DriverPollResultDto(state = push.state, events = push.events),
            )
            val decoded = runCatching {
                EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(pollBytes)
            }.getOrNull()
            if (decoded != null) {
                dispatchDeckPush(push.deckId, decoded)
            }
        },
    )

    private suspend fun dispatchDeckPush(deckId: String, decoded: EchoPlayerDeckPollResult) {
        val sub = subscribersLock.withLock {
            val existing = subscribers[deckId]
            if (existing == null) {
                recordUnclaimedPushLocked(deckId, decoded)
            }
            existing
        }
        sub?.trySend(decoded)
    }

    private fun recordUnclaimedPushLocked(deckId: String, decoded: EchoPlayerDeckPollResult) {
        val prev = unclaimedPushes[deckId]
        if (prev == null && unclaimedPushes.size >= 32) {
            unclaimedPushes.keys.firstOrNull()?.let(unclaimedPushes::remove)
        }
        unclaimedPushes[deckId] = if (prev != null && prev.events.isNotEmpty()) {
            decoded.copy(events = prev.events + decoded.events)
        } else {
            decoded
        }
    }

    override suspend fun call(method: String, payload: ByteArray): ByteArray {
        if (closed) {
            throw EchoError.Custom("driver-closed", "iOS KMPlayer driver is closed").asException()
        }
        return engine.dispatch(method, payload)
    }

    override suspend fun pollDeckStateDirect(driverDeckId: String): EchoPlayerDeckPollResult? {
        val raw = call(
            method = "__player.pollState",
            payload = EchoCbor.encodeToByteArray(IosDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(raw)
    }

    override fun observeDeckUpdatesDirect(driverDeckId: String): Flow<EchoPlayerDeckPollResult> = channelFlow {
        val sub = Channel<EchoPlayerDeckPollResult>(Channel.UNLIMITED)
        var pending: EchoPlayerDeckPollResult? = null
        subscribersLock.withLock {
            if (!closed) {
                subscribers[driverDeckId]?.close()
                subscribers[driverDeckId] = sub
                pending = unclaimedPushes.remove(driverDeckId)
            } else {
                sub.close()
            }
        }
        pending?.let { sub.trySend(it) }
        try {
            for (update in sub) send(update)
        } finally {
            withContext(NonCancellable) {
                subscribersLock.withLock {
                    if (subscribers[driverDeckId] === sub) subscribers.remove(driverDeckId)
                }
                sub.close()
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runBlocking { engine.closeAll() }
    }

    override suspend fun closeAsync() {
        if (closed) return
        closed = true
        engine.closeAll()
    }
}

private fun resolveIosCacheDir(cacheName: String): String? {
    val urls = NSFileManager.defaultManager.URLsForDirectory(
        directory = NSCachesDirectory,
        inDomains = NSUserDomainMask,
    )
    val base = (urls.firstOrNull() as? NSURL)?.path?.trimEnd('/') ?: return null
    return "$base/kmplayer/$cacheName"
}
