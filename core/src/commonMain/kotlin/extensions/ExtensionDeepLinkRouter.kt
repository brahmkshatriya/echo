package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.percentDecodeUtf8
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.canonicalizeLinkRules
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Coordinates external and in-app deep link matching, `echo:` URL unwrapping, OS link rule
 * synchronization, and emission of [ExtensionComponent.ResolvedDeepLink] navigation events.
 */
internal class ExtensionDeepLinkRouter(
    private val component: ExtensionComponent,
) {
    private val linkSyncChannel = Channel<List<EchoLinkRule>>(Channel.CONFLATED)
    private var linkSyncReady: Boolean = false
    private var lastSyncedLinkRules: List<EchoLinkRule>? = null

    private val pendingDeepLinks = Channel<ExtensionComponent.ResolvedDeepLink>(
        capacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val _resolvedDeepLinks = MutableSharedFlow<ExtensionComponent.ResolvedDeepLink>(extraBufferCapacity = 16)
    val resolvedDeepLinks: SharedFlow<ExtensionComponent.ResolvedDeepLink> = _resolvedDeepLinks.asSharedFlow()

    fun startLinkRuleSync() {
        component.scope.launch {
            for (rules in linkSyncChannel) {
                runCatchingNonCancellation { PlatformLinkOpener.syncLinkRules(rules) }
            }
        }
        component.scope.launch {
            for (resolved in pendingDeepLinks) {
                _resolvedDeepLinks.subscriptionCount.first { it > 0 }
                _resolvedDeepLinks.emit(resolved)
            }
        }
    }

    fun markLinkSyncReady() {
        linkSyncReady = true
    }

    fun syncLinkRulesIfNeeded(sortedExtensions: List<ManagedExtension>) {
        if (!linkSyncReady) return
        val activeLinkRules = canonicalizeLinkRules(
            sortedExtensions.filter { it.enabled }.flatMap { it.enabledLinks },
        )
        if (activeLinkRules != lastSyncedLinkRules) {
            lastSyncedLinkRules = activeLinkRules
            linkSyncChannel.trySend(activeLinkRules)
        }
    }

    fun closeSync() {
        linkSyncChannel.close()
        pendingDeepLinks.close()
    }

    private fun enqueueResolvedDeepLink(resolved: ExtensionComponent.ResolvedDeepLink): Boolean =
        pendingDeepLinks.trySend(resolved).isSuccess

    fun requestOpenExtensionMedia(
        extensionId: String,
        item: MediaItem,
        preferDetailPage: Boolean = true,
        sourceUrl: String = "",
    ): Boolean {
        val targetExt = component.getExtensionSnapshot(extensionId)?.takeIf { it.enabled } ?: return false
        return enqueueResolvedDeepLink(
            ExtensionComponent.ResolvedDeepLink(
                extensionId = targetExt.id,
                extensionName = targetExt.name,
                url = sourceUrl,
                target = DeepLinkTarget.Media(item),
                preferDetailPage = preferDetailPage,
            ),
        )
    }

    fun hasInAppLinkCandidate(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val targetUrl = unwrapEchoUrl(trimmed) ?: return false
        return matchingLinkExtensions(targetUrl).isNotEmpty()
    }

    suspend fun tryResolveInAppLink(
        rawUrl: String,
        preferredExtensionId: String? = null,
    ): ExtensionComponent.ResolvedDeepLink? = component.runDetached {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return@runDetached null
        val targetUrl = unwrapEchoUrl(trimmed) ?: return@runDetached null
        component.initialize()

        val matching = matchingLinkExtensions(targetUrl)
        val candidates = if (preferredExtensionId != null) {
            matching.sortedByDescending { it.id == preferredExtensionId }
        } else {
            matching
        }
        resolveFromCandidates(targetUrl, candidates)
    }

    fun dispatchResolvedDeepLink(resolved: ExtensionComponent.ResolvedDeepLink) {
        enqueueResolvedDeepLink(resolved)
    }

    suspend fun handleIncomingUrl(
        rawUrl: String,
        allowFallbackAll: Boolean = false,
    ): Result<ExtensionComponent.ResolvedDeepLink?> = component.runDetachedCatching {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return@runDetachedCatching null
        val targetUrl = unwrapEchoUrl(trimmed) ?: return@runDetachedCatching null
        component.initialize()

        val candidates = matchingLinkExtensions(targetUrl, allowFallbackAll = allowFallbackAll)
        var failedError: Throwable? = null
        val resolved = resolveFromCandidates(targetUrl, candidates) { _, err ->
            if (failedError == null) {
                failedError = err
            }
        }
        if (resolved != null) {
            enqueueResolvedDeepLink(resolved)
            return@runDetachedCatching resolved
        }

        failedError?.let { throw it }

        null
    }

    private fun loadedDeepLinkExtensions(): List<ManagedExtension> =
        component.extensions.filter {
            it.enabled && it.isLoaded && Capability.DeepLink in it.capabilities
        }

    private fun matchingLinkExtensions(
        targetUrl: String,
        allowFallbackAll: Boolean = false,
    ): List<ManagedExtension> {
        val loaded = loadedDeepLinkExtensions()
        val isLocalFile = targetUrl.startsWith("file://", ignoreCase = true)
        val eligible = loaded.filter { ext ->
            ext.id != OFFLINE_EXTENSION_ID || isLocalFile
        }
        val ruleMatched = eligible.filter { ext ->
            ext.enabledLinks.any { rule -> rule.matches(targetUrl) }
        }
        return when {
            ruleMatched.isNotEmpty() -> ruleMatched
            allowFallbackAll -> eligible
            else -> emptyList()
        }
    }

    private suspend fun resolveFromCandidates(
        targetUrl: String,
        candidates: List<ManagedExtension>,
        onFailure: (ManagedExtension, Throwable) -> Unit = { _, _ -> },
    ): ExtensionComponent.ResolvedDeepLink? {
        for (candidate in candidates) {
            val activeHandle = candidate.handle ?: continue
            val resolved = runCatchingNonCancellation { activeHandle.resolveLink(targetUrl) }
                .onFailure { err -> onFailure(candidate, err) }
                .getOrNull()
            if (resolved != null) {
                return ExtensionComponent.ResolvedDeepLink(
                    extensionId = candidate.id,
                    extensionName = candidate.name,
                    url = targetUrl,
                    target = resolved,
                )
            }
        }
        return null
    }

    private fun unwrapEchoUrl(url: String): String? {
        if (!url.startsWith("echo:", ignoreCase = true)) return url
        val afterScheme = url.substringAfter(':').removePrefix("//")
        val pathPart = afterScheme.substringBefore('?')
        val query = afterScheme.substringAfter('?', "")
        if (!pathPart.equals("open", ignoreCase = true) || query.isEmpty()) return null
        for (param in query.split('&')) {
            val key = param.substringBefore('=')
            if (key == "url") {
                val value = param.substringAfter('=', "")
                val decoded = percentDecodeUtf8(value, plusAsSpace = true)
                if (decoded.isNotBlank()) return decoded
            }
        }
        return null
    }
}
