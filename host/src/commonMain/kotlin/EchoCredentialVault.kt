package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.ECHO_CREDENTIAL_HEADER
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.sandbox.resolveBoundHttpHeader
import dev.brahmkshatriya.echo.sandbox.resolveBoundHttpHeaderOrNull
import dev.brahmkshatriya.echo.sandbox.validateBoundHttpHeader
import dev.brahmkshatriya.wasmtime.WasmtimeCredentialProvider
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHeader
import dev.brahmkshatriya.wasmtime.WasmtimeHttpRequest
import dev.brahmkshatriya.wasmtime.WasmtimePermissionDeniedException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public data class EchoBoundHttpCredential(
    public val headerName: String,
    public val headerValue: String,
    public val allowedHosts: List<String>,
)

public interface EchoCredentialVault {
    public suspend fun get(scopeKey: String, key: String): String?

    public suspend fun put(scopeKey: String, key: String, value: String)

    public suspend fun remove(scopeKey: String, key: String)

    public suspend fun bindHttpHeader(
        scopeKey: String,
        name: String,
        headerName: String,
        headerValue: String,
        allowedHosts: List<String>,
    )

    public suspend fun resolveHttpHeaders(
        scopeKey: String,
        name: String,
        url: String,
    ): List<WasmtimeHttpHeader>

    public suspend fun resolveHttpHeadersOrNull(
        scopeKey: String,
        name: String,
        url: String,
    ): List<WasmtimeHttpHeader>? = try {
        resolveHttpHeaders(scopeKey, name, url)
    } catch (ex: EchoException) {
        if (ex.error == EchoError.Unauthorized) null else throw ex
    }
}

public class InMemoryEchoCredentialVault : EchoCredentialVault {
    private val lock = Mutex()
    private val secrets = mutableMapOf<Pair<String, String>, String>()
    private val bindings = mutableMapOf<Pair<String, String>, EchoBoundHttpCredential>()

    override suspend fun get(scopeKey: String, key: String): String? =
        lock.withLock { secrets[scopeKey to key] }

    override suspend fun put(scopeKey: String, key: String, value: String) {
        lock.withLock { secrets[scopeKey to key] = value }
    }

    override suspend fun remove(scopeKey: String, key: String) {
        lock.withLock {
            secrets.remove(scopeKey to key)
            bindings.remove(scopeKey to key)
        }
    }

    override suspend fun bindHttpHeader(
        scopeKey: String,
        name: String,
        headerName: String,
        headerValue: String,
        allowedHosts: List<String>,
    ) {
        validateBoundHttpHeader(headerName, headerValue)
        lock.withLock {
            bindings[scopeKey to name] = EchoBoundHttpCredential(headerName, headerValue, allowedHosts.toList())
        }
    }

    override suspend fun resolveHttpHeaders(
        scopeKey: String,
        name: String,
        url: String,
    ): List<WasmtimeHttpHeader> {
        val binding = lock.withLock { bindings[scopeKey to name] }
            ?: throw EchoError.Unauthorized.asException("Unknown credential binding '$name'")
        val (headerName, headerValue) = resolveBoundHttpHeader(
            name = name,
            url = url,
            headerName = binding.headerName,
            headerValue = binding.headerValue,
            allowedHosts = binding.allowedHosts,
        )
        return listOf(WasmtimeHttpHeader(headerName, headerValue))
    }

    override suspend fun resolveHttpHeadersOrNull(
        scopeKey: String,
        name: String,
        url: String,
    ): List<WasmtimeHttpHeader>? {
        val binding = lock.withLock { bindings[scopeKey to name] } ?: return null
        val (headerName, headerValue) = resolveBoundHttpHeaderOrNull(
            url = url,
            headerName = binding.headerName,
            headerValue = binding.headerValue,
            allowedHosts = binding.allowedHosts,
        ) ?: return null
        return listOf(WasmtimeHttpHeader(headerName, headerValue))
    }
}

internal suspend fun resolveExtensionCredentialHeaders(
    extensionId: String,
    extensionScopeKey: String,
    packageScopeKey: String,
    permissionsProvider: () -> EchoEffectivePermissions,
    vault: EchoCredentialVault,
    name: String,
    url: String,
): List<WasmtimeHttpHeader> {
    val effective = permissionsProvider()
    return if (name.startsWith("package:")) {
        EchoPermissionEnforcer.checkSharedCredentials(extensionId, effective.shared)
        vault.resolveHttpHeaders(packageScopeKey, name.removePrefix("package:"), url)
    } else {
        EchoPermissionEnforcer.checkCredentials(extensionId, effective.permissions)
        vault.resolveHttpHeaders(extensionScopeKey, name, url)
    }
}

internal suspend fun resolveExtensionCredentialHeadersOrNull(
    extensionScopeKey: String,
    packageScopeKey: String,
    permissionsProvider: () -> EchoEffectivePermissions,
    vault: EchoCredentialVault,
    name: String,
    url: String,
): List<WasmtimeHttpHeader>? {
    val effective = permissionsProvider()
    return if (name.startsWith("package:")) {
        if (!effective.shared.credentials) return null
        vault.resolveHttpHeadersOrNull(packageScopeKey, name.removePrefix("package:"), url)
    } else {
        if (!effective.permissions.credentials) return null
        vault.resolveHttpHeadersOrNull(extensionScopeKey, name, url)
    }
}

internal fun createExtensionCredentialProvider(
    extensionId: String,
    extensionScopeKey: String,
    packageScopeKey: String,
    permissionsProvider: () -> EchoEffectivePermissions,
    vault: EchoCredentialVault,
    deferHttpCredentials: Boolean = false,
): WasmtimeCredentialProvider = WasmtimeCredentialProvider { name: String, request: WasmtimeHttpRequest ->
    val isWebSocket = EchoPermissionEnforcer.extractWebSocketHost(request.url) != null
    if (deferHttpCredentials && !isWebSocket) {
        return@WasmtimeCredentialProvider listOf(WasmtimeHttpHeader(ECHO_CREDENTIAL_HEADER, name))
    }
    try {
        resolveExtensionCredentialHeaders(
            extensionId = extensionId,
            extensionScopeKey = extensionScopeKey,
            packageScopeKey = packageScopeKey,
            permissionsProvider = permissionsProvider,
            vault = vault,
            name = name,
            url = request.url,
        )
    } catch (ex: EchoException) {
        if (ex.error == EchoError.Unauthorized && isWebSocket) {
            throw WasmtimePermissionDeniedException(ex.message ?: "Credential permission denied", ex)
        }
        throw ex
    }
}
