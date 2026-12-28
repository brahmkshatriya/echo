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
    private val pendingRequests = AtomicReference<Map<Long, ActiveWebViewRequest>>(emptyMap())
    private val profileLocksMutex = Mutex()
    private val profileLocks = linkedMapOf<String, Mutex>()

    var activeInteractiveRequest by mutableStateOf<ActiveWebViewRequest?>(null)
        private set

    val backgroundRequests = mutableStateListOf<ActiveWebViewRequest>()

    suspend fun run(
        extensionId: String,
        task: WebViewTask,
        isCookieUrlAllowed: (String) -> Boolean = { true },
    ): WebViewResult {
        if (task.interactive) {
            return runInteractive(extensionId, task, isCookieUrlAllowed)
        }
        val persistentProfile = task.profile as? WebProfile.Persistent
            ?: return runBackground(extensionId, task, isCookieUrlAllowed)
        val profileKey = scopedPersistentWebViewProfileName(extensionId, persistentProfile.name)
        return profileMutexFor(profileKey).withLock {
            runBackground(extensionId, task, isCookieUrlAllowed)
        }
    }

    fun complete(requestId: Long, result: WebViewResult) {
        val request = takeRequestOnUi(requestId) ?: return
        request.deferred.complete(result)
    }

    fun cancel(requestId: Long) {
        val request = takeRequestOnUi(requestId) ?: return
        request.deferred.completeExceptionally(
            EchoError.Custom("cancelled", "Authentication WebView cancelled by user").asException(),
        )
    }

    fun fail(requestId: Long, error: Throwable) {
        val request = takeRequestOnUi(requestId) ?: return
        val mapped = when (error) {
            is EchoException -> error
            else -> EchoError.Custom(
                "webview_error",
                error.message ?: "Embedded WebView failed",
            ).asException()
        }
        request.deferred.completeExceptionally(mapped)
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
            collected
        }
        val cancellation = CancellationException("Extension '$extensionId' was unloaded")
        removed.forEach { it.deferred.completeExceptionally(cancellation) }
    }

    fun closeAllSync() {
        val remaining = pendingRequests.exchange(emptyMap())
        val cancellation = CancellationException("Extension host closed")
        remaining.values.forEach { it.deferred.completeExceptionally(cancellation) }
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
}
