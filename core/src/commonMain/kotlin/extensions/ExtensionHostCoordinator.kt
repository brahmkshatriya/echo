package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.runCatchingNonCancellation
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
 * Coordinates foreground and hidden WebView sessions, extension snackbar messages,
 * and background extension event streams.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ExtensionHostCoordinator(
    private val component: ExtensionComponent,
) {
    private val backgroundEventsLock = Mutex()
    private val backgroundEventsJobs = linkedMapOf<String, Job>()
    private val nextRequestId = AtomicLong(1L)
    private val webViewCoordinator = ExtensionWebViewCoordinator(
        uiDispatcher = component.uiDispatcher,
        nextRequestId = { nextRequestId.fetchAndAdd(1L) },
    )

    val pendingMessages = mutableStateListOf<ExtensionSnackbarMessage>()
    private val remoteMessageCallbacks = AtomicReference<Map<Long, (Boolean) -> Unit>>(emptyMap())

    var externalWebViewHandler: (suspend (extensionId: String, task: WebViewTask, isCookieUrlAllowed: (String) -> Boolean) -> WebViewResult)? = null
    var externalMessageHandler: (suspend (extensionId: String, text: String, actionLabel: String?) -> Boolean)? = null

    val activeWebViewRequest: ActiveWebViewRequest?
        get() = webViewCoordinator.activeInteractiveRequest

    val backgroundWebViewRequests: SnapshotStateList<ActiveWebViewRequest>
        get() = webViewCoordinator.backgroundRequests

    val currentRequestId: Long
        get() = nextRequestId.load()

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

    suspend fun startBackgroundEventsIfSupported(
        extensionId: String,
        handle: EchoExtensionHandle,
    ) {
        if (component.isClosed || Capability.BackgroundEvents !in handle.capabilities) return
        backgroundEventsLock.withLock {
            if (component.isClosed || !currentCoroutineContext().isActive) return@withLock
            backgroundEventsJobs.remove(extensionId)?.cancel()
            backgroundEventsJobs[extensionId] = component.scope.launch(component.dispatcher) {
                runCatchingNonCancellation {
                    handle.openBackgroundEvents().collect { event ->
                        emitExtensionEvent(extensionId, event)
                    }
                }.logWarnOnFailure("EchoExt") { err ->
                    "Background events ended for '$extensionId': ${err.message}"
                }
            }
        }
    }

    suspend fun cancelBackgroundEvents(extensionId: String) {
        backgroundEventsLock.withLock {
            backgroundEventsJobs.remove(extensionId)?.cancel()
        }
    }

    suspend fun showExtensionSnackbar(
        extensionId: String,
        text: String,
        actionLabel: String?,
    ): Boolean {
        val messageId = nextRequestId.fetchAndAdd(1L)
        externalMessageHandler?.let { handler ->
            return handler(extensionId, text, actionLabel)
        }
        val deferred = CompletableDeferred<Boolean>()
        val msg = ExtensionSnackbarMessage(
            id = messageId,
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

    fun enqueueRemoteSnackbar(
        messageId: Long,
        extensionId: String,
        text: String,
        actionLabel: String?,
        onResolved: (Boolean) -> Unit,
    ) {
        while (true) {
            val current = remoteMessageCallbacks.load()
            if (remoteMessageCallbacks.compareAndSet(current, current + (messageId to onResolved))) break
        }
        pendingMessages.add(
            ExtensionSnackbarMessage(
                id = messageId,
                extensionId = extensionId,
                text = text,
                actionLabel = actionLabel,
                deferred = CompletableDeferred(),
            ),
        )
    }

    fun enqueueRemoteWebView(
        requestId: Long,
        extensionId: String,
        task: WebViewTask,
        onComplete: (WebViewResult) -> Unit,
        onCancel: () -> Unit,
        onFail: (Throwable) -> Unit,
    ) {
        webViewCoordinator.enqueueRemoteRequest(
            requestId = requestId,
            extensionId = extensionId,
            task = task,
            onComplete = onComplete,
            onCancel = onCancel,
            onFail = onFail,
        )
    }

    fun resolveMessage(messageId: Long, actionClicked: Boolean) {
        val index = pendingMessages.indexOfFirst { it.id == messageId }
        if (index >= 0) {
            val item = pendingMessages.removeAt(index)
            item.deferred.complete(actionClicked)
            takeRemoteMessageCallback(messageId)?.invoke(actionClicked)
        }
    }

    private fun takeRemoteMessageCallback(messageId: Long): ((Boolean) -> Unit)? {
        while (true) {
            val current = remoteMessageCallbacks.load()
            val found = current[messageId] ?: return null
            if (remoteMessageCallbacks.compareAndSet(current, current - messageId)) return found
        }
    }

    suspend fun runWebView(extensionId: String, task: WebViewTask): WebViewResult {
        val effectiveWasmPermissions = component.getExtensionSnapshot(extensionId)
            ?.let { ext ->
                EchoPermissionEnforcer.resolve(
                    declared = ext.entry.permissions,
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
        val externalHandler = externalWebViewHandler
        val rawResult = webViewCoordinator.run(
            extensionId = extensionId,
            task = task,
            isCookieUrlAllowed = cookieUrlAllowed,
            externalExecutor = externalHandler?.let { handler ->
                { effectiveTask, allowCookie -> handler(extensionId, effectiveTask, allowCookie) }
            },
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

    fun hasActiveWebViewFor(extensionId: String): Boolean =
        webViewCoordinator.hasActiveRequestsFor(extensionId)

    suspend fun cancelWebViews(extensionId: String) =
        webViewCoordinator.cancelForExtension(extensionId)

    fun closeAllSync() {
        webViewCoordinator.closeAllSync()
        val pendingCallbacks = remoteMessageCallbacks.exchange(emptyMap())
        pendingCallbacks.values.forEach { it(false) }
        if (backgroundEventsLock.tryLock()) {
            try {
                backgroundEventsJobs.values.forEach { it.cancel() }
                backgroundEventsJobs.clear()
            } finally {
                backgroundEventsLock.unlock()
            }
        }
    }
}
