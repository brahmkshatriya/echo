package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.models.WebCookie
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.webview.JavaScriptResult
import dev.brahmkshatriya.webview.NoWebViewBackendException
import dev.brahmkshatriya.webview.UserAgent
import dev.brahmkshatriya.webview.WebViewBackendAttempt
import dev.brahmkshatriya.webview.WebViewBackendAvailability
import dev.brahmkshatriya.webview.WebViewBackendId
import dev.brahmkshatriya.webview.WebViewBackendProvider
import dev.brahmkshatriya.webview.WebViewCapability
import dev.brahmkshatriya.webview.WebViewConfig
import dev.brahmkshatriya.webview.WebViewController
import dev.brahmkshatriya.webview.WebViewNavigationDecision
import dev.brahmkshatriya.webview.WebViewNavigationHandler
import dev.brahmkshatriya.webview.WebViewProfile
import dev.brahmkshatriya.webview.WebViewUserScript
import dev.brahmkshatriya.webview.WebViewUserScriptInjectionTime
import dev.brahmkshatriya.webview.awaitLoaded
import dev.brahmkshatriya.webview.awaitUrl
import dev.brahmkshatriya.webview.evaluateJavaScript
import kotlin.concurrent.Volatile
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * Optional host hook registered by the UI layer (`webview-compose`) so headless `:core` can purge
 * persistent WebView profiles when extensions are uninstalled without depending on `webview-compose`.
 */
object EchoWebViewProfileDeleter {
    @Volatile
    var deleteProfile: (suspend (WebViewProfile.Persistent) -> Unit)? = null
}

fun scopedPersistentWebViewProfileName(extensionId: String, profileName: String): String =
    "ext:$extensionId:$profileName"

fun WebViewTask.toWebViewConfig(
    extensionId: String? = null,
    initialUrlOverride: String? = url,
    allowNavigationInterception: Boolean = true,
): WebViewConfig = WebViewConfig(
    initialUrl = initialUrlOverride,
    userAgent = userAgent?.let(UserAgent::Custom) ?: UserAgent.Default,
    profile = when (val profile = profile) {
        WebProfile.Ephemeral -> WebViewProfile.Ephemeral
        is WebProfile.Persistent -> WebViewProfile.Persistent(
            if (!extensionId.isNullOrBlank()) {
                scopedPersistentWebViewProfileName(extensionId, profile.name)
            } else {
                profile.name
            },
        )
    },
    navigationHandler = if (allowNavigationInterception) {
        WebViewNavigationHandler { request ->
            val scheme = request.url.substringBefore(':', "").lowercase()
            val allowed = scheme in SupportedBrowserSchemes || matchesStopPattern(stopUrlPattern, request.url)
            if (allowed) WebViewNavigationDecision.Allow else WebViewNavigationDecision.Cancel
        }
    } else {
        null
    },
    userScripts = userScripts.map { script ->
        WebViewUserScript(
            source = script,
            injectionTime = WebViewUserScriptInjectionTime.DocumentEnd,
        )
    },
    initialHeaders = headers,
)

fun WebViewTask.requiredWebViewCapabilities(): Set<WebViewCapability> = buildSet {
    if (headers.isNotEmpty()) add(WebViewCapability.CustomRequestHeaders)
    if (!userAgent.isNullOrBlank()) add(WebViewCapability.CustomUserAgent)
    if (!evaluateJsOnStop.isNullOrBlank()) add(WebViewCapability.JavaScriptEvaluation)
    if (captureCookieUrls.isNotEmpty()) add(WebViewCapability.Cookies)
    if (userScripts.isNotEmpty()) add(WebViewCapability.UserScripts)
    if (awaitPostMessage) add(WebViewCapability.WebMessaging)
}

