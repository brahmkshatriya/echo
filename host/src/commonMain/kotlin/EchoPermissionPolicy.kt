package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoSharedPermissions
import kotlinx.serialization.Serializable

/**
 * User-controlled restriction overlay for a single pattern-based permission category
 * (HTTP, WebView, WebSocket, TCP, or UDP).
 *
 * Overrides can only narrow the permissions declared by the extension's manifest;
 * they can never grant access beyond what the manifest declares.
 */
@Serializable
public data class EchoPatternPermissionPolicy(
    public val enabled: Boolean = true,
    public val denied: Set<String> = emptySet(),
    public val custom: List<String> = emptyList(),
) {
    public val isDefault: Boolean
        get() = enabled && denied.isEmpty() && custom.isEmpty()
}

/**
 * User-controlled restriction overlay for cross-extension access (`EchoExtensions`).
 */
@Serializable
public data class EchoCrossExtensionPolicy(
    public val enabled: Boolean = true,
    public val allowAny: Boolean = true,
    public val allowedIds: Set<String> = emptySet(),
    public val deniedIds: Set<String> = emptySet(),
) {
    public val isDefault: Boolean
        get() = enabled && allowAny && allowedIds.isEmpty() && deniedIds.isEmpty()
}

/**
 * User-controlled runtime permission overrides persisted per Wasm extension ID.
 * Defaults mirror full manifest permissions ([Default]).
 */
@Serializable
public data class EchoExtensionPermissionPolicy(
    public val http: EchoPatternPermissionPolicy = EchoPatternPermissionPolicy(),
    public val webView: EchoPatternPermissionPolicy = EchoPatternPermissionPolicy(),
    public val webSocket: EchoPatternPermissionPolicy = EchoPatternPermissionPolicy(),
    public val tcp: EchoPatternPermissionPolicy = EchoPatternPermissionPolicy(),
    public val udp: EchoPatternPermissionPolicy = EchoPatternPermissionPolicy(),
    public val storage: Boolean = true,
    public val credentials: Boolean = true,
    public val extensions: EchoCrossExtensionPolicy = EchoCrossExtensionPolicy(),
    public val sharedStorage: Boolean = true,
    public val sharedCredentials: Boolean = true,
) {
    public val isDefault: Boolean
        get() = http.isDefault &&
            webView.isDefault &&
            webSocket.isDefault &&
            tcp.isDefault &&
            udp.isDefault &&
            storage &&
            credentials &&
            extensions.isDefault &&
            sharedStorage &&
            sharedCredentials

    public companion object {
        public val Default: EchoExtensionPermissionPolicy = EchoExtensionPermissionPolicy()
    }
}

/**
 * Effective manifest + user-override permission set enforced at runtime for a Wasm extension.
 */
public data class EchoEffectivePermissions(
    public val permissions: EchoExtensionPermissions,
    public val shared: EchoSharedPermissions = EchoSharedPermissions(),
    public val deniedExtensionIds: Set<String> = emptySet(),
    public val deniedHttp: Set<String> = emptySet(),
    public val deniedWebView: Set<String> = emptySet(),
    public val deniedWebSocket: Set<String> = emptySet(),
    public val deniedTcp: Set<String> = emptySet(),
    public val deniedUdp: Set<String> = emptySet(),
)
