package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.brahmkshatriya.echo.dsl.ECHO_CREDENTIAL_HEADER
import dev.brahmkshatriya.echo.dsl.EchoCredentials
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.host.KmpStorageEchoCredentialVault
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.host.KmpStorageEchoStorage
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import io.ktor.client.plugins.api.createClientPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Builds native [EchoHostServices] and [NativeHostContext] bindings for extensions, and coordinates
 * foreground and hidden WebView sessions, extension snackbar messages, and extension event streams.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ExtensionNativeHostFactory(
    private val component: ExtensionComponent,
    private val settingsStore: KmpStorageEchoSettingsStore,
    private val credentialVault: KmpStorageEchoCredentialVault,
) {
    private val nativeHttpClients = AtomicReference<Map<String, HttpClient>>(emptyMap())
    private val eventStreamLock = Mutex()
    private val eventStreamJobs = linkedMapOf<String, Job>()
    private val nextRequestId = AtomicLong(1L)
    private val webViewCoordinator = ExtensionWebViewCoordinator(
        uiDispatcher = component.uiDispatcher,
        nextRequestId = { nextRequestId.fetchAndAdd(1L) },
    )

    val pendingMessages = mutableStateListOf<ExtensionSnackbarMessage>()

    val activeWebViewRequest: ActiveWebViewRequest?
        get() = webViewCoordinator.activeInteractiveRequest

    val backgroundWebViewRequests: SnapshotStateList<ActiveWebViewRequest>
        get() = webViewCoordinator.backgroundRequests

    val currentRequestId: Long
        get() = nextRequestId.load()

    fun createNativeHostServices(
        info: ExtensionInfo,
        initialSettings: Map<String, String>,
    ): EchoHostServices {
        val scopeKey = "ext:${info.packageId}:${info.id}"
        val pkgScopeKey = "pkg:${info.packageId}"
        val httpClient = createScopedHttpClient(info.id, scopeKey, pkgScopeKey)
        return EchoHostServices(
            info = info,
            http = httpClient,
            storage = KmpStorageEchoStorage(component.storage.scopedFiles("ext/${info.packageId}/${info.id}")),
            credentials = createCredentialsAdapter(scopeKey),
            messages = object : EchoMessages {
                override suspend fun show(text: String) {
                    showExtensionSnackbar(info.id, text, actionLabel = null)
                }

                override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) {
                    val clicked = showExtensionSnackbar(info.id, text, actionLabel)
                    if (clicked) onAction()
                }
            },
            webView = object : EchoWebView {
                override suspend fun run(task: WebViewTask): WebViewResult =
                    runWebView(info.id, task)
            },
            extensions = object : EchoExtensions {
                override suspend fun list(): List<RemoteExtensionInfo> = emptyList()
                override suspend fun listWith(capability: Capability): List<RemoteExtensionInfo> = emptyList()
                override suspend fun get(id: String): RemoteExtension? = null
            },
            log = object : EchoLogger {
                override suspend fun debug(message: String) = Unit
                override suspend fun info(message: String) = Unit
                override suspend fun warn(message: String) = Unit
                override suspend fun error(message: String, cause: String?) = Unit
            },
            events = { event ->
                emitExtensionEvent(info.id, event)
            },
            packageStorage = KmpStorageEchoStorage(component.storage.scopedFiles("shared/${info.packageId}")),
            packageCredentials = createCredentialsAdapter(pkgScopeKey),
            initialSettings = initialSettings,
            writeSetting = { key, encodedValue ->
                settingsStore.set(info.id, key, encodedValue)
            },
        )
    }

    fun createNativeHostContext(extensionId: String): NativeHostContext {
        val historyReader = object : EchoHistoryReader {
            override suspend fun recentHistory(limit: Int) =
                component.database.history.recentHistory(limit = limit, extensionId = extensionId)

            override suspend fun topTracks(limit: Int) =
                component.database.history.topTracks(limit = limit, extensionId = extensionId)
        }
        val navigator = object : EchoNavigator {
            override fun navigate(route: ExtensionRoute) = Unit

            override fun openMedia(item: MediaItem) {
                component.requestOpenExtensionMedia(
                    extensionId = extensionId,
                    item = item,
                    preferDetailPage = true,
                )
            }

            override fun openMedia(extensionId: String, item: MediaItem, sourceUrl: String): Boolean =
                component.requestOpenExtensionMedia(
                    extensionId = extensionId,
                    item = item,
                    preferDetailPage = true,
                    sourceUrl = sourceUrl,
                )

            override fun openFeed(ref: FeedRef) = Unit

            override fun popBackStack(): Boolean = false
        }
        return NativeHostContext(
            storage = component.storage,
            history = historyReader,
            navigator = navigator,
            openExternalUrl = { url ->
                component.scope.launch {
                    runCatchingNonCancellation { component.handleIncomingUrl(url) }
                }
            },
            resolveExtensionName = { targetId -> component.get(targetId)?.name },
            launchBackground = { block ->
                component.scope.launch {
                    runCatchingNonCancellation { block() }
                }
            },
        )
    }

    suspend fun emitExtensionEvent(extensionId: String, event: ExtensionEvent) {
        if (event is ExtensionEvent.FeedInvalidated) {
            runCatchingNonCancellation {
                component.database.feedCache.invalidate(
                    extensionId = extensionId,
                    accountId = component.getExtensionSnapshot(extensionId)?.activeAccountId,
                    scope = event.scope,
                    feedId = event.feedId,
                )
            }
        }
        component.emitEventToFlows(extensionId, event)
    }

    suspend fun startEventStreamIfSupported(
        extensionId: String,
        handle: EchoExtensionHandle,
    ) {
        if (component.isClosed || Capability.EventStream !in handle.capabilities) return
        eventStreamLock.withLock {
            if (component.isClosed || !currentCoroutineContext().isActive) return@withLock
            eventStreamJobs.remove(extensionId)?.cancel()
            eventStreamJobs[extensionId] = component.scope.launch(component.dispatcher) {
                runCatchingNonCancellation {
                    handle.openEventStream().collect { event ->
                        emitExtensionEvent(extensionId, event)
                    }
                }.logWarnOnFailure("EchoExt") { err ->
                    "Event stream ended for '$extensionId': ${err.message}"
                }
            }
        }
    }

    suspend fun cancelEventStream(extensionId: String) {
        eventStreamLock.withLock {
            eventStreamJobs.remove(extensionId)?.cancel()
        }
    }

    suspend fun showExtensionSnackbar(
        extensionId: String,
        text: String,
        actionLabel: String?,
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val msg = ExtensionSnackbarMessage(
            id = nextRequestId.fetchAndAdd(1L),
            extensionId = extensionId,
            text = text,
            actionLabel = actionLabel,
            deferred = deferred,
        )
        withContext(component.uiDispatcher) {
            pendingMessages.add(msg)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            withContext(NonCancellable + component.uiDispatcher) {
                pendingMessages.removeAll { it.id == msg.id }
            }
            throw e
        }
    }

    fun resolveMessage(messageId: Long, actionClicked: Boolean) {
        val index = pendingMessages.indexOfFirst { it.id == messageId }
        if (index >= 0) {
            val item = pendingMessages.removeAt(index)
            item.deferred.complete(actionClicked)
        }
    }

    suspend fun runWebView(extensionId: String, task: WebViewTask): WebViewResult {
        val effectiveWasmPermissions = component.getExtensionSnapshot(extensionId)
            ?.takeIf { it.runtime == EchoRuntimeKind.Wasm }
            ?.let { ext ->
                EchoPermissionEnforcer.resolve(
                    declared = ext.entry.permissions,
                    declaredShared = ext.manifest.sharedPermissions,
                    policy = ext.permissionPolicy,
                )
            }
        if (effectiveWasmPermissions != null) {
            EchoPermissionEnforcer.checkWebViewUrl(extensionId, effectiveWasmPermissions, task.url)
            task.captureCookieUrls.forEach { cookieUrl ->
                EchoPermissionEnforcer.checkWebViewUrl(extensionId, effectiveWasmPermissions, cookieUrl)
            }
        }
        val cookieUrlAllowed: (String) -> Boolean = if (effectiveWasmPermissions != null) {
            { candidateUrl ->
                EchoPermissionEnforcer.isWebViewUrlAllowed(effectiveWasmPermissions, candidateUrl)
            }
        } else {
            { true }
        }
        val persistentProfile = task.profile as? WebProfile.Persistent
        if (persistentProfile != null) {
            val scopedName = scopedPersistentWebViewProfileName(extensionId, persistentProfile.name)
            component.recordWebViewProfile(extensionId, scopedName)
        }
        val rawResult = webViewCoordinator.run(
            extensionId = extensionId,
            task = task,
            isCookieUrlAllowed = cookieUrlAllowed,
        )
        return if (effectiveWasmPermissions != null && rawResult.cookies.isNotEmpty()) {
            rawResult.copy(cookies = rawResult.cookies.filterKeys(cookieUrlAllowed))
        } else {
            rawResult
        }
    }

    fun completeWebView(requestId: Long, result: WebViewResult) =
        webViewCoordinator.complete(requestId, result)

    fun cancelWebView(requestId: Long) =
        webViewCoordinator.cancel(requestId)

    fun failWebView(requestId: Long, error: Throwable) =
        webViewCoordinator.fail(requestId, error)

    suspend fun cancelWebViews(extensionId: String) =
        webViewCoordinator.cancelForExtension(extensionId)

    fun closeHttpClient(extensionId: String) {
        val removed: HttpClient
        while (true) {
            val current = nativeHttpClients.load()
            val target = current[extensionId] ?: return
            val updated = current - extensionId
            if (nativeHttpClients.compareAndSet(current, updated)) {
                removed = target
                break
            }
        }
        try {
            removed.close()
        } catch (_: Throwable) {
        }
    }

    fun closeAllSync() {
        webViewCoordinator.closeAllSync()
        if (eventStreamLock.tryLock()) {
            try {
                eventStreamJobs.values.forEach { it.cancel() }
                eventStreamJobs.clear()
            } finally {
                eventStreamLock.unlock()
            }
        }
        val clients = nativeHttpClients.exchange(emptyMap())
        clients.values.forEach { client ->
            try {
                client.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun createScopedHttpClient(
        extensionId: String,
        scopeKey: String,
        pkgScopeKey: String,
    ): HttpClient {
        val credentialPlugin = createClientPlugin("EchoCredentials") {
            onRequest { request, _ ->
                val bindingName = request.headers[ECHO_CREDENTIAL_HEADER] ?: return@onRequest
                request.headers.remove(ECHO_CREDENTIAL_HEADER)
                val url = request.url.buildString()
                val resolved = if (bindingName.startsWith("package:")) {
                    credentialVault.resolveHttpHeaders(pkgScopeKey, bindingName.removePrefix("package:"), url)
                } else {
                    credentialVault.resolveHttpHeaders(scopeKey, bindingName, url)
                }
                resolved.forEach { header ->
                    request.headers.remove(header.name)
                    request.headers.append(header.name, header.value)
                }
            }
        }
        val httpClient = HttpClient {
            expectSuccess = false
            followRedirects = true
            install(credentialPlugin)
        }
        var previousClient: HttpClient?
        while (true) {
            val current = nativeHttpClients.load()
            previousClient = current[extensionId]
            val updated = current + (extensionId to httpClient)
            if (nativeHttpClients.compareAndSet(current, updated)) break
        }
        try {
            previousClient?.close()
        } catch (_: Throwable) {
        }
        return httpClient
    }

    private fun createCredentialsAdapter(scopeKey: String): EchoCredentials = object : EchoCredentials {
        override suspend fun get(key: String): String? = credentialVault.get(scopeKey, key)
        override suspend fun put(key: String, value: String) = credentialVault.put(scopeKey, key, value)
        override suspend fun remove(key: String) = credentialVault.remove(scopeKey, key)
        override suspend fun bindHttpHeader(
            name: String,
            headerName: String,
            headerValue: String,
            allowedHosts: List<String>,
        ) = credentialVault.bindHttpHeader(scopeKey, name, headerName, headerValue, allowedHosts)
    }
}