fun createExtensionWebViewController(
    task: WebViewTask,
    extensionId: String,
    preferredBackendId: String?,
    providers: List<WebViewBackendProvider>,
    initialUrlOverride: String? = null,
): WebViewController {
    val order = buildList {
        preferredBackendId?.trim()?.takeIf(String::isNotBlank)?.let { add(WebViewBackendId(it)) }
        providers.forEach { add(it.id) }
        add(WebViewBackendId.System)
    }.distinct()
    val requiredCaps = task.requiredWebViewCapabilities()
    val effectiveRequired = if (task.headers.isEmpty()) {
        requiredCaps
    } else {
        requiredCaps + WebViewCapability.CustomRequestHeaders
    }
    val providersById = providers.associateBy(WebViewBackendProvider::id)
    val attempts = mutableListOf<WebViewBackendAttempt>()
    for (backendId in order) {
        val provider = providersById[backendId]
        if (provider == null) {
            attempts += WebViewBackendAttempt(backendId, "provider is not registered")
            continue
        }
        val controller = tryCreateForProvider(
            backendId = backendId,
            provider = provider,
            task = task,
            extensionId = extensionId,
            effectiveRequired = effectiveRequired,
            initialUrlOverride = initialUrlOverride,
            attempts = attempts,
        )
        if (controller != null) return controller
    }
    throw NoWebViewBackendException(attempts)
}

private fun tryCreateForProvider(
    backendId: WebViewBackendId,
    provider: WebViewBackendProvider,
    task: WebViewTask,
    extensionId: String,
    effectiveRequired: Set<WebViewCapability>,
    initialUrlOverride: String?,
    attempts: MutableList<WebViewBackendAttempt>,
): WebViewController? {
    val availability = provider.availability()
    if (availability is WebViewBackendAvailability.Unavailable) {
        attempts += WebViewBackendAttempt(backendId, availability.reason)
        return null
    }
    val missing = effectiveRequired.filterNot { it in provider.capabilities }
    if (missing.isNotEmpty()) {
        attempts += WebViewBackendAttempt(backendId, "missing capabilities: ${missing.joinToString()}")
        return null
    }
    val baseConfig = task.toWebViewConfig(
        extensionId = extensionId,
        initialUrlOverride = initialUrlOverride,
        allowNavigationInterception = WebViewCapability.NavigationInterception in provider.capabilities,
    )
    val candidateConfig = if (
        baseConfig.profile != WebViewProfile.Default &&
        WebViewCapability.Profiles !in provider.capabilities
    ) {
        baseConfig.copy(profile = WebViewProfile.Default)
    } else {
        baseConfig
    }
    val created = runCatching { provider.create(candidateConfig) }.recoverCatching { err ->
        if (candidateConfig.profile != WebViewProfile.Default) {
            provider.create(candidateConfig.copy(profile = WebViewProfile.Default))
        } else {
            throw err
        }
    }
    val controller = created.getOrNull()
    if (controller != null) return controller
    val err = created.exceptionOrNull()
    attempts += WebViewBackendAttempt(
        backendId,
        err?.message ?: err?.let { it::class.simpleName } ?: "creation failed",
    )
    return null
}

suspend fun observeWebViewTask(
    controller: WebViewController,
    task: WebViewTask,
    isCookieUrlAllowed: ((String) -> Boolean)? = null,
): WebViewResult {
    val messagesLock = Mutex()
    val capturedMessages = mutableListOf<String>()
    val needsMessaging = task.awaitPostMessage || task.userScripts.isNotEmpty()
    return coroutineScope {
        val messageCollector = if (needsMessaging) {
            launch {
                controller.messages.collect { msg ->
                    messagesLock.withLock {
                        capturedMessages += msg.data
                    }
                }
            }
        } else {
            null
        }
        try {
            val finalUrl = awaitWebViewTaskCompletion(controller, task)
            val jsResult = evaluateStopScript(controller, task.evaluateJsOnStop)
            val cookiesByUrl = readCookiesWithRetry(controller, task, finalUrl, isCookieUrlAllowed)
            messageCollector?.cancelAndJoin()
            val messagesSnapshot = messagesLock.withLock { capturedMessages.toList() }
            WebViewResult(
                finalUrl = finalUrl,
                cookies = cookiesByUrl,
                jsResult = jsResult,
                messages = messagesSnapshot,
            )
        } finally {
            messageCollector?.cancel()
        }
    }
}

private suspend fun awaitWebViewTaskCompletion(
    controller: WebViewController,
    task: WebViewTask,
): String = when {
    !task.stopUrlPattern.isNullOrBlank() -> {
        val matched = controller.awaitUrl { url -> matchesStopPattern(task.stopUrlPattern, url) }
        if (controller.state.isLoading) {
            withTimeoutOrNull(3000L.milliseconds) {
                controller.states.first { !it.isLoading }
            }
        }
        matched
    }
    task.awaitPostMessage -> {
        controller.messages.first()
        controller.state.url ?: task.url
    }
    else -> controller.awaitLoaded().url ?: task.url
}

