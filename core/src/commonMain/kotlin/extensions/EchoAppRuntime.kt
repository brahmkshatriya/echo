package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.errors.importPendingFatalCrashesAsync
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.platform.installFatalCrashHandler
import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared bootstrap and orderly shutdown container coordinating [PlaybackComponent],
 * [ExtensionComponent], and [ExtensionPlaybackBridge] across platform app entrypoints.
 */
class EchoAppRuntime(
    val playback: PlaybackComponent,
    val extensions: ExtensionComponent,
    val playbackBridge: ExtensionPlaybackBridge,
) : AutoCloseable {

    fun start(
        onResumableStateChanged: ((Boolean) -> Unit)? = null,
        initializeExtensions: Boolean = true,
    ): EchoAppRuntime {
        installFatalCrashHandler()
        extensions.importPendingFatalCrashesAsync()
        if (onResumableStateChanged != null) {
            playbackBridge.onResumableStateChanged = onResumableStateChanged
        }
        playbackBridge.attach()
        if (initializeExtensions) {
            extensions.ensureInitializedAsync()
        }
        return this
    }

    /**
     * Flushes final playback position and closes playback resources BEFORE closing extensions
     * so active extension-backed player decks and DB writes complete cleanly.
     */
    suspend fun closeAndJoin(flushTimeoutMs: Long = 500L) {
        withTimeoutOrNull(flushTimeoutMs.milliseconds) {
            runCatchingNonCancellation { playbackBridge.flushPlaybackPosition() }
        }
        playbackBridge.close()
        playback.close()
        extensions.closeAndJoin()
    }

    /** Synchronous shutdown enforcing safe teardown order: playback BEFORE extensions. */
    override fun close() {
        playbackBridge.close()
        playback.close()
        extensions.close()
    }

    companion object {
        fun create(
            playback: PlaybackComponent,
            builtInExtensions: List<BuiltInExtensionRegistration> = emptyList(),
            builtInArchives: List<BuiltInExtensionArchive> = emptyList(),
            inProcessDrivers: Map<String, () -> EchoNativeDriverHost> = emptyMap(),
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            uiDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
            appId: String = "dev.brahmkshatriya.echo",
            watchDirectories: Boolean = true,
            autoCheckUpdates: Boolean = true,
            onResumableStateChanged: ((Boolean) -> Unit)? = null,
            initializeExtensions: Boolean = true,
            initialForeground: Boolean = true,
            remoteExtensionHost: RemoteExtensionHostDelegate? = null,
            remotePlaybackBridge: RemotePlaybackBridgeDelegate? = null,
        ): EchoAppRuntime {
            val extensions = createExtensionComponent(
                dispatcher = dispatcher,
                uiDispatcher = uiDispatcher,
                appId = appId,
                builtInExtensions = builtInExtensions,
                builtInArchives = builtInArchives,
                inProcessDrivers = inProcessDrivers,
                watchDirectories = watchDirectories && remoteExtensionHost == null,
                autoCheckUpdates = autoCheckUpdates && remoteExtensionHost == null,
                initialForeground = initialForeground,
                remoteHost = remoteExtensionHost,
            )
            val bridge = ExtensionPlaybackBridge(
                extensions = extensions,
                session = playback.session,
                scope = playback.session.scope,
                remoteBridge = remotePlaybackBridge,
            )
            return EchoAppRuntime(playback, extensions, bridge).start(
                onResumableStateChanged = onResumableStateChanged,
                initializeExtensions = initializeExtensions,
            )
        }

        /**
         * Creates a headless core [EchoAppRuntime] that runs Wasm and built-in universal extensions.
         */
        fun createHeadlessCore(
            playback: PlaybackComponent,
            builtInExtensions: List<BuiltInExtensionRegistration> = emptyList(),
            builtInArchives: List<BuiltInExtensionArchive> = emptyList(),
            inProcessDrivers: Map<String, () -> EchoNativeDriverHost> = emptyMap(),
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            uiDispatcher: CoroutineDispatcher = dispatcher,
            appId: String = "dev.brahmkshatriya.echo",
            watchDirectories: Boolean = true,
            autoCheckUpdates: Boolean = true,
            initialForeground: Boolean = false,
        ): EchoAppRuntime {
            val extensions = createExtensionComponent(
                dispatcher = dispatcher,
                uiDispatcher = uiDispatcher,
                appId = appId,
                builtInExtensions = builtInExtensions,
                builtInArchives = builtInArchives,
                inProcessDrivers = inProcessDrivers,
                platformWasmLoaderFactory = ::createPlatformWasmExtensionLoader,
                watchDirectories = watchDirectories,
                autoCheckUpdates = autoCheckUpdates,
                initialForeground = initialForeground,
            )
            val bridge = ExtensionPlaybackBridge(
                extensions = extensions,
                session = playback.session,
                scope = playback.session.scope,
            )
            return EchoAppRuntime(playback, extensions, bridge).start(
                initializeExtensions = true,
            )
        }

        /**
         * Creates a thin remote GUI [EchoAppRuntime] delegating all extension execution, Wasm
         * workers, and playback to `echo-core` so the UI binary does not link local Wasm loaders.
         */
        fun createRemoteClient(
            playback: PlaybackComponent,
            remoteExtensionHost: RemoteExtensionHostDelegate,
            remotePlaybackBridge: RemotePlaybackBridgeDelegate,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            uiDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
            appId: String = "dev.brahmkshatriya.echo",
        ): EchoAppRuntime {
            val extensions = createExtensionComponent(
                dispatcher = dispatcher,
                uiDispatcher = uiDispatcher,
                appId = appId,
                builtInExtensions = emptyList(),
                platformWasmLoaderFactory = null,
                watchDirectories = false,
                autoCheckUpdates = false,
                initialForeground = true,
                remoteHost = remoteExtensionHost,
            )
            val bridge = ExtensionPlaybackBridge(
                extensions = extensions,
                session = playback.session,
                scope = playback.session.scope,
                remoteBridge = remotePlaybackBridge,
            )
            return EchoAppRuntime(playback, extensions, bridge).start(
                initializeExtensions = false,
            )
        }
    }
}
