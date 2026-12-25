package dev.brahmkshatriya.echo.sandbox

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException

/**
 * Validates HTTP header name/value material before binding it in a credential vault.
 */
public fun validateBoundHttpHeader(headerName: String, headerValue: String) {
    require(headerName.isNotBlank()) { "Bound HTTP header name must not be blank" }
    require('\r' !in headerName && '\n' !in headerName && '\u0000' !in headerName && ':' !in headerName) {
        "Bound HTTP header name contains forbidden characters"
    }
    require('\r' !in headerValue && '\n' !in headerValue && '\u0000' !in headerValue) {
        "Bound HTTP header value contains forbidden control characters"
    }
}

/**
 * Verifies [url] against [allowedHosts] for credential binding [name] and returns
 * `(headerName, headerValue)`, or throws [EchoError.Unauthorized] if disallowed.
 */
public fun resolveBoundHttpHeader(
    name: String,
    url: String,
    headerName: String,
    headerValue: String,
    allowedHosts: List<String>,
): Pair<String, String> {
    val host = EchoSandboxPermissions.extractNetworkHost(url)
        ?: throw EchoError.Unauthorized.asException("Invalid URL for credential '$name': $url")
    if (!EchoSandboxPermissions.matchesAnyHost(host, allowedHosts)) {
        throw EchoError.Unauthorized.asException("Credential '$name' is not allowed for host '$host'")
    }
    return headerName to headerValue
}

/**
 * Non-throwing variant of [resolveBoundHttpHeader] used when re-evaluating bound credentials
 * across HTTP redirect hops: returns `(headerName, headerValue)` only if [url]'s host is
 * permitted by [allowedHosts], or `null` otherwise.
 */
public fun resolveBoundHttpHeaderOrNull(
    url: String,
    headerName: String,
    headerValue: String,
    allowedHosts: List<String>,
): Pair<String, String>? {
    val host = EchoSandboxPermissions.extractNetworkHost(url) ?: return null
    if (!EchoSandboxPermissions.matchesAnyHost(host, allowedHosts)) return null
    return headerName to headerValue
}