private suspend fun evaluateStopScript(
    controller: WebViewController,
    script: String?,
): String? {
    val body = script?.takeIf(String::isNotBlank) ?: return null
    return when (val res = controller.evaluateJavaScript(body)) {
        is JavaScriptResult.Value -> res.json
        is JavaScriptResult.Error -> throw IllegalStateException(
            "WebView JavaScript evaluation failed: ${res.message}",
        )
    }
}

private suspend fun readCookiesWithRetry(
    controller: WebViewController,
    task: WebViewTask,
    finalUrl: String,
    isCookieUrlAllowed: ((String) -> Boolean)?,
): Map<String, List<WebCookie>> {
    val initial = readCookiesByUrl(controller, task, finalUrl, isCookieUrlAllowed)
    if (initial.isNotEmpty() || task.captureCookieUrls.isEmpty()) return initial
    if (controller.state.isLoading) {
        withTimeoutOrNull(1500L.milliseconds) {
            controller.states.first { !it.isLoading }
        }
    } else {
        delay(250.milliseconds)
    }
    return readCookiesByUrl(controller, task, finalUrl, isCookieUrlAllowed)
}

private suspend fun readCookiesByUrl(
    controller: WebViewController,
    task: WebViewTask,
    finalUrl: String,
    isCookieUrlAllowed: ((String) -> Boolean)?,
): Map<String, List<WebCookie>> {
    val cookiesByUrl = linkedMapOf<String, List<WebCookie>>()
    for (cookieUrl in captureCookieUrls(task, finalUrl, isCookieUrlAllowed)) {
        val cookies = try {
            controller.cookies.get(cookieUrl).map { cookie ->
                WebCookie(
                    name = cookie.name,
                    value = cookie.value,
                    domain = cookie.domain,
                    path = cookie.path,
                    secure = cookie.secure ?: false,
                    httpOnly = cookie.httpOnly ?: false,
                    expiresAtEpochSeconds = cookie.expiresAtMillis?.div(1000L),
                )
            }
        } catch (e: UnsupportedOperationException) {
            if (task.captureCookieUrls.isNotEmpty()) throw e
            emptyList()
        }
        if (cookies.isNotEmpty()) {
            cookiesByUrl[cookieUrl] = cookies
        }
    }
    return cookiesByUrl
}

private fun matchesStopPattern(pattern: String?, url: String): Boolean {
    if (pattern.isNullOrBlank()) return false
    val regex = runCatching { Regex(pattern) }.getOrNull() ?: return false
    return regex.matches(url) || regex.containsMatchIn(url)
}

private val SupportedBrowserSchemes = setOf("http", "https", "about", "data", "javascript", "blob")

private fun captureCookieUrls(
    task: WebViewTask,
    finalUrl: String,
    isCookieUrlAllowed: ((String) -> Boolean)?,
): List<String> {
    val configured = task.captureCookieUrls.filter(String::isNotBlank)
    val includeFinal = finalUrl.isNotBlank() && when {
        isCookieUrlAllowed != null -> isCookieUrlAllowed(finalUrl)
        else -> isFinalUrlCompatibleWithTaskHosts(task, finalUrl)
    }
    val combined = if (includeFinal) configured + finalUrl else configured
    val distinct = combined.distinct()
    return if (isCookieUrlAllowed != null) distinct.filter(isCookieUrlAllowed) else distinct
}

private fun isFinalUrlCompatibleWithTaskHosts(task: WebViewTask, finalUrl: String): Boolean {
    val finalHost = EchoPermissionEnforcer.extractHttpHost(finalUrl) ?: return false
    val taskHosts = (task.captureCookieUrls + task.url)
        .mapNotNull(EchoPermissionEnforcer::extractHttpHost)
        .distinct()
    return taskHosts.isNotEmpty() && taskHosts.any { allowedHost ->
        finalHost == allowedHost ||
            finalHost.endsWith(".$allowedHost") ||
            allowedHost.endsWith(".$finalHost")
    }
}
