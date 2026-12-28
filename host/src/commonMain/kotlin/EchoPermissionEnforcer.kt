package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoSharedPermissions
import dev.brahmkshatriya.echo.sandbox.EchoSandboxPermissions

public object EchoPermissionEnforcer {
    public fun checkHttpUrl(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkHttpUrl(extensionId, permissions, url, deniedPatterns)
    }

    public fun checkHttpUrl(
        extensionId: String,
        effective: EchoEffectivePermissions,
        url: String,
    ) {
        EchoSandboxPermissions.checkHttpUrl(extensionId, effective.permissions, url, effective.deniedHttp)
    }

    public fun isWebViewUrlAllowed(
        effective: EchoEffectivePermissions,
        url: String,
    ): Boolean = EchoSandboxPermissions.isWebViewUrlAllowed(effective.permissions, url, effective.deniedWebView)

    public fun checkWebViewUrl(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkWebViewUrl(extensionId, permissions, url, deniedPatterns)
    }

    public fun checkWebViewUrl(
        extensionId: String,
        effective: EchoEffectivePermissions,
        url: String,
    ) {
        EchoSandboxPermissions.checkWebViewUrl(extensionId, effective.permissions, url, effective.deniedWebView)
    }

    public fun checkWebSocketUrl(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkWebSocketUrl(extensionId, permissions, url, deniedPatterns)
    }

    public fun checkWebSocketUrl(
        extensionId: String,
        effective: EchoEffectivePermissions,
        url: String,
    ) {
        EchoSandboxPermissions.checkWebSocketUrl(extensionId, effective.permissions, url, effective.deniedWebSocket)
    }

    public fun checkTcpEndpoint(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        host: String,
        port: Int,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkTcpEndpoint(extensionId, permissions, host, port, deniedPatterns)
    }

    public fun checkTcpEndpoint(
        extensionId: String,
        effective: EchoEffectivePermissions,
        host: String,
        port: Int,
    ) {
        EchoSandboxPermissions.checkTcpEndpoint(extensionId, effective.permissions, host, port, effective.deniedTcp)
    }

    public fun checkTcpBind(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        localHost: String,
        localPort: Int,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkTcpBind(extensionId, permissions, localHost, localPort, deniedPatterns)
    }

    public fun checkTcpBind(
        extensionId: String,
        effective: EchoEffectivePermissions,
        localHost: String,
        localPort: Int,
    ) {
        EchoSandboxPermissions.checkTcpBind(extensionId, effective.permissions, localHost, localPort, effective.deniedTcp)
    }

    public fun checkUdpEndpoint(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        host: String,
        port: Int,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkUdpEndpoint(extensionId, permissions, host, port, deniedPatterns)
    }

    public fun checkUdpEndpoint(
        extensionId: String,
        effective: EchoEffectivePermissions,
        host: String,
        port: Int,
    ) {
        EchoSandboxPermissions.checkUdpEndpoint(extensionId, effective.permissions, host, port, effective.deniedUdp)
    }

    public fun checkUdpBind(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        localHost: String,
        localPort: Int,
        deniedPatterns: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkUdpBind(extensionId, permissions, localHost, localPort, deniedPatterns)
    }

    public fun checkUdpBind(
        extensionId: String,
        effective: EchoEffectivePermissions,
        localHost: String,
        localPort: Int,
    ) {
        EchoSandboxPermissions.checkUdpBind(extensionId, effective.permissions, localHost, localPort, effective.deniedUdp)
    }

    public fun checkStorage(extensionId: String, permissions: EchoExtensionPermissions) {
        EchoSandboxPermissions.checkStorage(extensionId, permissions)
    }

    public fun checkCredentials(extensionId: String, permissions: EchoExtensionPermissions) {
        EchoSandboxPermissions.checkCredentials(extensionId, permissions)
    }

    public fun checkSharedStorage(extensionId: String, shared: EchoSharedPermissions) {
        EchoSandboxPermissions.checkSharedStorage(extensionId, shared)
    }

    public fun checkSharedCredentials(extensionId: String, shared: EchoSharedPermissions) {
        EchoSandboxPermissions.checkSharedCredentials(extensionId, shared)
    }

    public fun checkCrossExtension(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        targetId: String,
        deniedIds: Set<String> = emptySet(),
    ) {
        EchoSandboxPermissions.checkCrossExtension(extensionId, permissions, targetId, deniedIds)
    }

    public fun normalizeHostPattern(raw: String): String =
        EchoSandboxPermissions.normalizeHostPattern(raw)

    public fun isValidHostPattern(raw: String): Boolean =
        EchoSandboxPermissions.isValidHostPattern(raw)

    public fun isWildcardHostPattern(raw: String): Boolean =
        EchoSandboxPermissions.isWildcardHostPattern(raw)

    public fun isHostPatternCoveredBy(candidate: String, declaredPatterns: List<String>): Boolean =
        EchoSandboxPermissions.isHostPatternCoveredBy(candidate, declaredPatterns)

    public fun normalizeEndpointPattern(raw: String): String =
        EchoSandboxPermissions.normalizeEndpointPattern(raw)

    public fun isValidEndpointPattern(raw: String): Boolean =
        EchoSandboxPermissions.isValidEndpointPattern(raw)

    public fun isWildcardEndpointPattern(raw: String): Boolean =
        EchoSandboxPermissions.isWildcardEndpointPattern(raw)

    public fun isEndpointPatternCoveredBy(candidate: String, declaredPatterns: List<String>): Boolean =
        EchoSandboxPermissions.isEndpointPatternCoveredBy(candidate, declaredPatterns)

