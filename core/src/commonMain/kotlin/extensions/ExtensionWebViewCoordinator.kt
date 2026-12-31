package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val DEFAULT_BACKGROUND_WEBVIEW_TIMEOUT: Duration = 120.seconds

/**
 * Coordinates foreground (`interactive = true`) and hidden background (`interactive = false`)
 * extension WebView requests without allowing background tasks to displace foreground UI or
 * collide on persistent browser profile directories.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ExtensionWebViewCoordinator(
    private val uiDispatcher: CoroutineDispatcher,
    private val nextRequestId: () -> Long,
    private val backgroundTimeout: Duration = DEFAULT_BACKGROUND_WEBVIEW_TIMEOUT,
) {
    private data class RemoteWebViewCallbacks(
        val onComplete: (WebViewResult) -> Unit,
        val onCancel: () -> Unit,
        val onFail: (Throwable) -> Unit,
    )

    private val pendingRequests = AtomicReference<Map<Long, ActiveWebViewRequest>>(emptyMap())
    private val remoteCallbacks = AtomicReference<Map<Long, RemoteWebViewCallbacks>>(emptyMap())
    private val profileLocksMutex = Mutex()
    private val profileLocks = linkedMapOf<String, Mutex>()

    var activeInteractiveRequest by mutableStateOf<ActiveWebViewRequest?>(null)
        private set

    val backgroundRequests = mutableStateListOf<ActiveWebViewRequest>()

    suspend fun run(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean = { true },
        externalExecutor: (suspend (WebViewTask, (String) -> Boolean) -> WebViewResult)? = null,
    ): WebViewResult {
        if (task.interactive) {
            return if (externalExecutor != null) {
                runExternal(extensionId, task, isCookieUrlAllowed, externalExecutor, timed = false)
            } else {
                runInteractive(extensionId, task, isCookieUrlAllowed)
            }
        }
        val persistentProfile = task.profile as? WebProfile.Persistent
            ?: return runBackgroundOrExternal(extensionId, task, isCookieUrlAllowed, externalExecutor)
        val profileKey = scopedPersistentWebViewProfileName(extensionId, persistentProfile.name)
        return profileMutexFor(profileKey).withLock {
            runBackgroundOrExternal(extensionId, task, isCookieUrlAllowed, externalExecutor)
        }
    }

    private suspend fun runBackgroundOrExternal(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean,
        externalExecutor: (suspend (WebViewTask, (String) -> Boolean) -> WebViewResult)?,
    ): WebViewResult = if (externalExecutor != null) {
        runExternal(extensionId, task, isCookieUrlAllowed, externalExecutor, timed = true)
    } else {
        runBackground(extensionId, task, isCookieUrlAllowed)
    }

    private suspend fun runExternal(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean,
        externalExecutor: suspend (WebViewTask, (String) -> Boolean) -> WebViewResult,
        timed: Boolean,
    ): WebViewResult {
        val request = newRequest(extensionId, task, isCookieUrlAllowed)
        trackPending(request)
        return try {
            if (timed) {
                withTimeout(backgroundTimeout) {
                    executeTrackedExternal(request, externalExecutor)
                }
            } else {
                executeTrackedExternal(request, externalExecutor)
            }
        } catch (_: TimeoutCancellationException) {
            throw EchoError.Custom("webview_timeout", "Background WebView task timed out").asException()
        } finally {
            untrackPending(request.id)
        }
    }

    private suspend fun executeTrackedExternal(
        request: ActiveWebViewRequest,
        externalExecutor: suspend (WebViewTask, (String) -> Boolean) -> WebViewResult,
    ): WebViewResult = coroutineScope {
        val runner = async { externalExecutor(request.task, request.isCookieUrlAllowed) }
        val handle = request.deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                runner.cancel(cause as? CancellationException ?: CancellationException(cause.message ?: "WebView cancelled"))
            }
        }
        try {
            runner.await()
        } finally {
            handle.dispose()
        }
    }

    fun enqueueRemoteRequest(
        requestId: Long,
        extensionId: String,
        task: WebViewTask,
        onComplete: (WebViewResult) -> Unit,
        onCancel: () -> Unit,
        onFail: (Throwable) -> Unit,
    ) {
        val request = ActiveWebViewRequest(
            id = requestId,
            extensionId = extensionId,
            task = task,
            deferred = CompletableDeferred(),
        )
        trackPending(request)
        trackRemoteCallbacks(requestId, RemoteWebViewCallbacks(onComplete, onCancel, onFail))
        if (task.interactive) {
            val previous = activeInteractiveRequest
            activeInteractiveRequest = request
            if (previous != null) {
                untrackPending(previous.id)
                val prevCallbacks = takeRemoteCallbacks(previous.id)
                val superseded = CancellationException("Superseded by newer WebView request")
                previous.deferred.completeExceptionally(superseded)
                prevCallbacks?.onFail?.invoke(superseded)
            }
        } else {
            backgroundRequests.add(request)
        }
    }

    fun complete(requestId: Long, result: WebViewResult) {
        val request = takeRequestOnUi(requestId) ?: return
        val callbacks = takeRemoteCallbacks(requestId)
        request.deferred.complete(result)
        callbacks?.onComplete?.invoke(result)
    }

    fun cancel(requestId: Long) {
        val request = takeRequestOnUi(requestId) ?: return
        val callbacks = takeRemoteCallbacks(requestId)
        request.deferred.completeExceptionally(
            EchoError.Custom("cancelled", "Authentication WebView cancelled by user").asException(),
        )
        callbacks?.onCancel?.invoke()
    }

    fun fail(requestId: Long, error: Throwable) {
        val request = takeRequestOnUi(requestId) ?: return
        val callbacks = takeRemoteCallbacks(requestId)
        val mapped = when (error) {
            is EchoException -> error
            else -> EchoError.Custom(
                "webview_error",
                error.message ?: "Embedded WebView failed",
            ).asException()
        }
        request.deferred.completeExceptionally(mapped)
        callbacks?.onFail?.invoke(mapped)
    }

    suspend fun cancelForExtension(extensionId: String) {
        val removed = withContext(NonCancellable + uiDispatcher) {
            val collected = mutableListOf<ActiveWebViewRequest>()
            val active = activeInteractiveRequest
            if (active != null && active.extensionId == extensionId) {
                activeInteractiveRequest = null
                untrackPending(active.id)
                collected += active
            }
            val iterator = backgroundRequests.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                if (item.extensionId == extensionId) {
                    iterator.remove()
                    untrackPending(item.id)
                    collected += item
                }
            }
            // Also cancel externally relayed WebView requests tracked in pendingRequests.
            val remainingExternal = pendingRequests.load().values.filter { it.extensionId == extensionId }
            for (item in remainingExternal) {
                untrackPending(item.id)
                collected += item
            }
            collected
        }
        val cancellation = CancellationException("Extension '$extensionId' was unloaded")
        removed.forEach { it.deferred.completeExceptionally(cancellation) }
    }

    fun hasActiveRequestsFor(extensionId: String): Boolean =
        pendingRequests.load().values.any { it.extensionId == extensionId }

    fun closeAllSync() {
        val remaining = pendingRequests.exchange(emptyMap())
        val remainingCallbacks = remoteCallbacks.exchange(emptyMap())
        val cancellation = CancellationException("Extension host closed")
        remaining.values.forEach { it.deferred.completeExceptionally(cancellation) }
        remainingCallbacks.values.forEach { it.onFail(cancellation) }
    }

    private suspend fun runInteractive(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean,
    ): WebViewResult {
        val request = newRequest(extensionId, task, isCookieUrlAllowed)
        trackPending(request)
        val superseded = try {
            withContext(uiDispatcher) {
                if (!request.deferred.isActive) return@withContext null
                val previous = activeInteractiveRequest
                activeInteractiveRequest = request
                previous
            }
        } catch (e: CancellationException) {
            cleanupInteractive(request.id)
            throw e
        }
        if (superseded != null) {
            untrackPending(superseded.id)
            superseded.deferred.completeExceptionally(
                CancellationException("Superseded by newer WebView request"),
            )
        }
        return try {
            request.deferred.await()
        } catch (e: CancellationException) {
            cleanupInteractive(request.id)
            throw e
        }
    }

    private suspend fun runBackground(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean,
    ): WebViewResult {
        val request = newRequest(extensionId, task, isCookieUrlAllowed)
        trackPending(request)
        try {
            withContext(uiDispatcher) {
                if (request.deferred.isActive) {
                    backgroundRequests.add(request)
                }
            }
        } catch (e: CancellationException) {
            cleanupBackground(request.id)
            throw e
        }
        return try {
            withTimeout(backgroundTimeout) {
                request.deferred.await()
            }
        } catch (_: TimeoutCancellationException) {
            cleanupBackground(request.id)
            throw EchoError.Custom("webview_timeout", "Background WebView task timed out").asException()
        } catch (e: CancellationException) {
            cleanupBackground(request.id)
            throw e
        }
    }

    private fun newRequest(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean,
    ): ActiveWebViewRequest = ActiveWebViewRequest(
        id = nextRequestId(),
        extensionId = extensionId,
        task = task,
        deferred = CompletableDeferred(),
        isCookieUrlAllowed = isCookieUrlAllowed,
    )

    private suspend fun cleanupInteractive(requestId: Long) {
        untrackPending(requestId)
        withContext(NonCancellable + uiDispatcher) {
            if (activeInteractiveRequest?.id == requestId) {
                activeInteractiveRequest = null
            }
        }
    }

    private suspend fun cleanupBackground(requestId: Long) {
        untrackPending(requestId)
        withContext(NonCancellable + uiDispatcher) {
            backgroundRequests.removeAll { it.id == requestId }
        }
    }

    private fun takeRequestOnUi(requestId: Long): ActiveWebViewRequest? {
        val active = activeInteractiveRequest
        if (active != null && active.id == requestId) {
            activeInteractiveRequest = null
            untrackPending(requestId)
            return active
        }
        val index = backgroundRequests.indexOfFirst { it.id == requestId }
        if (index < 0) return null
        val removed = backgroundRequests.removeAt(index)
        untrackPending(requestId)
        return removed
    }

    private suspend fun profileMutexFor(profileKey: String): Mutex = profileLocksMutex.withLock {
        profileLocks.getOrPut(profileKey) { Mutex() }
    }

    private fun trackPending(request: ActiveWebViewRequest) {
        while (true) {
            val current = pendingRequests.load()
            if (pendingRequests.compareAndSet(current, current + (request.id to request))) return
        }
    }

    private fun untrackPending(requestId: Long) {
        while (true) {
            val current = pendingRequests.load()
            if (requestId !in current) return
            if (pendingRequests.compareAndSet(current, current - requestId)) return
        }
    }

    private fun trackRemoteCallbacks(requestId: Long, callbacks: RemoteWebViewCallbacks) {
        while (true) {
            val current = remoteCallbacks.load()
            if (remoteCallbacks.compareAndSet(current, current + (requestId to callbacks))) return
        }
    }

    private fun takeRemoteCallbacks(requestId: Long): RemoteWebViewCallbacks? {
        while (true) {
            val current = remoteCallbacks.load()
            val found = current[requestId] ?: return null
            if (remoteCallbacks.compareAndSet(current, current - requestId)) return found
        }
    }
}
