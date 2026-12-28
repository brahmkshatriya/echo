package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.EchoWasmHostConfig
import dev.brahmkshatriya.echo.host.WasmExtensionManager
import dev.brahmkshatriya.echo.host.createPersistentEchoHostConfig
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogEvent
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogger
import dev.brahmkshatriya.wasmtime.WasmtimeRuntime
import dev.brahmkshatriya.wasmtime.loadWasmtimeRuntime
import echo.client.generated.resources.Res
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

private val COLD_COMPILE_NOTICE_DELAY = 1.2.seconds

/**
 * Lazily initializes and manages the Wasmtime runtime and [WasmExtensionManager] instance,
 * including cold-compile status notices surfaced to the UI.
 */
internal class ExtensionWasmHost(
    private val storage: KmpStorage,
    private val dispatcher: CoroutineDispatcher,
    private val uiDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val wasmRuntimeLoader: (suspend () -> WasmtimeRuntime)?,
    private val resolveDefaultWebViewRequester: () -> String,
    private val onRunWebView: suspend (extensionId: String, task: WebViewTask) -> WebViewResult,
    private val onShowMessage: suspend (extensionId: String, text: String, actionLabel: String?) -> Boolean,
    private val onEmitEvent: suspend (extensionId: String, event: ExtensionEvent) -> Unit,
) {
    private var wasmRuntime: WasmtimeRuntime? = null
    private var wasmRuntimeWarmedInSession = false
    private var wasmManager: WasmExtensionManager? = null

    var compileStatus by mutableStateOf(WasmRuntimeCompileStatus.Idle)
        private set

    var compilingExtensionName by mutableStateOf<String?>(null)
        private set

    fun acknowledgeCompileCompleted() {
        if (compileStatus == WasmRuntimeCompileStatus.Completed) {
            compileStatus = WasmRuntimeCompileStatus.Idle
        }
    }

    suspend fun loadEntry(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
        permissionPolicy: EchoExtensionPermissionPolicy,
    ): EchoExtensionHandle {
        val loaded = withWasmColdCompileNotice(extensionName = entry.name) {
            val manager = ensureWasmManager()
            manager.loadPackage(
                archive = archive,
                enabledIds = setOf(entry.id),
                startImmediately = false,
                permissionPolicies = mapOf(entry.id to permissionPolicy),
            ).firstOrNull() ?: error("Extension '${entry.id}' did not instantiate")
        }
        return WasmEchoExtensionHandle(
            delegate = loaded,
            onFeedInvalidated = { event -> onEmitEvent(entry.id, event) },
        )
    }

    suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Boolean = wasmManager?.updatePermissionPolicy(extensionId, policy) == true

    suspend fun unload(id: String) {
        wasmManager?.unload(id)
    }

    fun detachManager(): WasmExtensionManager? {
        val manager = wasmManager
        wasmManager = null
        return manager
    }

    private suspend fun ensureWasmManager(): WasmExtensionManager {
        wasmManager?.let { return it }
        val platformWasmLoader = if (wasmRuntimeLoader == null) {
            createPlatformWasmExtensionLoader()
        } else {
            null
        }
        val runtime = if (platformWasmLoader != null) {
            null
        } else {
            wasmRuntime ?: loadBundledOrCustomWasmRuntime().also { wasmRuntime = it }
        }
        val wasmLogger = WasmtimeExtensionLogger { event ->
            val level = when (event.level) {
                WasmtimeExtensionLogEvent.Level.Debug -> EchoLogLevel.Debug
                WasmtimeExtensionLogEvent.Level.Info -> EchoLogLevel.Info
                WasmtimeExtensionLogEvent.Level.Warning -> EchoLogLevel.Warn
                WasmtimeExtensionLogEvent.Level.Error -> EchoLogLevel.Error
            }
            if (level != EchoLogLevel.Debug) {
                val prefix = event.extensionId?.let { "[$it] " }.orEmpty()
                echoPlatformLog(level, "EchoWasm", "$prefix${event.message}", event.throwable)
            }
        }
        val config: EchoWasmHostConfig = createPersistentEchoHostConfig(
            storage = storage,
            runtime = runtime,
            webViewRunner = { task ->
                onRunWebView(resolveDefaultWebViewRequester(), task)
            },
            extensionWebViewRunner = { extId, task ->
                onRunWebView(extId, task)
            },
            messageSink = { extId, text, actionLabel ->
                onShowMessage(extId, text, actionLabel)
            },
            eventSink = { extId, event ->
                onEmitEvent(extId, event)
            },
            logger = wasmLogger,
            wasmExtensionLoader = platformWasmLoader,
        )
        return WasmExtensionManager(config).also { wasmManager = it }
    }

    private suspend fun loadBundledOrCustomWasmRuntime(): WasmtimeRuntime {
        wasmRuntimeLoader?.let { return it() }
        return withContext(dispatcher) {
            val manifestText = Res.readBytes("files/wasm/runtime.tsv").decodeToString()
            loadWasmtimeRuntime(manifestText) { fileName ->
                Res.readBytes("files/wasm/$fileName")
            }
        }
    }

    private suspend fun <T> withWasmColdCompileNotice(
        extensionName: String?,
        block: suspend () -> T,
    ): T {
        val targetStatus = if (wasmRuntimeWarmedInSession) {
            WasmRuntimeCompileStatus.CompilingExtension
        } else {
            WasmRuntimeCompileStatus.CompilingRuntime
        }
        val noticeJob = scope.launch(uiDispatcher) {
            delay(COLD_COMPILE_NOTICE_DELAY)
            compilingExtensionName = extensionName?.takeIf(String::isNotBlank)
            compileStatus = targetStatus
        }
        return try {
            val result = block()
            noticeJob.cancelAndJoin()
            wasmRuntimeWarmedInSession = true
            withContext(uiDispatcher) {
                compilingExtensionName = null
                if (compileStatus.isCompiling) {
                    compileStatus = WasmRuntimeCompileStatus.Completed
                }
            }
            result
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                noticeJob.cancelAndJoin()
            }
            withContext(NonCancellable + uiDispatcher) {
                compilingExtensionName = null
                if (compileStatus.isCompiling) {
                    compileStatus = WasmRuntimeCompileStatus.Idle
                }
            }
            throw e
        }
    }
}