    /**
     * Resolves [declared] + [declaredShared] permissions narrowed by [policy].
     * Never grants permissions that were not already declared in the manifest, and preserves
     * explicit deny rules so they override wildcard allow rules (`*`, `*.example.com`).
     */
    public fun resolve(
        declared: EchoExtensionPermissions,
        declaredShared: EchoSharedPermissions = EchoSharedPermissions(),
        policy: EchoExtensionPermissionPolicy = EchoExtensionPermissionPolicy.Default,
    ): EchoEffectivePermissions {
        val [crossPerm, deniedIds] = resolveCrossExtension(declared.extensions, policy.extensions)
        val [httpAllowed, httpDenied] = resolvePatterns(
            declared = declared.http,
            policy = policy.http,
            normalize = ::normalizeHostPattern,
            isCovered = ::isHostPatternCoveredBy,
        )
        val [webViewAllowed, webViewDenied] = resolvePatterns(
            declared = declared.webView,
            policy = policy.webView,
            normalize = ::normalizeHostPattern,
            isCovered = ::isHostPatternCoveredBy,
        )
        val [webSocketAllowed, webSocketDenied] = resolvePatterns(
            declared = declared.webSocket,
            policy = policy.webSocket,
            normalize = ::normalizeHostPattern,
            isCovered = ::isHostPatternCoveredBy,
        )
        val [tcpAllowed, tcpDenied] = resolvePatterns(
            declared = declared.tcp,
            policy = policy.tcp,
            normalize = ::normalizeEndpointPattern,
            isCovered = ::isEndpointPatternCoveredBy,
        )
        val [udpAllowed, udpDenied] = resolvePatterns(
            declared = declared.udp,
            policy = policy.udp,
            normalize = ::normalizeEndpointPattern,
            isCovered = ::isEndpointPatternCoveredBy,
        )
        return EchoEffectivePermissions(
            permissions = EchoExtensionPermissions(
                http = httpAllowed,
                storage = declared.storage && policy.storage,
                credentials = declared.credentials && policy.credentials,
                webView = webViewAllowed,
                extensions = crossPerm,
                webSocket = webSocketAllowed,
                tcp = tcpAllowed,
                udp = udpAllowed,
            ),
            shared = EchoSharedPermissions(
                storage = declaredShared.storage && policy.sharedStorage,
                credentials = declaredShared.credentials && policy.sharedCredentials,
            ),
            deniedExtensionIds = deniedIds,
            deniedHttp = httpDenied,
            deniedWebView = webViewDenied,
            deniedWebSocket = webSocketDenied,
            deniedTcp = tcpDenied,
            deniedUdp = udpDenied,
        )
    }

    private fun resolvePatterns(
        declared: List<String>,
        policy: EchoPatternPermissionPolicy,
        normalize: (String) -> String,
        isCovered: (String, List<String>) -> Boolean,
    ): Pair<List<String>, Set<String>> {
        if (!policy.enabled) return emptyList<String>() to emptySet()
        val deniedKeys = policy.denied.mapNotNullTo(linkedSetOf()) { raw ->
            normalize(raw).takeIf { it.isNotEmpty() }
        }
        val activeDeclared = declared.filter { normalize(it) !in deniedKeys }
        val activeCustom = policy.custom.filter { rule ->
            normalize(rule) !in deniedKeys && isCovered(rule, declared)
        }
        return (activeDeclared + activeCustom).distinctBy(normalize) to deniedKeys
    }

    private fun resolveCrossExtension(
        declared: EchoCrossExtensionPermission,
        policy: EchoCrossExtensionPolicy,
    ): Pair<EchoCrossExtensionPermission, Set<String>> {
        if (!declared.enabled || !policy.enabled) {
            return EchoCrossExtensionPermission(enabled = false) to emptySet()
        }
        if (declared.ids.isNotEmpty()) {
            val remaining = declared.ids.filterNot { it in policy.deniedIds }
            if (remaining.isEmpty()) {
                return EchoCrossExtensionPermission(enabled = false) to emptySet()
            }
            return EchoCrossExtensionPermission(enabled = true, ids = remaining) to policy.deniedIds
        }
        if (policy.allowAny) {
            return EchoCrossExtensionPermission(enabled = true, ids = emptyList()) to policy.deniedIds
        }
        val allowed = policy.allowedIds.filterNot { it in policy.deniedIds }.sorted()
        if (allowed.isEmpty()) {
            return EchoCrossExtensionPermission(enabled = false) to emptySet()
        }
        return EchoCrossExtensionPermission(enabled = true, ids = allowed) to policy.deniedIds
    }

    public fun matchesAnyHost(host: String, patterns: List<String>): Boolean =
        EchoSandboxPermissions.matchesAnyHost(host, patterns)

    public fun matchesHostPattern(normalizedHost: String, rawPattern: String): Boolean =
        EchoSandboxPermissions.matchesHostPattern(normalizedHost, rawPattern)

    public fun matchesAnyEndpoint(host: String, port: Int, patterns: List<String>): Boolean =
        EchoSandboxPermissions.matchesAnyEndpoint(host, port, patterns)

    public fun matchesEndpointPattern(normalizedHost: String, port: Int, rawPattern: String): Boolean =
        EchoSandboxPermissions.matchesEndpointPattern(normalizedHost, port, rawPattern)

    public fun extractHttpHost(rawUrl: String): String? =
        EchoSandboxPermissions.extractHttpHost(rawUrl)

    public fun extractWebSocketHost(rawUrl: String): String? =
        EchoSandboxPermissions.extractWebSocketHost(rawUrl)
}
