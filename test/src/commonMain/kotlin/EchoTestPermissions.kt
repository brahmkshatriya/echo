package dev.brahmkshatriya.echo.testing

import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoSharedPermissions
import dev.brahmkshatriya.echo.sandbox.EchoSandboxPermissions

internal object EchoTestPermissions {
    fun checkHttpUrl(extensionId: String, permissions: EchoExtensionPermissions, url: String) {
        EchoSandboxPermissions.checkHttpUrl(extensionId, permissions, url)
    }

    fun checkWebSocketUrl(extensionId: String, permissions: EchoExtensionPermissions, url: String) {
        EchoSandboxPermissions.checkWebSocketUrl(extensionId, permissions, url)
    }

    fun isWebViewUrlAllowed(permissions: EchoExtensionPermissions, url: String): Boolean =
        EchoSandboxPermissions.isWebViewUrlAllowed(permissions, url)

    fun checkWebViewUrl(extensionId: String, permissions: EchoExtensionPermissions, url: String) {
        EchoSandboxPermissions.checkWebViewUrl(extensionId, permissions, url)
    }

    fun checkStorage(extensionId: String, permissions: EchoExtensionPermissions) {
        EchoSandboxPermissions.checkStorage(extensionId, permissions)
    }

    fun checkCredentials(extensionId: String, permissions: EchoExtensionPermissions) {
        EchoSandboxPermissions.checkCredentials(extensionId, permissions)
    }

    fun checkSharedStorage(extensionId: String, shared: EchoSharedPermissions) {
        EchoSandboxPermissions.checkSharedStorage(extensionId, shared)
    }

    fun checkSharedCredentials(extensionId: String, shared: EchoSharedPermissions) {
        EchoSandboxPermissions.checkSharedCredentials(extensionId, shared)
    }

    fun checkCrossExtension(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        targetId: String,
    ) {
        EchoSandboxPermissions.checkCrossExtension(extensionId, permissions, targetId)
    }

    fun matchesAnyHost(host: String, patterns: List<String>): Boolean =
        EchoSandboxPermissions.matchesAnyHost(host, patterns)

    fun matchesHostPattern(normalizedHost: String, rawPattern: String): Boolean =
        EchoSandboxPermissions.matchesHostPattern(normalizedHost, rawPattern)

    fun extractHttpHost(rawUrl: String): String? =
        EchoSandboxPermissions.extractHttpHost(rawUrl)

    fun extractWebSocketHost(rawUrl: String): String? =
        EchoSandboxPermissions.extractWebSocketHost(rawUrl)

    fun extractNetworkHost(rawUrl: String): String? =
        EchoSandboxPermissions.extractNetworkHost(rawUrl)
}
